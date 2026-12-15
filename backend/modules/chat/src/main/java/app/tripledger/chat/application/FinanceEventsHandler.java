package app.tripledger.chat.application;

import app.tripledger.chat.domain.MessageKind;
import app.tripledger.chat.domain.MessageRules;
import app.tripledger.finance.application.FinanceEvents;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Set;

/** Posts confirmed (and proposed, rejected, corrected, cancelled) money events into the group chat. */
@ApplicationScoped
class FinanceEventsHandler implements OutboxHandler {

    private final MessageWriter writer;

    FinanceEventsHandler(MessageWriter writer) {
        this.writer = writer;
    }

    @Override
    public Set<String> types() {
        return FinanceEvents.ALL;
    }

    @Override
    public void handle(OutboxEvent event) {
        String text = event.string("text");
        if (event.groupId() == null || text == null || text.isBlank()) {
            return;
        }
        String clean = MessageRules.cleanText(
                text.length() > MessageRules.MAX_TEXT ? text.substring(0, MessageRules.MAX_TEXT) : text);
        if (clean != null) {
            writer.postSystem(
                    event.groupId(), "fin-" + event.id().toHexString(), MessageKind.SYSTEM_TRANSACTION, clean);
        }
    }
}
