package app.tripledger.chat.application;

import app.tripledger.chat.domain.MessageKind;
import app.tripledger.chat.domain.MessageRules;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.ratelimit.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** Group chat use cases. Callers pass a {@link MemberContext}, so only active members get here. */
@ApplicationScoped
public class ChatService {

    public static final int MAX_PAGE = 100;
    public static final int MAX_SYNC = 200;
    static final int SENDS_PER_WINDOW = 30;
    static final Duration SEND_WINDOW = Duration.ofSeconds(10);

    private final ChatRepository repo;
    private final MessageWriter writer;
    private final RateLimiter rateLimiter;
    private final Clock clock;

    ChatService(ChatRepository repo, MessageWriter writer, RateLimiter rateLimiter, Clock clock) {
        this.repo = repo;
        this.writer = writer;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    public record SendCommand(String clientMessageId, String text, String replyToMessageId) {}

    public record SendResult(ChatMessage message, boolean replayed) {}

    public record Page(List<ChatMessage> messages, boolean hasMore, long rev) {}

    public SendResult send(MemberContext ctx, SendCommand cmd) {
        if (!MessageRules.isValidClientMessageId(cmd.clientMessageId())) {
            throw ApiException.invalid("clientMessageId", "Must be 8-64 letters, digits, '-' or '_'");
        }
        String text = MessageRules.cleanText(cmd.text());
        if (text == null) {
            throw ApiException.invalid("text", "Write 1-" + MessageRules.MAX_TEXT + " characters");
        }
        ObjectId replyTo = cmd.replyToMessageId() == null ? null : Ids.parse(cmd.replyToMessageId(), "Message");
        requireWritable(ctx);
        rateLimiter.check("chat-send:" + ctx.member().userId(), SENDS_PER_WINDOW, SEND_WINDOW);

        MessageWriter.Sent sent;
        try {
            sent = writer.send(ctx, cmd.clientMessageId(), text, replyTo);
        } catch (ChatRepository.DuplicateClientMessageException e) {
            // The same message arrived twice at once (client retry racing the original); return the stored one.
            sent = new MessageWriter.Sent(
                    repo.findByClientMessageId(ctx.groupId(), cmd.clientMessageId())
                            .orElseThrow(),
                    true);
        }
        if (sent.replayed() && !ctx.memberId().equals(sent.message().senderMemberId())) {
            throw new ApiException(
                    ErrorCode.CONFLICT, "This clientMessageId was already used", Map.of("field", "clientMessageId"));
        }
        return new SendResult(sent.message(), sent.replayed());
    }

    public ChatMessage edit(MemberContext ctx, String rawMessageId, String newText) {
        String text = MessageRules.cleanText(newText);
        if (text == null) {
            throw ApiException.invalid("text", "Write 1-" + MessageRules.MAX_TEXT + " characters");
        }
        requireWritable(ctx);
        return writer.edit(ctx, Ids.parse(rawMessageId, "Message"), text);
    }

    public ChatMessage delete(MemberContext ctx, String rawMessageId) {
        return writer.delete(ctx, Ids.parse(rawMessageId, "Message"));
    }

    public ChatMessage get(MemberContext ctx, String rawMessageId) {
        return repo.findById(ctx.groupId(), Ids.parse(rawMessageId, "Message"))
                .orElseThrow(() -> ApiException.notFound("Message"));
    }

    /** Internal lookup for event handlers (no access check: callers act on committed events). */
    public java.util.Optional<ChatMessage> find(ObjectId groupId, ObjectId messageId) {
        return repo.findById(groupId, messageId);
    }

    /** Older history: messages before {@code beforeSeq} (newest page when null), returned oldest first. */
    public Page history(MemberContext ctx, Long beforeSeq, Integer limit) {
        int n = pageSize(limit, MAX_PAGE);
        List<ChatMessage> newestFirst = repo.before(ctx.groupId(), beforeSeq, n + 1);
        boolean hasMore = newestFirst.size() > n;
        List<ChatMessage> page =
                newestFirst.subList(0, Math.min(n, newestFirst.size())).reversed();
        return new Page(page, hasMore, repo.currentRev(ctx.groupId()));
    }

    /** Everything created, edited or deleted after {@code afterRev}, in change order (offline catch-up). */
    public Page changes(MemberContext ctx, long afterRev, Integer limit) {
        int n = pageSize(limit, MAX_SYNC);
        List<ChatMessage> changed = repo.changedAfter(ctx.groupId(), afterRev, n + 1);
        boolean hasMore = changed.size() > n;
        List<ChatMessage> page = changed.subList(0, Math.min(n, changed.size()));
        long rev = page.isEmpty() ? Math.max(afterRev, 0) : page.getLast().rev();
        return new Page(page, hasMore, rev);
    }

    /** Marks messages up to {@code seq} as read for the caller; returns the stored read position. */
    public long markRead(MemberContext ctx, long seq) {
        if (seq < 0) {
            throw ApiException.invalid("seq", "Must not be negative");
        }
        return repo.markRead(ctx.groupId(), ctx.memberId(), seq, Instant.now(clock));
    }

    private static void requireWritable(MemberContext ctx) {
        if (ctx.group().isReadOnly()) {
            throw ApiException.conflict("This group is archived. Unarchive it to send messages.");
        }
    }

    private static int pageSize(Integer requested, int max) {
        if (requested == null) {
            return Math.min(50, max);
        }
        if (requested < 1 || requested > max) {
            throw ApiException.invalid("limit", "Between 1 and " + max);
        }
        return requested;
    }

    /**
     * Posts a message from the TripLedger assistant (a proposal card or a question), once per {@code dedupeKey},
     * as a reply to the message it is about.
     */
    public ChatMessage postAssistant(
            ObjectId groupId, String dedupeKey, boolean question, String text, ObjectId replyTo) {
        String clean = MessageRules.cleanText(
                text.length() > MessageRules.MAX_TEXT ? text.substring(0, MessageRules.MAX_TEXT) : text);
        return writer.postSystem(
                groupId,
                dedupeKey,
                question ? MessageKind.AI_CLARIFICATION : MessageKind.AI_PROPOSAL,
                clean == null ? "…" : clean,
                replyTo);
    }
}
