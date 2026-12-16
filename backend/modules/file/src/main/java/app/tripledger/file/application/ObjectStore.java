package app.tripledger.file.application;

import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;

/** Private object storage reached only through short-lived presigned URLs (S3-compatible). */
public interface ObjectStore {

    /** False when storage is not configured: receipts are then unavailable, everything else works. */
    boolean available();

    /** Checks that the bucket can be reached with the configured credentials; throws if not. */
    void ping();

    /** A URL the app PUTs the file to; the content type and length are part of the signature. */
    PresignedUrl presignPut(String key, String mime, long sizeBytes, Duration ttl);

    PresignedUrl presignGet(String key, String mime, Duration ttl);

    /** A download link that saves as {@code fileName} (ASCII letters, digits, '-', '_' and '.' only). */
    PresignedUrl presignDownload(String key, String mime, String fileName, Duration ttl);

    /** Stores a file the server made itself (e.g. an export). */
    void put(String key, byte[] bytes, String mime);

    /** The stored object's size, if it exists. */
    Optional<Long> size(String key);

    /** The object's bytes; the caller closes the stream. */
    InputStream open(String key);

    void delete(String key);

    record PresignedUrl(
            String url, String method, java.util.Map<String, String> headers, java.time.Instant expiresAt) {}
}
