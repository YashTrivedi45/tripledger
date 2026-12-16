package app.tripledger.notification.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "devices")
public class DeviceDocument {

    @BsonId
    public ObjectId id;

    public ObjectId userId;
    /** A random id the app generates once per install; not a hardware identifier. */
    public String deviceId;

    public String expoPushToken;
    public String platform;
    public Instant updatedAt;
}
