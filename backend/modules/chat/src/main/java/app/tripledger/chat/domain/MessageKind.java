package app.tripledger.chat.domain;

/** What a chat message is. Only USER_TEXT messages can be edited by their author. */
public enum MessageKind {
    USER_TEXT,
    USER_ATTACHMENT,
    AI_PROPOSAL,
    AI_CLARIFICATION,
    SYSTEM_TRANSACTION,
    SYSTEM_PAYMENT,
    SYSTEM_EVENT;

    public boolean isUserAuthored() {
        return this == USER_TEXT || this == USER_ATTACHMENT;
    }
}
