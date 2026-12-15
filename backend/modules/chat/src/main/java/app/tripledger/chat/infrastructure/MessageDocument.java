package app.tripledger.chat.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.List;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** MongoDB representation of a chat message ({@code chat_messages}). */
@MongoEntity(collection = "chat_messages")
public class MessageDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public long seq;
    public long rev;
    public String clientMessageId;
    public ObjectId senderMemberId;
    public ObjectId senderUserId;
    public String kind;
    public String text;
    public ObjectId replyToMessageId;
    public List<EditDocument> editHistory;
    public Instant editedAt;
    public boolean deleted;
    public Instant deletedAt;
    public ObjectId deletedByMemberId;
    public Instant createdAt;
    public Instant updatedAt;

    public static class EditDocument {
        public String text;
        public Instant editedAt;
    }
}
