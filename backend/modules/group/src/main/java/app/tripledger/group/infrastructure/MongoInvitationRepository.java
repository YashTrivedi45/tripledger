package app.tripledger.group.infrastructure;

import app.tripledger.group.application.Invitation;
import app.tripledger.group.application.InvitationRepository;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoInvitationRepository implements InvitationRepository {

    private final MongoCollection<InvitationDocument> invitations;

    MongoInvitationRepository(Collections collections) {
        this.invitations = collections.of(InvitationDocument.class);
    }

    @Override
    public Invitation insert(Invitation inv) {
        InvitationDocument d = new InvitationDocument();
        d.id = inv.id();
        d.groupId = inv.groupId();
        d.code = inv.code();
        d.createdByMemberId = inv.createdByMemberId();
        d.placeholderMemberId = inv.placeholderMemberId();
        d.maxUses = inv.maxUses();
        d.uses = inv.uses();
        d.expiresAt = inv.expiresAt();
        d.status = inv.status().name();
        d.createdAt = inv.createdAt();
        MongoTx.insert(invitations, d);
        return toInvitation(d);
    }

    @Override
    public Optional<Invitation> findByCode(String code) {
        return Optional.ofNullable(MongoTx.findOne(invitations, Filters.eq("code", code)))
                .map(MongoInvitationRepository::toInvitation);
    }

    @Override
    public Optional<Invitation> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(MongoTx.findOne(
                        invitations, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoInvitationRepository::toInvitation);
    }

    @Override
    public List<Invitation> listByGroup(ObjectId groupId) {
        return MongoTx.list(invitations, Filters.eq("groupId", groupId), Sorts.descending("createdAt")).stream()
                .map(MongoInvitationRepository::toInvitation)
                .toList();
    }

    @Override
    public void revoke(ObjectId groupId, ObjectId id) {
        MongoTx.updateOne(
                invitations,
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.eq("groupId", groupId),
                        Filters.eq("status", Invitation.Status.ACTIVE.name())),
                Updates.combine(
                        Updates.set("status", Invitation.Status.REVOKED.name()),
                        Updates.set("revokedAt", Instant.now())));
    }

    @Override
    public boolean tryUse(ObjectId id, Instant now) {
        long modified = MongoTx.updateOne(
                        invitations,
                        Filters.and(
                                Filters.eq("_id", id),
                                Filters.eq("status", Invitation.Status.ACTIVE.name()),
                                Filters.gt("expiresAt", now),
                                Filters.expr(new Document("$lt", List.of("$uses", "$maxUses")))),
                        Updates.inc("uses", 1))
                .getModifiedCount();
        return modified == 1;
    }

    static Invitation toInvitation(InvitationDocument d) {
        return new Invitation(
                d.id,
                d.groupId,
                d.code,
                d.createdByMemberId,
                d.placeholderMemberId,
                d.maxUses,
                d.uses,
                d.expiresAt,
                Invitation.Status.valueOf(d.status),
                d.createdAt);
    }
}
