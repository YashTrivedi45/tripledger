package app.tripledger.group.application;

import java.time.Instant;
import org.bson.types.ObjectId;

/** An invite code for joining a group, optionally reserved for claiming a specific placeholder member. */
public record Invitation(
        ObjectId id,
        ObjectId groupId,
        String code,
        ObjectId createdByMemberId,
        ObjectId placeholderMemberId,
        int maxUses,
        int uses,
        Instant expiresAt,
        Status status,
        Instant createdAt) {

    public enum Status {
        ACTIVE,
        REVOKED
    }

    public boolean isUsable(Instant now) {
        return status == Status.ACTIVE && uses < maxUses && now.isBefore(expiresAt);
    }
}
