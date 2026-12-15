package app.tripledger.ai.application;

import app.tripledger.ai.domain.Prefilter;
import app.tripledger.chat.application.ChatEvents;
import app.tripledger.chat.application.ChatMessage;
import app.tripledger.chat.application.ChatService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Queues new chat messages that may mention money. Only a cheap local check runs here, on the outbox thread; the
 * model call happens later on the assistant's own threads ({@link ExtractionWorker}).
 */
@ApplicationScoped
class MessageCreatedHandler implements OutboxHandler {

    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(MessageCreatedHandler.class);

    private final ChatService chat;
    private final GroupAccessService access;
    private final ExtractionRepository repo;
    private final ExtractionEngine engine;
    private final ExtractionWorker worker;
    private final Clock clock;
    private final boolean enabled;

    MessageCreatedHandler(
            ChatService chat,
            GroupAccessService access,
            ExtractionRepository repo,
            ExtractionEngine engine,
            ExtractionWorker worker,
            Clock clock,
            @ConfigProperty(name = "tripledger.ai.enabled", defaultValue = "true") boolean enabled) {
        this.chat = chat;
        this.access = access;
        this.repo = repo;
        this.engine = engine;
        this.worker = worker;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Override
    public Set<String> types() {
        return Set.of(ChatEvents.MESSAGE_CREATED);
    }

    @Override
    public void handle(OutboxEvent event) {
        ObjectId messageId = event.objectId("messageId");
        if (!enabled || event.groupId() == null || messageId == null) {
            return;
        }
        ChatMessage m = chat.find(event.groupId(), messageId).orElse(null);
        if (m == null || !m.isUserText() || m.senderMemberId() == null || !Prefilter.isCandidate(m.text())) {
            return;
        }
        boolean allowed = access.memberContext(m.groupId(), m.senderMemberId())
                .map(ctx -> engine.skipReason(ctx) == null)
                .orElse(false);
        if (!allowed) {
            LOG.debugf("Message %s not read: assistant off for this group or sender", m.id());
            return;
        }
        Extraction x;
        try {
            x = repo.insert(
                    Extraction.pending(m.groupId(), m.id(), 0, m.senderMemberId(), m.text(), Instant.now(clock)));
        } catch (ExtractionRepository.DuplicateException e) {
            return; // the event was delivered again
        }
        LOG.debugf("Message %s queued for the assistant as %s", m.id(), x.id());
        worker.submit(x.id());
    }
}
