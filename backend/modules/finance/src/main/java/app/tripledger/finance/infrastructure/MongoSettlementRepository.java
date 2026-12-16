package app.tripledger.finance.infrastructure;

import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementRepository;
import app.tripledger.finance.domain.Amounts;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoSettlementRepository implements SettlementRepository {

    private final MongoCollection<SettlementDocument> plans;

    MongoSettlementRepository(Collections collections) {
        this.plans = collections.of(SettlementDocument.class);
    }

    @Override
    public SettlementPlan insert(SettlementPlan plan) {
        try {
            MongoTx.insert(plans, toDocument(plan));
        } catch (RuntimeException e) {
            if (MongoErrors.duplicateKey(e).isPresent()) {
                throw new DuplicateVersionException();
            }
            throw e;
        }
        return plan;
    }

    @Override
    public Optional<SettlementPlan> latest(ObjectId groupId) {
        return MongoTx.find(plans, Filters.eq("groupId", groupId))
                .sort(Sorts.descending("planVersion"))
                .limit(1)
                .map(MongoSettlementRepository::toPlan)
                .into(new ArrayList<>())
                .stream()
                .findFirst();
    }

    @Override
    public Optional<SettlementPlan> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(
                        MongoTx.findOne(plans, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoSettlementRepository::toPlan);
    }

    @Override
    public List<SettlementPlan> history(ObjectId groupId, int limit) {
        return MongoTx.find(plans, Filters.eq("groupId", groupId))
                .sort(Sorts.descending("planVersion"))
                .limit(limit)
                .map(MongoSettlementRepository::toPlan)
                .into(new ArrayList<>());
    }

    @Override
    public List<ObjectId> groupsWithPublishedPlans(int limit) {
        return MongoTx.find(plans, Filters.eq("status", SettlementPlan.PUBLISHED))
                .sort(com.mongodb.client.model.Sorts.ascending("groupId"))
                .limit(limit)
                .map(d -> d.groupId)
                .into(new java.util.ArrayList<>())
                .stream()
                .distinct()
                .toList();
    }

    @Override
    public void setStatus(ObjectId groupId, ObjectId id, String status) {
        MongoTx.updateOne(
                plans,
                Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId)),
                Updates.set("status", status));
    }

    @Override
    public void publish(ObjectId groupId, ObjectId id, ObjectId byMemberId, Instant at) {
        MongoTx.updateOne(
                plans,
                Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId)),
                Updates.combine(
                        Updates.set("status", SettlementPlan.PUBLISHED),
                        Updates.set("publishedAt", at),
                        Updates.set("publishedByMemberId", byMemberId)));
    }

    static SettlementDocument toDocument(SettlementPlan p) {
        SettlementDocument d = new SettlementDocument();
        d.id = p.id();
        d.groupId = p.groupId();
        d.planVersion = p.planVersion();
        d.basedOnLedgerSeq = p.basedOnLedgerSeq();
        d.status = p.status();
        d.ledgerNets = p.ledgerNets();
        d.outstanding = p.outstanding();
        d.fundBalance = p.fundBalance();
        d.fundRemaining = p.fundRemaining();
        d.custodianMemberId = p.custodianMemberId();
        d.steps = p.steps().stream()
                .map(s -> {
                    SettlementDocument.Step x = new SettlementDocument.Step();
                    x.stepId = s.id();
                    x.kind = s.kind();
                    x.fromMemberId = s.fromMemberId();
                    x.toMemberId = s.toMemberId();
                    x.amount = s.amount();
                    return x;
                })
                .toList();
        d.reserved = p.reserved().stream()
                .map(r -> {
                    SettlementDocument.Reserved x = new SettlementDocument.Reserved();
                    x.paymentId = r.paymentId();
                    x.fromMemberId = r.fromMemberId();
                    x.toMemberId = r.toMemberId();
                    x.amount = r.amount();
                    return x;
                })
                .toList();
        d.totalReceivable = p.totalReceivable();
        d.totalPayable = p.totalPayable();
        d.algorithm = p.algorithm();
        d.createdAt = p.createdAt();
        d.publishedAt = p.publishedAt();
        d.publishedByMemberId = p.publishedByMemberId();
        return d;
    }

    static SettlementPlan toPlan(SettlementDocument d) {
        return new SettlementPlan(
                d.id,
                d.groupId,
                d.planVersion,
                d.basedOnLedgerSeq,
                d.status,
                scaled(d.ledgerNets),
                scaled(d.outstanding),
                Amounts.of(d.fundBalance),
                Amounts.of(d.fundRemaining),
                d.custodianMemberId,
                d.steps == null
                        ? List.of()
                        : d.steps.stream()
                                .map(s -> new SettlementPlan.Step(
                                        s.stepId, s.kind, s.fromMemberId, s.toMemberId, Amounts.of(s.amount)))
                                .toList(),
                d.reserved == null
                        ? List.of()
                        : d.reserved.stream()
                                .map(r -> new SettlementPlan.Reserved(
                                        r.paymentId, r.fromMemberId, r.toMemberId, Amounts.of(r.amount)))
                                .toList(),
                Amounts.of(d.totalReceivable),
                Amounts.of(d.totalPayable),
                d.algorithm,
                d.createdAt,
                d.publishedAt,
                d.publishedByMemberId);
    }

    private static Map<String, BigDecimal> scaled(Map<String, BigDecimal> m) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (m != null) {
            m.forEach((k, v) -> out.put(k, Amounts.of(v)));
        }
        return out;
    }
}
