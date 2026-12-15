package app.tripledger.identity.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** MongoDB representation of a user ({@code users}). */
@MongoEntity(collection = "users")
public class UserDocument {

    @BsonId
    public ObjectId id;

    public String email;
    public String phone;
    public String passwordHash;
    public String displayName;
    public String upiVpa;
    public String status;
    public Instant createdAt;
    public Instant updatedAt;
}
