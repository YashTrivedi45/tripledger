package app.tripledger.notification.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "notifications")
public class NotificationDocument {

    @BsonId
    public ObjectId id;

    public ObjectId userId;
    public ObjectId groupId;
    public String type;
    public String title;
    public String body;
    public Map<String, String> data;
    public String dedupeKey;
    public Instant readAt;
    public String pushStatus;
    public String pushError;
    public Instant pushLeaseUntil;
    public Instant createdAt;
}
