package app.tripledger.platform.outbox;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bson.types.ObjectId;

/**
 * Who should be told about an outbox event (read by the notification module). Members are group member ids; the
 * person who acted is never notified about their own action.
 */
public final class Recipients {

    public static final String ACTOR = "actorMemberId";
    public static final String MEMBERS = "notifyMemberIds";
    public static final String ADMINS = "notifyAdmins";
    public static final String EVERYONE = "notifyAll";

    private Recipients() {}

    /** Adds the recipient keys to {@code payload}. */
    public static void add(
            Map<String, Object> payload, ObjectId actor, Collection<ObjectId> members, boolean admins, boolean all) {
        if (actor != null) {
            payload.put(ACTOR, actor.toHexString());
        }
        payload.put(
                MEMBERS,
                members.stream()
                        .filter(Objects::nonNull)
                        .filter(m -> !m.equals(actor))
                        .map(ObjectId::toHexString)
                        .distinct()
                        .toList());
        payload.put(ADMINS, admins);
        payload.put(EVERYONE, all);
    }

    public static void add(Map<String, Object> payload, ObjectId actor, Collection<ObjectId> members) {
        add(payload, actor, members, false, false);
    }

    public static List<ObjectId> members(OutboxEvent e) {
        Object v = e.payload().get(MEMBERS);
        if (!(v instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(o -> o instanceof String s && ObjectId.isValid(s))
                .map(o -> new ObjectId((String) o))
                .toList();
    }

    public static ObjectId actor(OutboxEvent e) {
        Object v = e.payload().get(ACTOR);
        return v instanceof String s && ObjectId.isValid(s) ? new ObjectId(s) : null;
    }

    public static boolean admins(OutboxEvent e) {
        return Boolean.TRUE.equals(e.payload().get(ADMINS));
    }

    public static boolean everyone(OutboxEvent e) {
        return Boolean.TRUE.equals(e.payload().get(EVERYONE));
    }
}
