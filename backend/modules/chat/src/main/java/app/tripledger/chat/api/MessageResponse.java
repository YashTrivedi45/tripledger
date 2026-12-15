package app.tripledger.chat.api;

import app.tripledger.chat.application.ChatMessage;
import java.time.Instant;
import java.util.List;

/** A message as clients see it (REST and WebSocket). Deleted messages carry no text. */
public record MessageResponse(
        String id,
        String groupId,
        long seq,
        long rev,
        String clientMessageId,
        String senderMemberId,
        String kind,
        String text,
        String replyToMessageId,
        List<Object> attachments,
        boolean edited,
        Instant editedAt,
        boolean deleted,
        Instant createdAt,
        Instant updatedAt) {

    public static MessageResponse from(ChatMessage m) {
        return new MessageResponse(
                m.id().toHexString(),
                m.groupId().toHexString(),
                m.seq(),
                m.rev(),
                m.senderMemberId() == null ? null : m.clientMessageId(),
                m.senderMemberId() == null ? null : m.senderMemberId().toHexString(),
                m.kind().name(),
                m.deleted() ? null : m.text(),
                m.replyToMessageId() == null ? null : m.replyToMessageId().toHexString(),
                List.of(),
                m.editedAt() != null && !m.deleted(),
                m.deleted() ? null : m.editedAt(),
                m.deleted(),
                m.createdAt(),
                m.updatedAt());
    }
}
