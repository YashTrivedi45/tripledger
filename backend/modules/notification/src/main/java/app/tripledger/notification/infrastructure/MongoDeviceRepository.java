package app.tripledger.notification.infrastructure;

import app.tripledger.notification.application.DeviceRepository;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoDeviceRepository implements DeviceRepository {

    private final MongoCollection<DeviceDocument> devices;

    MongoDeviceRepository(app.tripledger.platform.mongo.Collections collections) {
        this.devices = collections.of(DeviceDocument.class);
    }

    @Override
    public void upsert(ObjectId userId, String deviceId, String token, String platform) {
        // A token belongs to one install: if it moved to another account (sign-out, sign-in), drop the old link.
        devices.deleteMany(Filters.and(
                Filters.eq("expoPushToken", token),
                Filters.or(Filters.ne("userId", userId), Filters.ne("deviceId", deviceId))));
        devices.updateOne(
                Filters.and(Filters.eq("userId", userId), Filters.eq("deviceId", deviceId)),
                Updates.combine(
                        Updates.set("expoPushToken", token),
                        Updates.set("platform", platform),
                        Updates.set("updatedAt", Instant.now())),
                new UpdateOptions().upsert(true));
    }

    @Override
    public void delete(ObjectId userId, String deviceId) {
        devices.deleteOne(Filters.and(Filters.eq("userId", userId), Filters.eq("deviceId", deviceId)));
    }

    @Override
    public Map<ObjectId, List<String>> tokens(Collection<ObjectId> userIds) {
        Map<ObjectId, List<String>> out = new HashMap<>();
        for (DeviceDocument d : devices.find(Filters.in("userId", userIds)).into(new ArrayList<>())) {
            out.computeIfAbsent(d.userId, k -> new ArrayList<>()).add(d.expoPushToken);
        }
        return out;
    }

    @Override
    public void removeToken(String token) {
        devices.deleteMany(Filters.eq("expoPushToken", token));
    }

    @Override
    public void deleteAllForUser(ObjectId userId) {
        MongoTx.deleteMany(devices, Filters.eq("userId", userId));
    }
}
