package app.tripledger.payment.infrastructure;

import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentRepository;
import app.tripledger.payment.domain.PaymentStatus;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoSettlementPaymentRepository implements SettlementPaymentRepository {

    private final MongoCollection<SettlementPaymentDocument> payments;

    MongoSettlementPaymentRepository(Collections collections) {
        this.payments = collections.of(SettlementPaymentDocument.class);
    }

    @Override
    public void insert(SettlementPayment p) {
        MongoTx.insert(payments, toDocument(p));
    }

    @Override
    public Optional<SettlementPayment> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(
                        MongoTx.findOne(payments, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoSettlementPaymentRepository::toPayment);
    }

    @Override
    public Optional<SettlementPayment> updateIfVersion(SettlementPayment p) {
        SettlementPaymentDocument saved = MongoTx.findOneAndReplace(
                payments,
                Filters.and(
                        Filters.eq("_id", p.id()),
                        Filters.eq("groupId", p.groupId()),
                        Filters.eq("version", p.version() - 1)),
                toDocument(p));
        return saved == null ? Optional.empty() : Optional.of(p);
    }

    @Override
    public List<SettlementPayment> list(ObjectId groupId, PaymentStatus status, int limit) {
        Bson filter = status == null
                ? Filters.eq("groupId", groupId)
                : Filters.and(Filters.eq("groupId", groupId), Filters.eq("status", status.name()));
        return MongoTx.find(payments, filter)
                .sort(Sorts.descending("_id"))
                .limit(limit)
                .map(MongoSettlementPaymentRepository::toPayment)
                .into(new ArrayList<>());
    }

    static SettlementPaymentDocument toDocument(SettlementPayment p) {
        SettlementPaymentDocument d = new SettlementPaymentDocument();
        d.id = p.id();
        d.groupId = p.groupId();
        d.settlementId = p.settlementId();
        d.planVersion = p.planVersion();
        d.stepId = p.stepId();
        d.stepKind = p.stepKind();
        d.fromMemberId = p.fromMemberId();
        d.toMemberId = p.toMemberId();
        d.executorMemberId = p.executorMemberId();
        d.amount = p.amount();
        d.currency = p.currency();
        d.note = p.note();
        d.status = p.status().name();
        d.recordedByMemberId = p.recordedByMemberId();
        d.confirmedByMemberId = p.confirmedByMemberId();
        d.confirmedAt = p.confirmedAt();
        d.cancelledByMemberId = p.cancelledByMemberId();
        d.cancelledAt = p.cancelledAt();
        d.cancelReason = p.cancelReason();
        d.journalId = p.journalId();
        d.createdAt = p.createdAt();
        d.updatedAt = p.updatedAt();
        d.version = p.version();
        return d;
    }

    static SettlementPayment toPayment(SettlementPaymentDocument d) {
        return new SettlementPayment(
                d.id,
                d.groupId,
                d.settlementId,
                d.planVersion,
                d.stepId,
                d.stepKind,
                d.fromMemberId,
                d.toMemberId,
                d.executorMemberId,
                d.amount == null ? null : d.amount.setScale(2),
                d.currency,
                d.note,
                PaymentStatus.valueOf(d.status),
                d.recordedByMemberId,
                d.confirmedByMemberId,
                d.confirmedAt,
                d.cancelledByMemberId,
                d.cancelledAt,
                d.cancelReason,
                d.journalId,
                d.createdAt,
                d.updatedAt,
                d.version);
    }
}
