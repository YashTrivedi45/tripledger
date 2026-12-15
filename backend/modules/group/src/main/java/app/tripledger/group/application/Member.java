package app.tripledger.group.application;

import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.MemberStatus;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * A person's membership of a group; {@code id} is the memberId used by all financial records. {@code userId} is
 * {@code null} for a placeholder member who has not joined with the app yet.
 */
public record Member(
        ObjectId id,
        ObjectId groupId,
        ObjectId userId,
        String displayName,
        List<String> aliases,
        GroupRole role,
        MemberStatus status,
        int joinOrder,
        Instant joinedAt,
        Instant leftAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public boolean isPlaceholder() {
        return userId == null;
    }

    public boolean isActive() {
        return status == MemberStatus.ACTIVE;
    }

    /** No longer in the group (records stay; the name is shown on old expenses). */
    public boolean isRemoved() {
        return status == MemberStatus.REMOVED;
    }

    public boolean isAdmin() {
        return role == GroupRole.ADMIN && isActive();
    }
}
