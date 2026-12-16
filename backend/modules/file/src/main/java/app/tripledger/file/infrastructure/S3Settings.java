package app.tripledger.file.infrastructure;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.util.Optional;

/** Object storage connection, from S3_* environment variables only (see backend/.env.example). */
@ConfigMapping(prefix = "tripledger.files.s3")
interface S3Settings {

    /** Custom endpoint for S3-compatible stores (SeaweedFS, R2); empty for AWS S3. */
    Optional<String> endpoint();

    /** Endpoint the app's devices reach, if different from {@link #endpoint()} (e.g. a LAN address in dev). */
    Optional<String> publicEndpoint();

    @WithDefault("us-east-1")
    String region();

    Optional<String> accessKeyId();

    Optional<String> secretAccessKey();

    Optional<String> receiptsBucket();

    /** Path-style URLs (bucket in the path), needed by most S3-compatible stores. */
    @WithDefault("true")
    boolean pathStyle();
}
