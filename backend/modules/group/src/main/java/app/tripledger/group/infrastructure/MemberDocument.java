package app.tripledger.group.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.List;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** MongoDB representation of a membership ({@code group_members}). */
@MongoEntity(collection = "group_members")
public class MemberDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId userId;
    public String displayName;
    /** Comparison key of displayName; {@code null} once removed so the name can be reused (unique partial index). */
    public String nameKey;

    public List<String> aliases;
    public String role;
    public String status;
    public int joinOrder;
    public Instant joinedAt;
    public Instant leftAt;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;
}
