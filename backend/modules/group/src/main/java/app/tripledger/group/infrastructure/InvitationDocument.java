package app.tripledger.group.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** MongoDB representation of an invitation ({@code invitations}). */
@MongoEntity(collection = "invitations")
public class InvitationDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public String code;
    public ObjectId createdByMemberId;
    public ObjectId placeholderMemberId;
    public int maxUses;
    public int uses;
    public Instant expiresAt;
    public String status;
    public Instant createdAt;
    public Instant revokedAt;
}
