package app.tripledger.group.infrastructure;

import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberRepository;
import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.MemberNames;
import app.tripledger.group.domain.MemberStatus;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoMemberRepository implements MemberRepository {

    private final MongoCollection<MemberDocument> members;

    MongoMemberRepository(Collections collections) {
        this.members = collections.of(MemberDocument.class);
    }

    @Override
    public Member insert(Member member) {
        MemberDocument d = toDocument(member);
        try {
            MongoTx.insert(members, d);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        return toMember(d);
    }

    @Override
    public Optional<Member> findById(ObjectId groupId, ObjectId memberId) {
        return one(Filters.and(Filters.eq("_id", memberId), Filters.eq("groupId", groupId)));
    }

    @Override
    public Optional<Member> findByUser(ObjectId groupId, ObjectId userId) {
        return one(Filters.and(Filters.eq("groupId", groupId), Filters.eq("userId", userId)));
    }

    @Override
    public List<Member> findAllByUser(ObjectId userId) {
        return MongoTx.list(members, Filters.eq("userId", userId), null).stream()
                .map(MongoMemberRepository::toMember)
                .toList();
    }

    @Override
    public List<Member> findActiveByUser(ObjectId userId) {
        return MongoTx.list(
                        members,
                        Filters.and(Filters.eq("userId", userId), Filters.eq("status", MemberStatus.ACTIVE.name())),
                        null)
                .stream()
                .map(MongoMemberRepository::toMember)
                .toList();
    }

    @Override
    public List<Member> listByGroup(ObjectId groupId, boolean includeRemoved) {
        var filter = includeRemoved
                ? Filters.eq("groupId", groupId)
                : Filters.and(Filters.eq("groupId", groupId), Filters.ne("status", MemberStatus.REMOVED.name()));
        return MongoTx.list(members, filter, Sorts.ascending("joinOrder")).stream()
                .map(MongoMemberRepository::toMember)
                .toList();
    }

    @Override
    public Optional<Member> updateIfVersion(Member member) {
        MemberDocument replacement = toDocument(member);
        replacement.version = member.version() + 1;
        try {
            MemberDocument saved = MongoTx.findOneAndReplace(
                    members,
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
                members,
                Filters.and(
                        Filters.eq("groupId", groupId),
                        Filters.eq("role", GroupRole.ADMIN.name()),
                        Filters.eq("status", MemberStatus.ACTIVE.name())));
    }

    private Optional<Member> one(org.bson.conversions.Bson filter) {
        return Optional.ofNullable(MongoTx.findOne(members, filter)).map(MongoMemberRepository::toMember);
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
