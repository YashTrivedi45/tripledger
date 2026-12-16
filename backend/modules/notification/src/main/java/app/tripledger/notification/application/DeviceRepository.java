package app.tripledger.notification.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** Phones registered for push. Only the Expo push token is kept: no phone number or device identifier. */
public interface DeviceRepository {

    void upsert(ObjectId userId, String deviceId, String token, String platform);

    void delete(ObjectId userId, String deviceId);

    /** userId → their push tokens. */
    Map<ObjectId, List<String>> tokens(Collection<ObjectId> userIds);

    /** Forgets a token Expo says is no longer valid (app uninstalled). */
    void removeToken(String token);

    /** Forgets every phone of the user (account deletion). */
    void deleteAllForUser(ObjectId userId);
}
