package app.tripledger.chat.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for messages, per-group counters and read positions. */
public interface ChatRepository {

    /** Counters after an increment: the new change {@code rev} and, if a message was created, its {@code seq}. */
    record Counters(long seq, long rev) {}

    /** Atomically advances the group's counters (seq only when {@code newMessage}). */
    Counters advance(ObjectId groupId, boolean newMessage, ObjectId lastMessageId, Instant at);

    /** @throws DuplicateClientMessageException if this client message id was already used in the group */
    void insert(ChatMessage message);

    void replace(ChatMessage message);

    Optional<ChatMessage> findById(ObjectId groupId, ObjectId messageId);

    Optional<ChatMessage> findByClientMessageId(ObjectId groupId, String clientMessageId);

    /** Newest first, seq below {@code beforeSeq} (or from the newest when null). */
    List<ChatMessage> before(ObjectId groupId, Long beforeSeq, int limit);

    /** Ordered by rev, rev above {@code afterRev}. */
    List<ChatMessage> changedAfter(ObjectId groupId, long afterRev, int limit);

    /** The group's latest message (any kind), if any. */
    Optional<ChatMessage> latest(ObjectId groupId);

    long currentRev(ObjectId groupId);

    long readSeq(ObjectId groupId, ObjectId memberId);

    /** Raises the member's read position to {@code seq} (never lowers it); returns the stored position. */
    long markRead(ObjectId groupId, ObjectId memberId, long seq, Instant at);

    /** Messages after {@code afterSeq} that someone else sent (or the system), not deleted. */
    long countUnread(ObjectId groupId, ObjectId memberId, long afterSeq);

    class DuplicateClientMessageException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public DuplicateClientMessageException() {
            super("Duplicate client message id");
        }
    }
}
