package app.tripledger.file.application;

import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;

/** Private object storage reached only through short-lived presigned URLs (S3-compatible). */
public interface ObjectStore {

    /** False when storage is not configured: receipts are then unavailable, everything else works. */
    boolean available();

    /** A URL the app PUTs the file to; the content type and length are part of the signature. */
    PresignedUrl presignPut(String key, String mime, long sizeBytes, Duration ttl);

    PresignedUrl presignGet(String key, String mime, Duration ttl);

    /** The stored object's size, if it exists. */
    Optional<Long> size(String key);

    /** The object's bytes; the caller closes the stream. */
    InputStream open(String key);

    void delete(String key);

    record PresignedUrl(
            String url, String method, java.util.Map<String, String> headers, java.time.Instant expiresAt) {}
}
