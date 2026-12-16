package app.tripledger.file.application;

import app.tripledger.file.domain.ReceiptStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface ReceiptRepository {

    void insert(Receipt receipt);

    Optional<Receipt> findById(ObjectId groupId, ObjectId id);

    /** Moves a pending receipt to READY or REJECTED; false if it is no longer pending. */
    boolean complete(ObjectId groupId, ObjectId id, ReceiptStatus status, String rejectReason, Instant at);

    /** Adds a link (append-only); no-op if already linked. */
    void link(ObjectId groupId, ObjectId id, Receipt.Link link);

    List<Receipt> linkedTo(ObjectId groupId, String type, ObjectId targetId);

    /** Another READY receipt in the group with the same content. */
    Optional<Receipt> findReadyBySha256(ObjectId groupId, String sha256, ObjectId excludeId);
}
