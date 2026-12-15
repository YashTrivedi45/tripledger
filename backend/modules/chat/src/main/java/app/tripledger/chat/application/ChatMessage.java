package app.tripledger.chat.application;

import app.tripledger.chat.domain.MessageKind;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * A chat message. {@code seq} orders messages within a group (assigned once). {@code rev} is the group's change
 * counter at this message's latest change (create, edit or delete), so a client that remembers the highest rev it
 * has seen can fetch exactly what changed while it was offline.
 */
public record ChatMessage(
        ObjectId id,
        ObjectId groupId,
        long seq,
        long rev,
        String clientMessageId,
        ObjectId senderMemberId,
        ObjectId senderUserId,
        MessageKind kind,
        String text,
        ObjectId replyToMessageId,
        List<Edit> editHistory,
        Instant editedAt,
        boolean deleted,
        Instant deletedAt,
        ObjectId deletedByMemberId,
        Instant createdAt,
        Instant updatedAt) {

    public record Edit(String text, Instant editedAt) {}

    /** Plain text a person typed (not an attachment, a system notice or an assistant card). */
    public boolean isUserText() {
        return kind == MessageKind.USER_TEXT && !deleted;
    }
}
