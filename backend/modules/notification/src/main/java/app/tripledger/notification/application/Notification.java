package app.tripledger.notification.application;

import app.tripledger.notification.domain.NotificationType;
import app.tripledger.notification.domain.PushStatus;
import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * One notification for one user: shown in the in-app feed and, if they have a phone registered, pushed.
 *
 * @param data where tapping it leads: {@code groupId}, {@code screen} (expense, fund, settle, chat), {@code id}
 * @param dedupeKey the same key is never notified twice to the same user
 */
public record Notification(
        ObjectId id,
        ObjectId userId,
        ObjectId groupId,
        NotificationType type,
        String title,
        String body,
        Map<String, String> data,
        String dedupeKey,
        Instant readAt,
        PushStatus pushStatus,
        String pushError,
        Instant createdAt) {}
