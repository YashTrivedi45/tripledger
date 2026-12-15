package app.tripledger.finance.infrastructure;

import app.tripledger.finance.application.Contribution;
import app.tripledger.finance.application.ContributionRepository;
import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ContributionStatus;
import app.tripledger.finance.domain.PaymentMethod;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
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
class MongoContributionRepository implements ContributionRepository {

    private final MongoCollection<ContributionDocument> contributions;

    MongoContributionRepository(Collections collections) {
        this.contributions = collections.of(ContributionDocument.class);
    }

    @Override
    public Contribution insert(Contribution c) {
        try {
            MongoTx.insert(contributions, toDocument(c));
        } catch (RuntimeException e) {
            var dup = MongoErrors.duplicateKey(e);
            if (dup.isPresent()) {
                throw new DuplicateException(dup.get().contains("ux_group_reference") ? "reference" : "clientRef");
            }
            throw e;
        }
        return c;
    }

    @Override
    public Optional<Contribution> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(MongoTx.findOne(
                        contributions, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoContributionRepository::toContribution);
    }

    @Override
    public Optional<Contribution> findByClientRef(ObjectId groupId, String clientRef) {
        return Optional.ofNullable(MongoTx.findOne(
                        contributions, Filters.and(Filters.eq("groupId", groupId), Filters.eq("clientRef", clientRef))))
                .map(MongoContributionRepository::toContribution);
    }

    @Override
    public Optional<Contribution> updateIfVersion(Contribution c) {
        ContributionDocument saved = MongoTx.findOneAndReplace(
                contributions,
                Filters.and(
                        Filters.eq("_id", c.id()),
                        Filters.eq("groupId", c.groupId()),
                        Filters.eq("version", c.version() - 1)),
                toDocument(c));
        return saved == null ? Optional.empty() : Optional.of(c);
    }

    @Override
    public List<Contribution> list(ObjectId groupId, ObjectId memberId, int limit) {
        Bson filter = memberId == null
                ? Filters.eq("groupId", groupId)
                : Filters.and(Filters.eq("groupId", groupId), Filters.eq("memberId", memberId));
        return MongoTx.find(contributions, filter)
                .sort(Sorts.descending("_id"))
                .limit(limit)
                .map(MongoContributionRepository::toContribution)
                .into(new ArrayList<>());
    }

    @Override
    public List<Contribution> listProposed(ObjectId groupId) {
        return MongoTx.list(
                        contributions,
                        Filters.and(
                                Filters.eq("groupId", groupId),
                                Filters.eq("status", ContributionStatus.PROPOSED.name())),
                        Sorts.ascending("_id"))
                .stream()
                .map(MongoContributionRepository::toContribution)
                .toList();
    }

    static ContributionDocument toDocument(Contribution c) {
        ContributionDocument d = new ContributionDocument();
        d.id = c.id();
        d.groupId = c.groupId();
        d.clientRef = c.clientRef();
        d.memberId = c.memberId();
        d.amount = c.amount();
        d.currency = c.currency();
        d.method = c.method().name();
        d.reference = c.reference();
        d.note = c.note();
        d.status = c.status().name();
        d.proposedByMemberId = c.proposedByMemberId();
        d.confirmedByMemberId = c.confirmedByMemberId();
        d.confirmedAt = c.confirmedAt();
        d.closedByMemberId = c.closedByMemberId();
        d.closedAt = c.closedAt();
        d.closeReason = c.closeReason();
        d.journalId = c.journalId();
        d.createdAt = c.createdAt();
        d.updatedAt = c.updatedAt();
        d.version = c.version();
        return d;
    }

    static Contribution toContribution(ContributionDocument d) {
        return new Contribution(
                d.id,
                d.groupId,
                d.clientRef,
                d.memberId,
                Amounts.of(d.amount),
                d.currency,
                PaymentMethod.valueOf(d.method),
                d.reference,
                d.note,
                ContributionStatus.valueOf(d.status),
                d.proposedByMemberId,
                d.confirmedByMemberId,
                d.confirmedAt,
                d.closedByMemberId,
                d.closedAt,
                d.closeReason,
                d.journalId,
                d.createdAt,
                d.updatedAt,
                d.version);
    }
}
