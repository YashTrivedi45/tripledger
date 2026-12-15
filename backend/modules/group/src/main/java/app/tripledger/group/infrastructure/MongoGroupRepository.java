package app.tripledger.group.infrastructure;

import app.tripledger.group.application.Group;
import app.tripledger.group.application.GroupRepository;
import app.tripledger.group.domain.GroupStatus;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoGroupRepository implements GroupRepository {

    @ApplicationScoped
    static class Documents implements PanacheMongoRepositoryBase<GroupDocument, ObjectId> {}

    private final Documents documents;

    MongoGroupRepository(Documents documents) {
        this.documents = documents;
    }

    @Override
    public Group insert(Group group) {
        GroupDocument d = toDocument(group);
        d.memberSeq = group.memberCount();
        documents.persist(d);
        return toGroup(d);
    }

    @Override
    public Optional<Group> findById(ObjectId id) {
        return documents.findByIdOptional(id).map(MongoGroupRepository::toGroup);
    }

    @Override
    public List<Group> findByIds(Collection<ObjectId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return documents.list("_id in ?1", List.copyOf(ids)).stream()
                .map(MongoGroupRepository::toGroup)
                .toList();
    }

    @Override
    public Optional<Group> updateIfVersion(Group group) {
        // Only the fields a Group record owns are written; counters (memberCount, memberSeq, ledgerSeq) are changed
        // solely by their own atomic operations so a concurrent join cannot be lost.
        GroupDocument d = toDocument(group);
        GroupDocument saved = MongoTx.findOneAndUpdate(
                documents.mongoCollection(),
                GroupDocument.class,
                Filters.and(Filters.eq("_id", group.id()), Filters.eq("version", group.version())),
                Updates.combine(
                        Updates.set("name", d.name),
                        Updates.set("description", d.description),
                        Updates.set("startDate", d.startDate),
                        Updates.set("endDate", d.endDate),
                        Updates.set("currency", d.currency),
                        Updates.set("status", d.status),
                        Updates.set("fund", d.fund),
                        Updates.set("settings", d.settings),
                        Updates.set("updatedAt", d.updatedAt),
                        Updates.set("deletedAt", group.status() == GroupStatus.DELETED ? d.updatedAt : null),
                        Updates.inc("version", 1L)));
        return Optional.ofNullable(saved).map(MongoGroupRepository::toGroup);
    }

    @Override
    public int nextJoinOrder(ObjectId groupId) {
        GroupDocument d = MongoTx.findOneAndUpdate(
                documents.mongoCollection(),
                GroupDocument.class,
                Filters.eq("_id", groupId),
                Updates.inc("memberSeq", 1));
        if (d == null) {
            throw new IllegalStateException("Group not found: " + groupId);
        }
        return d.memberSeq;
    }

    @Override
    public void adjustMemberCount(ObjectId groupId, int delta) {
        MongoTx.updateOne(
                documents.mongoCollection(),
                GroupDocument.class,
                Filters.eq("_id", groupId),
                Updates.inc("memberCount", delta));
    }

    static Group toGroup(GroupDocument d) {
        Group.FundConfig fund = d.fund == null
                ? new Group.FundConfig(false, null, null, null)
                : new Group.FundConfig(
                        d.fund.enabled, d.fund.targetPerMember, d.fund.custodianMemberId, d.fund.dueDate);
        Group.Settings settings = d.settings == null
                ? new Group.Settings(true, false)
                : new Group.Settings(d.settings.aiEnabled, d.settings.membersSeeAllBalances);
        return new Group(
                d.id,
                d.name,
                d.description,
                d.startDate,
                d.endDate,
                d.currency,
                GroupStatus.valueOf(d.status),
                d.createdByUserId,
                fund,
                settings,
                d.ledgerSeq,
                d.memberCount,
                d.createdAt,
                d.updatedAt,
                d.version);
    }

    static GroupDocument toDocument(Group g) {
        GroupDocument d = new GroupDocument();
        d.id = g.id();
        d.name = g.name();
        d.description = g.description();
        d.startDate = g.startDate();
        d.endDate = g.endDate();
        d.currency = g.currency();
        d.status = g.status().name();
        d.createdByUserId = g.createdByUserId();
        d.fund = new GroupDocument.Fund();
        d.fund.enabled = g.fund().enabled();
        d.fund.targetPerMember = g.fund().targetPerMember();
        d.fund.custodianMemberId = g.fund().custodianMemberId();
        d.fund.dueDate = g.fund().dueDate();
        d.settings = new GroupDocument.Settings();
        d.settings.aiEnabled = g.settings().aiEnabled();
        d.settings.membersSeeAllBalances = g.settings().membersSeeAllBalances();
        d.ledgerSeq = g.ledgerSeq();
        d.memberCount = g.memberCount();
        d.createdAt = g.createdAt();
        d.updatedAt = g.updatedAt();
        d.version = g.version();
        return d;
    }
}
