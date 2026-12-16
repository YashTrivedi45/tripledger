package app.tripledger.notification.application;

import app.tripledger.notification.domain.PushStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.bson.types.ObjectId;

public interface NotificationRepository {

    /** Inserts unless this user already has one with the same dedupe key; true if inserted. */
    boolean insertIfNew(Notification n);

    /** Newest first; {@code before} null for the latest. */
    List<Notification> forUser(ObjectId userId, ObjectId before, int limit);

    long unreadCount(ObjectId userId);

    /** Marks the given ones (or all, when {@code ids} is null) as read. */
    long markRead(ObjectId userId, Collection<ObjectId> ids, Instant at);

    /** Claims up to {@code limit} notifications waiting to be pushed (or whose earlier claim lapsed). */
    List<Notification> claimForPush(Instant now, Instant leaseUntil, int limit);

    void setPush(ObjectId id, PushStatus status, String error);

    /** Deletes the user's personal feed (account deletion). The group records the items pointed to stay. */
    void deleteAllForUser(ObjectId userId);
}
