package app.tripledger.ai.application;

import app.tripledger.chat.application.ChatMessage;
import app.tripledger.chat.application.ChatService;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.mongo.MongoTransactional;
import jakarta.enterprise.context.ApplicationScoped;

/** Saves an extraction's next version and posts its card in the same transaction. */
@ApplicationScoped
class ExtractionWriter {

    private final ExtractionRepository repo;
    private final ChatService chat;

    ExtractionWriter(ExtractionRepository repo, ChatService chat) {
        this.repo = repo;
        this.chat = chat;
    }

    /** A card posted with the saved version: a question (with buttons) or a proposal or notice. */
    record Card(String text, boolean question) {}

    /**
     * @throws ApiException 409 when someone else changed the extraction first (a double tap on two phones)
     */
    @MongoTransactional
    Extraction save(Extraction.Builder next, Card card) {
        Extraction base = next.base();
        if (card != null) {
            next.step = base.step() + 1;
            ChatMessage posted = chat.postAssistant(
                    base.groupId(),
                    "ai-" + base.id().toHexString() + "-" + next.step,
                    card.question(),
                    card.text(),
                    base.messageId());
            next.cardMessageId = posted.id();
        }
        return repo.updateIfVersion(next.build())
                .orElseThrow(() -> ApiException.conflict("This was just changed by someone else; refresh and retry"));
    }
}
