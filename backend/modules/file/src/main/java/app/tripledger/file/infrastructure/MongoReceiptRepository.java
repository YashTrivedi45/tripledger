package app.tripledger.file.infrastructure;

import app.tripledger.file.application.Receipt;
import app.tripledger.file.application.ReceiptRepository;
import app.tripledger.file.domain.ReceiptStatus;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoReceiptRepository implements ReceiptRepository {

    private final MongoCollection<ReceiptDocument> receipts;

    MongoReceiptRepository(Collections collections) {
        this.receipts = collections.of(ReceiptDocument.class);
    }

    @Override
    public void insert(Receipt r) {
        MongoTx.insert(receipts, toDocument(r));
    }

    @Override
    public Optional<Receipt> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(
                        MongoTx.findOne(receipts, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoReceiptRepository::toReceipt);
    }

    @Override
    public boolean complete(ObjectId groupId, ObjectId id, ReceiptStatus status, String rejectReason, Instant at) {
        return MongoTx.updateOne(
                                receipts,
                                Filters.and(
                                        Filters.eq("_id", id),
                                        Filters.eq("groupId", groupId),
                                        Filters.eq("status", ReceiptStatus.PENDING_UPLOAD.name())),
                                Updates.combine(
                                        Updates.set("status", status.name()),
                                        Updates.set("rejectReason", rejectReason),
                                        Updates.set("completedAt", at),
                                        Updates.inc("version", 1L)))
                        .getModifiedCount()
                == 1;
    }

    @Override
    public void link(ObjectId groupId, ObjectId id, Receipt.Link link) {
        ReceiptDocument.LinkDocument d = toLink(link);
        MongoTx.updateOne(
                receipts,
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.eq("groupId", groupId),
                        Filters.not(Filters.elemMatch(
                                "linked",
                                Filters.and(Filters.eq("type", link.type()), Filters.eq("targetId", link.id()))))),
                Updates.combine(Updates.push("linked", d), Updates.inc("version", 1L)));
    }

    @Override
    public List<Receipt> linkedTo(ObjectId groupId, String type, ObjectId targetId) {
        return MongoTx.find(
                        receipts,
                        Filters.and(
                                Filters.eq("groupId", groupId),
                                Filters.elemMatch(
                                        "linked",
                                        Filters.and(Filters.eq("type", type), Filters.eq("targetId", targetId)))))
                .sort(Sorts.ascending("_id"))
                .map(MongoReceiptRepository::toReceipt)
                .into(new ArrayList<>());
    }

    @Override
    public Optional<Receipt> findReadyBySha256(ObjectId groupId, String sha256, ObjectId excludeId) {
        return Optional.ofNullable(MongoTx.findOne(
                        receipts,
                        Filters.and(
                                Filters.eq("groupId", groupId),
                                Filters.eq("sha256", sha256),
                                Filters.eq("status", ReceiptStatus.READY.name()),
                                Filters.ne("_id", excludeId))))
                .map(MongoReceiptRepository::toReceipt);
    }

    static ReceiptDocument toDocument(Receipt r) {
        ReceiptDocument d = new ReceiptDocument();
        d.id = r.id();
        d.groupId = r.groupId();
        d.uploadedByMemberId = r.uploadedByMemberId();
        d.storageKey = r.storageKey();
        d.mime = r.mime();
        d.sizeBytes = r.sizeBytes();
        d.sha256 = r.sha256();
        d.status = r.status().name();
        d.rejectReason = r.rejectReason();
        d.linked = r.linked().stream().map(MongoReceiptRepository::toLink).toList();
        d.createdAt = r.createdAt();
        d.completedAt = r.completedAt();
        d.version = r.version();
        return d;
    }

    private static ReceiptDocument.LinkDocument toLink(Receipt.Link l) {
        ReceiptDocument.LinkDocument d = new ReceiptDocument.LinkDocument();
        d.type = l.type();
        d.targetId = l.id();
        d.byMemberId = l.byMemberId();
        d.at = l.at();
        return d;
    }

    static Receipt toReceipt(ReceiptDocument d) {
        return new Receipt(
                d.id,
                d.groupId,
                d.uploadedByMemberId,
                d.storageKey,
                d.mime,
                d.sizeBytes,
                d.sha256,
                ReceiptStatus.valueOf(d.status),
                d.rejectReason,
                d.linked == null
                        ? List.of()
                        : d.linked.stream()
                                .map(l -> new Receipt.Link(l.type, l.targetId, l.byMemberId, l.at))
                                .toList(),
                d.createdAt,
                d.completedAt,
                d.version);
    }
}
