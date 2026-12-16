package app.tripledger.file.infrastructure;

import app.tripledger.file.application.ObjectStore;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jboss.logging.Logger;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

/** S3-compatible storage. Off (and receipts unavailable) unless a bucket and credentials are configured. */
@ApplicationScoped
class S3ObjectStore implements ObjectStore {

    private static final Logger LOG = Logger.getLogger(S3ObjectStore.class);

    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;

    S3ObjectStore(S3Settings settings) {
        String key = settings.accessKeyId().filter(s -> !s.isBlank()).orElse(null);
        String secret = settings.secretAccessKey().filter(s -> !s.isBlank()).orElse(null);
        String bucketName = settings.receiptsBucket().filter(s -> !s.isBlank()).orElse(null);
        if (key == null || secret == null || bucketName == null) {
            LOG.info("Receipt storage is off: set S3_RECEIPTS_BUCKET, S3_ACCESS_KEY_ID and S3_SECRET_ACCESS_KEY");
            this.client = null;
            this.presigner = null;
            this.bucket = null;
            return;
        }
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(key, secret));
        var s3Config = S3Configuration.builder()
                .pathStyleAccessEnabled(settings.pathStyle())
                .build();
        Region region = Region.of(settings.region());
        var builder = S3Client.builder()
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config)
                .httpClientBuilder(UrlConnectionHttpClient.builder());
        settings.endpoint().filter(s -> !s.isBlank()).map(URI::create).ifPresent(builder::endpointOverride);
        this.client = builder.build();
        var presignerBuilder = S3Presigner.builder()
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config);
        settings.publicEndpoint()
                .or(settings::endpoint)
                .filter(s -> !s.isBlank())
                .map(URI::create)
                .ifPresent(presignerBuilder::endpointOverride);
        this.presigner = presignerBuilder.build();
        this.bucket = bucketName;
    }

    @Override
    public boolean available() {
        return client != null;
    }

    @Override
    public void ping() {
        if (client == null) {
            throw new IllegalStateException("Object storage is not configured");
        }
        client.headBucket(b -> b.bucket(bucket));
    }

    @Override
    public PresignedUrl presignPut(String key, String mime, long sizeBytes, Duration ttl) {
        PresignedPutObjectRequest p = presigner.presignPutObject(r -> r.signatureDuration(ttl)
                .putObjectRequest(
                        o -> o.bucket(bucket).key(key).contentType(mime).contentLength(sizeBytes)));
        return new PresignedUrl(p.url().toString(), "PUT", headers(p.signedHeaders()), p.expiration());
    }

    @Override
    public PresignedUrl presignGet(String key, String mime, Duration ttl) {
        PresignedGetObjectRequest p = presigner.presignGetObject(r -> r.signatureDuration(ttl)
                .getObjectRequest(o -> o.bucket(bucket).key(key).responseContentType(mime)));
        return new PresignedUrl(p.url().toString(), "GET", Map.of(), p.expiration());
    }

    @Override
    public PresignedUrl presignDownload(String key, String mime, String fileName, Duration ttl) {
        String safe = fileName.replaceAll("[^A-Za-z0-9._-]", "_");
        PresignedGetObjectRequest p = presigner.presignGetObject(r -> r.signatureDuration(ttl)
                .getObjectRequest(o -> o.bucket(bucket)
                        .key(key)
                        .responseContentType(mime)
                        .responseContentDisposition("attachment; filename=\"" + safe + "\"")));
        return new PresignedUrl(p.url().toString(), "GET", Map.of(), p.expiration());
    }

    @Override
    public void put(String key, byte[] bytes, String mime) {
        client.putObject(
                r -> r.bucket(bucket).key(key).contentType(mime).contentLength((long) bytes.length),
                software.amazon.awssdk.core.sync.RequestBody.fromBytes(bytes));
    }

    @Override
    public Optional<Long> size(String key) {
        try {
            return Optional.of(client.headObject(r -> r.bucket(bucket).key(key)).contentLength());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public InputStream open(String key) {
        return client.getObject(r -> r.bucket(bucket).key(key));
    }

    @Override
    public void delete(String key) {
        client.deleteObject(r -> r.bucket(bucket).key(key));
    }

    /** The headers the app must send with the upload, except Host (the URL carries it). */
    private static Map<String, String> headers(Map<String, List<String>> signed) {
        Map<String, String> out = new LinkedHashMap<>();
        signed.forEach((name, values) -> {
            if (!"host".equalsIgnoreCase(name)) {
                out.put(name, String.join(",", values));
            }
        });
        return out;
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
            presigner.close();
        }
    }
}
