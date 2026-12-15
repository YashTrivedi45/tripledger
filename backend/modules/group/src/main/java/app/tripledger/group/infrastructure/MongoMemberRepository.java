package app.tripledger.group.infrastructure;

import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberRepository;
import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.MemberNames;
import app.tripledger.group.domain.MemberStatus;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.model.Filters;
import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoMemberRepository implements MemberRepository {

    @ApplicationScoped
    static class Documents implements PanacheMongoRepositoryBase<MemberDocument, ObjectId> {}

    private final Documents documents;

    MongoMemberRepository(Documents documents) {
        this.documents = documents;
    }

    @Override
    public Member insert(Member member) {
        MemberDocument d = toDocument(member);
        try {
            documents.persist(d);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        return toMember(d);
    }

    @Override
    public Optional<Member> findById(ObjectId groupId, ObjectId memberId) {
        return documents
                .find("_id = ?1 and groupId = ?2", memberId, groupId)
                .firstResultOptional()
                .map(MongoMemberRepository::toMember);
    }

    @Override
    public Optional<Member> findByUser(ObjectId groupId, ObjectId userId) {
        return documents
                .find("groupId = ?1 and userId = ?2", groupId, userId)
                .firstResultOptional()
                .map(MongoMemberRepository::toMember);
    }

    @Override
    public List<Member> findActiveByUser(ObjectId userId) {
        return documents.list("userId = ?1 and status = ?2", userId, MemberStatus.ACTIVE.name()).stream()
                .map(MongoMemberRepository::toMember)
                .toList();
    }

    @Override
    public List<Member> listByGroup(ObjectId groupId, boolean includeRemoved) {
        var docs = includeRemoved
                ? documents.list("groupId", Sort.ascending("joinOrder"), groupId)
                : documents.list(
                        "groupId = ?1 and status != ?2",
                        Sort.ascending("joinOrder"),
                        groupId,
                        MemberStatus.REMOVED.name());
        return docs.stream().map(MongoMemberRepository::toMember).toList();
    }

    @Override
    public Optional<Member> updateIfVersion(Member member) {
        MemberDocument replacement = toDocument(member);
        replacement.version = member.version() + 1;
        try {
            MemberDocument saved = MongoTx.findOneAndReplace(
                    documents.mongoCollection(),
                    MemberDocument.class,
                    Filters.and(
                            Filters.eq("_id", member.id()),
                            Filters.eq("groupId", member.groupId()),
                            Filters.eq("version", member.version())),
                    replacement);
            return Optional.ofNullable(saved).map(MongoMemberRepository::toMember);
        } catch (RuntimeException e) {
            throw translate(e);
        }
    }

    @Override
    public long countActiveAdmins(ObjectId groupId) {
        return MongoTx.count(
                documents.mongoCollection(),
                MemberDocument.class,
                Filters.and(
                        Filters.eq("groupId", groupId),
                        Filters.eq("role", GroupRole.ADMIN.name()),
                        Filters.eq("status", MemberStatus.ACTIVE.name())));
    }

    private static RuntimeException translate(RuntimeException e) {
        return MongoErrors.duplicateKey(e)
                .<RuntimeException>map(m -> new DuplicateNameException())
                .orElse(e);
    }

    static Member toMember(MemberDocument d) {
        return new Member(
                d.id,
                d.groupId,
                d.userId,
                d.displayName,
                d.aliases == null ? List.of() : List.copyOf(d.aliases),
                GroupRole.valueOf(d.role),
                MemberStatus.valueOf(d.status),
                d.joinOrder,
                d.joinedAt,
                d.leftAt,
                d.createdAt,
                d.updatedAt,
                d.version);
    }

    static MemberDocument toDocument(Member m) {
        MemberDocument d = new MemberDocument();
        d.id = m.id();
        d.groupId = m.groupId();
        d.userId = m.userId();
        d.displayName = m.displayName();
        d.nameKey = m.status() == MemberStatus.REMOVED ? null : MemberNames.key(m.displayName());
        d.aliases = m.aliases();
        d.role = m.role().name();
        d.status = m.status().name();
        d.joinOrder = m.joinOrder();
        d.joinedAt = m.joinedAt();
        d.leftAt = m.leftAt();
        d.createdAt = m.createdAt();
        d.updatedAt = m.updatedAt();
        d.version = m.version();
        return d;
    }
}
