package app.tripledger.notification.application;

import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.notification.domain.NotificationType;
import app.tripledger.notification.domain.PushStatus;
import app.tripledger.notification.domain.PushToken;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.types.ObjectId;

/**
 * The in-app notification feed (the source of truth) and phone registration for push. Notifications go to users
 * through their group membership; placeholder members (not on the app) cannot be notified.
 */
@ApplicationScoped
public class NotificationService {

    private final NotificationRepository notifications;
    private final DeviceRepository devices;
    private final MemberService members;
    private final PushSender push;
    private final Clock clock;

    NotificationService(
            NotificationRepository notifications,
            DeviceRepository devices,
            MemberService members,
            PushSender push,
            Clock clock) {
        this.notifications = notifications;
        this.devices = devices;
        this.members = members;
        this.push = push;
        this.clock = clock;
    }

    /**
     * Notifies group members (by member id), or everyone / the admins. The member {@code except} (who acted) is
     * never included. Returns how many users were newly notified.
     */
    public int notifyMembers(
            MemberContext ctx,
            Collection<ObjectId> memberIds,
            boolean admins,
            boolean everyone,
            ObjectId except,
            NotificationType type,
            String title,
            String body,
            Map<String, String> data,
            String dedupeKey) {
        Set<ObjectId> users = new LinkedHashSet<>();
        for (Member m : members.roster(ctx)) {
            if (!m.isActive() || m.userId() == null || m.id().equals(except)) {
                continue;
            }
            if (everyone || memberIds.contains(m.id()) || (admins && m.isAdmin())) {
                users.add(m.userId());
            }
        }
        Instant now = Instant.now(clock);
        PushStatus initial = push.enabled() ? PushStatus.PENDING : PushStatus.SKIPPED;
        int n = 0;
        for (ObjectId user : users) {
            boolean added = notifications.insertIfNew(new Notification(
                    new ObjectId(), user, ctx.groupId(), type, title, body, data, dedupeKey, null, initial, null, now));
            if (added) {
                n++;
            }
        }
        return n;
    }

    /** For other modules, which name the type (a {@code NotificationType} constant) instead of using the enum. */
    public int notifyMembers(
            MemberContext ctx,
            Collection<ObjectId> memberIds,
            String typeName,
            String title,
            String body,
            Map<String, String> data,
            String dedupeKey) {
        return notifyMembers(
                ctx, memberIds, false, false, null, NotificationType.valueOf(typeName), title, body, data, dedupeKey);
    }

    public List<Notification> feed(ObjectId userId, String before, int limit) {
        ObjectId cursor = before == null || before.isBlank() ? null : Ids.parse(before, "Notification");
        return notifications.forUser(userId, cursor, Math.max(1, Math.min(limit, 100)));
    }

    public long unread(ObjectId userId) {
        return notifications.unreadCount(userId);
    }

    /** {@code rawIds} null or empty: mark everything read. */
    public long markRead(ObjectId userId, List<String> rawIds) {
        List<ObjectId> ids = rawIds == null || rawIds.isEmpty()
                ? null
                : rawIds.stream().map(r -> Ids.parse(r, "Notification")).toList();
        return notifications.markRead(userId, ids, Instant.now(clock));
    }

    public void registerDevice(ObjectId userId, String deviceId, String rawToken, String platform) {
        if (deviceId == null || !deviceId.matches("[A-Za-z0-9_\\-]{8,100}")) {
            throw ApiException.invalid("deviceId", "Use a random id of 8-100 letters, digits, - or _");
        }
        String token = PushToken.normalize(rawToken);
        if (token == null) {
            throw ApiException.invalid("expoPushToken", "Expected an Expo push token");
        }
        String p = platform == null ? "unknown" : platform.trim().toLowerCase(java.util.Locale.ROOT);
        if (!Set.of("ios", "android", "web", "unknown").contains(p)) {
            throw ApiException.invalid("platform", "ios, android or web");
        }
        devices.upsert(userId, deviceId, token, p);
    }

    public void unregisterDevice(ObjectId userId, String deviceId) {
        devices.delete(userId, deviceId);
    }
}
