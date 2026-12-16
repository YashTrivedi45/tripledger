package app.tripledger.app.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * A throwaway SeaweedFS (S3-compatible) server for tests, with credentials made up for this run only. The same image
 * as infra/docker-compose.yml.
 */
public class SeaweedS3Resource implements QuarkusTestResourceLifecycleManager {

    public static final String BUCKET = "test-receipts";

    private GenericContainer<?> container;

    @Override
    public Map<String, String> start() {
        String accessKey = "test-" + UUID.randomUUID().toString().substring(0, 8);
        String secretKey = UUID.randomUUID().toString();
        String config = """
                {"identities":[{"name":"test","credentials":[{"accessKey":"%s","secretKey":"%s"}],
                "actions":["Admin","Read","List","Tagging","Write"]}]}""".formatted(accessKey, secretKey);
        container = new GenericContainer<>("chrislusf/seaweedfs:latest")
                .withCommand("server", "-dir=/data", "-s3", "-s3.port=8333", "-s3.config=/etc/seaweedfs/s3.json")
                .withCopyToContainer(Transferable.of(config), "/etc/seaweedfs/s3.json")
                .withExposedPorts(8333)
                .waitingFor(Wait.forListeningPort())
                .withStartupTimeout(Duration.ofMinutes(2));
        container.start();
        String endpoint = "http://" + container.getHost() + ":" + container.getMappedPort(8333);
        createBucket(endpoint, accessKey, secretKey);
        return Map.of(
                "tripledger.files.s3.endpoint", endpoint,
                "tripledger.files.s3.access-key-id", accessKey,
                "tripledger.files.s3.secret-access-key", secretKey,
                "tripledger.files.s3.receipts-bucket", BUCKET,
                "tripledger.files.s3.path-style", "true");
    }

    private static void createBucket(String endpoint, String accessKey, String secretKey) {
        try (S3Client s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build()) {
            RuntimeException last = null;
            for (int i = 0; i < 60; i++) { // the S3 gateway comes up a little after the port opens
                try {
                    s3.createBucket(b -> b.bucket(BUCKET));
                    return;
                } catch (RuntimeException e) {
                    last = e;
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
            throw last;
        }
    }

    @Override
    public void stop() {
        if (container != null) {
            container.stop();
        }
    }
}
