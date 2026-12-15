package app.tripledger.chat.application;

/** Outbox event types published by the chat module. Payload: {@code messageId}. */
public final class ChatEvents {

    public static final String MESSAGE_CREATED = "chat.message-created";
    public static final String MESSAGE_UPDATED = "chat.message-updated";
    public static final String MESSAGE_DELETED = "chat.message-deleted";

    private ChatEvents() {}
}
