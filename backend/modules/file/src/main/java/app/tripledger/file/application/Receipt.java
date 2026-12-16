package app.tripledger.file.application;

import app.tripledger.file.domain.ReceiptStatus;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * A receipt image or PDF in object storage. {@code storageKey} is the object's key, never a URL: links are made on
 * request and expire. {@code linked}: what it is evidence for (an expense, a payment).
 */
public record Receipt(
        ObjectId id,
        ObjectId groupId,
        ObjectId uploadedByMemberId,
        String storageKey,
        String mime,
        long sizeBytes,
        String sha256,
        ReceiptStatus status,
        String rejectReason,
        List<Link> linked,
        Instant createdAt,
        Instant completedAt,
        long version) {

    public static final String EXPENSE = "EXPENSE";
    public static final String PAYMENT = "PAYMENT";

    public record Link(String type, ObjectId id, ObjectId byMemberId, Instant at) {}

    /** Uploaded and verified. */
    public boolean isReady() {
        return status == ReceiptStatus.READY;
    }

    public boolean isLinkedTo(String type, ObjectId id) {
        return linked.stream().anyMatch(l -> l.type().equals(type) && l.id().equals(id));
    }
}
