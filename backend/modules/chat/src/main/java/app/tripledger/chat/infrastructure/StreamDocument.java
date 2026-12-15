package app.tripledger.chat.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** Per-group chat counters ({@code chat_streams}, {@code _id} = groupId). */
@MongoEntity(collection = "chat_streams")
public class StreamDocument {

    @BsonId
    public ObjectId id;

    /** Last assigned message sequence number. */
    public long seq;
    /** Last change number (every create, edit and delete). */
    public long rev;

    public ObjectId lastMessageId;
    public Instant updatedAt;
}
