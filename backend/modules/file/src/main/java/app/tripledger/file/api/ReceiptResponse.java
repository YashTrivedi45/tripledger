package app.tripledger.file.api;

import app.tripledger.file.application.ObjectStore;
import app.tripledger.file.application.Receipt;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ReceiptResponse(
        String id,
        String mime,
        long sizeBytes,
        String sha256,
        String status,
        String uploadedBy,
        List<LinkResponse> linked,
        Instant createdAt,
        String duplicateOf,
        Url url) {

    public record LinkResponse(String type, String id) {}

    /** A presigned URL: send {@code headers} with the request; it stops working at {@code expiresAt}. */
    public record Url(String url, String method, Map<String, String> headers, Instant expiresAt) {

        static Url of(ObjectStore.PresignedUrl u) {
            return new Url(u.url(), u.method(), u.headers(), u.expiresAt());
        }
    }

    static ReceiptResponse of(Receipt r, String duplicateOf, ObjectStore.PresignedUrl url) {
        return new ReceiptResponse(
                r.id().toHexString(),
                r.mime(),
                r.sizeBytes(),
                r.sha256(),
                r.status().name(),
                r.uploadedByMemberId().toHexString(),
                r.linked().stream()
                        .map(l -> new LinkResponse(l.type(), l.id().toHexString()))
                        .toList(),
                r.createdAt(),
                duplicateOf,
                url == null ? null : Url.of(url));
    }
}
