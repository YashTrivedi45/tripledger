package app.tripledger.notification.infrastructure;

import app.tripledger.notification.application.Notification;
import app.tripledger.notification.application.NotificationRepository;
import app.tripledger.notification.domain.NotificationType;
import app.tripledger.notification.domain.PushStatus;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

/** Notifications are not financial records; they are kept outside transactions and expire after 180 days. */
@ApplicationScoped
class MongoNotificationRepository implements NotificationRepository {

    private final MongoCollection<NotificationDocument> notifications;

    MongoNotificationRepository(Collections collections) {
        this.notifications = collections.of(NotificationDocument.class);
    }

    @Override
    public boolean insertIfNew(Notification n) {
        Bson filter = Filters.and(Filters.eq("userId", n.userId()), Filters.eq("dedupeKey", n.dedupeKey()));
        Bson insert = Updates.combine(
                Updates.setOnInsert("_id", n.id()),
                Updates.setOnInsert("groupId", n.groupId()),
                Updates.setOnInsert("type", n.type().name()),
                Updates.setOnInsert("title", n.title()),
                Updates.setOnInsert("body", n.body()),
                Updates.setOnInsert("data", n.data()),
                Updates.setOnInsert("pushStatus", n.pushStatus().name()),
                Updates.setOnInsert("createdAt", n.createdAt()));
        try {
            return notifications
                            .updateOne(filter, insert, new UpdateOptions().upsert(true))
                            .getUpsertedId()
                    != null;
        } catch (MongoException e) {
            if (MongoErrors.duplicateKey(e).isPresent()) {
                return false; // raced with the same notification
            }
            throw e;
        }
    }

    @Override
    public List<Notification> forUser(ObjectId userId, ObjectId before, int limit) {
        Bson filter = before == null
                ? Filters.eq("userId", userId)
                : Filters.and(Filters.eq("userId", userId), Filters.lt("_id", before));
        return notifications.find(filter).sort(Sorts.descending("_id")).limit(limit).into(new ArrayList<>()).stream()
                .map(MongoNotificationRepository::toDomain)
                .toList();
    }

    @Override
    public long unreadCount(ObjectId userId) {
        return notifications.countDocuments(Filters.and(Filters.eq("userId", userId), Filters.eq("readAt", null)));
    }

    @Override
    public long markRead(ObjectId userId, Collection<ObjectId> ids, Instant at) {
        Bson filter = Filters.and(Filters.eq("userId", userId), Filters.eq("readAt", null));
        if (ids != null) {
            filter = Filters.and(filter, Filters.in("_id", ids));
        }
        return notifications.updateMany(filter, Updates.set("readAt", at)).getModifiedCount();
    }

    @Override
    public List<Notification> claimForPush(Instant now, Instant leaseUntil, int limit) {
        Bson waiting = Filters.or(
                Filters.eq("pushStatus", PushStatus.PENDING.name()),
                Filters.and(Filters.eq("pushStatus", PushStatus.SENDING.name()), Filters.lt("pushLeaseUntil", now)));
        Bson claim = Updates.combine(
                Updates.set("pushStatus", PushStatus.SENDING.name()), Updates.set("pushLeaseUntil", leaseUntil));
        var options = new FindOneAndUpdateOptions().sort(Sorts.ascending("_id")).returnDocument(ReturnDocument.AFTER);
        List<Notification> claimed = new ArrayList<>();
        while (claimed.size() < limit) {
            NotificationDocument d = notifications.findOneAndUpdate(waiting, claim, options);
            if (d == null) {
                break;
            }
            claimed.add(toDomain(d));
        }
        return claimed;
    }

    @Override
    public void setPush(ObjectId id, PushStatus status, String error) {
        notifications.updateOne(
                Filters.eq("_id", id),
                Updates.combine(
                        Updates.set("pushStatus", status.name()),
                        Updates.set("pushError", error),
                        Updates.unset("pushLeaseUntil")));
    }

    private static Notification toDomain(NotificationDocument d) {
        return new Notification(
                d.id,
                d.userId,
                d.groupId,
                NotificationType.valueOf(d.type),
                d.title,
                d.body,
                d.data == null ? java.util.Map.of() : d.data,
                d.dedupeKey,
                d.readAt,
                PushStatus.valueOf(d.pushStatus),
                d.pushError,
                d.createdAt);
    }

    @Override
    public void deleteAllForUser(ObjectId userId) {
        MongoTx.deleteMany(notifications, Filters.eq("userId", userId));
    }
}
