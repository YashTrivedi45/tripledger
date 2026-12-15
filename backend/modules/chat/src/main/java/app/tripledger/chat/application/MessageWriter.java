package app.tripledger.chat.application;

import app.tripledger.chat.domain.MessageKind;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * The transactional writes behind {@link ChatService}. Each method allocates the group's next counters, writes the
 * message and records an outbox event in one transaction, so a message and its real-time delivery event exist
 * together or not at all, and seq/rev have no gaps.
 */
@ApplicationScoped
class MessageWriter {

    private final ChatRepository repo;
    private final OutboxPublisher outbox;
    private final AuditWriter audit;
    private final Clock clock;

    MessageWriter(ChatRepository repo, OutboxPublisher outbox, AuditWriter audit, Clock clock) {
        this.repo = repo;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /** Result of a send: {@code replayed} when the client already sent this message (retry after a timeout). */
    record Sent(ChatMessage message, boolean replayed) {}

    @MongoTransactional
    Sent send(MemberContext ctx, String clientMessageId, String text, ObjectId replyTo) {
        var existing = repo.findByClientMessageId(ctx.groupId(), clientMessageId);
        if (existing.isPresent()) {
            return new Sent(existing.get(), true);
        }
        if (replyTo != null && repo.findById(ctx.groupId(), replyTo).isEmpty()) {
            throw ApiException.invalid("replyToMessageId", "The message you replied to was not found");
        }
        ChatMessage m = create(
                ctx.groupId(),
                clientMessageId,
                ctx.memberId(),
                ctx.member().userId(),
                MessageKind.USER_TEXT,
                text,
                replyTo);
        return new Sent(m, false);
    }

    /** Posts a system message once per {@code dedupeKey} (safe to call again for the same event). */
    @MongoTransactional
    ChatMessage postSystem(ObjectId groupId, String dedupeKey, String text) {
        return postSystem(groupId, dedupeKey, MessageKind.SYSTEM_EVENT, text);
    }

    @MongoTransactional
    ChatMessage postSystem(ObjectId groupId, String dedupeKey, MessageKind kind, String text) {
        return postSystem(groupId, dedupeKey, kind, text, null);
    }

    @MongoTransactional
    ChatMessage postSystem(ObjectId groupId, String dedupeKey, MessageKind kind, String text, ObjectId replyTo) {
        return repo.findByClientMessageId(groupId, dedupeKey)
                .orElseGet(() -> create(groupId, dedupeKey, null, null, kind, text, replyTo));
    }

    @MongoTransactional
    ChatMessage edit(MemberContext ctx, ObjectId messageId, String newText) {
        ChatMessage m = repo.findById(ctx.groupId(), messageId).orElseThrow(() -> ApiException.notFound("Message"));
        if (!ctx.memberId().equals(m.senderMemberId())) {
            throw ApiException.forbidden("You can only edit your own messages");
        }
        if (m.deleted() || m.kind() != MessageKind.USER_TEXT) {
            throw ApiException.conflict("This message can no longer be edited");
        }
        if (newText.equals(m.text())) {
            return m;
        }
        Instant now = Instant.now(clock);
        var counters = repo.advance(ctx.groupId(), false, null, now);
        List<ChatMessage.Edit> history = new ArrayList<>(m.editHistory());
        history.add(new ChatMessage.Edit(m.text(), now));
        ChatMessage edited = new ChatMessage(
                m.id(),
                m.groupId(),
                m.seq(),
                counters.rev(),
                m.clientMessageId(),
                m.senderMemberId(),
                m.senderUserId(),
                m.kind(),
                newText,
                m.replyToMessageId(),
                List.copyOf(history),
                now,
                false,
                null,
                null,
                m.createdAt(),
                now);
        repo.replace(edited);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "MESSAGE_EDITED",
                "chat_message",
                m.id(),
                Map.of("rev", counters.rev())));
        outbox.publish(ctx.groupId(), ChatEvents.MESSAGE_UPDATED, Map.of("messageId", m.id().toHexString()));
        return edited;
    }

    /**
     * Replaces the message with a tombstone. The text and edit history leave the message (nobody can read them in
     * the app any more) but are kept in the audit log, so a deleted message can still be produced in a dispute.
     */
    @MongoTransactional
    ChatMessage delete(MemberContext ctx, ObjectId messageId) {
        ChatMessage m = repo.findById(ctx.groupId(), messageId).orElseThrow(() -> ApiException.notFound("Message"));
        boolean own = ctx.memberId().equals(m.senderMemberId());
        if (!own && !ctx.isAdmin()) {
            throw ApiException.forbidden("You can only delete your own messages");
        }
        if (!m.kind().isUserAuthored()) {
            throw ApiException.conflict("Messages from TripLedger itself cannot be deleted");
        }
        if (m.deleted()) {
            return m;
        }
        Instant now = Instant.now(clock);
        var counters = repo.advance(ctx.groupId(), false, null, now);
        ChatMessage tombstone = new ChatMessage(
                m.id(),
                m.groupId(),
                m.seq(),
                counters.rev(),
                m.clientMessageId(),
                m.senderMemberId(),
                m.senderUserId(),
                m.kind(),
                null,
                m.replyToMessageId(),
                List.of(),
                m.editedAt(),
                true,
                now,
                ctx.memberId(),
                m.createdAt(),
                now);
        repo.replace(tombstone);
        Map<String, Object> details = new HashMap<>();
        details.put("text", m.text());
        details.put(
                "editHistory",
                m.editHistory().stream().map(ChatMessage.Edit::text).toList());
        details.put("byAuthor", own);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "MESSAGE_DELETED",
                "chat_message",
                m.id(),
                details));
        outbox.publish(ctx.groupId(), ChatEvents.MESSAGE_DELETED, Map.of("messageId", m.id().toHexString()));
        return tombstone;
    }

    private ChatMessage create(
            ObjectId groupId,
            String clientMessageId,
            ObjectId senderMemberId,
            ObjectId senderUserId,
            MessageKind kind,
            String text,
            ObjectId replyTo) {
        Instant now = Instant.now(clock);
        ObjectId id = new ObjectId();
        var counters = repo.advance(groupId, true, id, now);
        ChatMessage m = new ChatMessage(
                id,
                groupId,
                counters.seq(),
                counters.rev(),
                clientMessageId,
                senderMemberId,
                senderUserId,
                kind,
                text,
                replyTo,
                List.of(),
                null,
                false,
                null,
                null,
                now,
                now);
        repo.insert(m);
        outbox.publish(groupId, ChatEvents.MESSAGE_CREATED, Map.of("messageId", id.toHexString()));
        return m;
    }
}
