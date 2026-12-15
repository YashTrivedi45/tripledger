package app.tripledger.chat.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** How far a member has read a group's chat ({@code chat_read_states}). */
@MongoEntity(collection = "chat_read_states")
public class ReadStateDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId memberId;
    public long lastReadSeq;
    public Instant updatedAt;
}
