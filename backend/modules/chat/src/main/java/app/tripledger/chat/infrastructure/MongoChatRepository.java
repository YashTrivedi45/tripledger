package app.tripledger.chat.infrastructure;

import app.tripledger.chat.application.ChatMessage;
import app.tripledger.chat.application.ChatRepository;
import app.tripledger.chat.domain.MessageKind;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoChatRepository implements ChatRepository {

    private final MongoCollection<MessageDocument> messages;
    private final MongoCollection<StreamDocument> streams;
    private final MongoCollection<ReadStateDocument> reads;

    MongoChatRepository(Collections collections) {
        this.messages = collections.of(MessageDocument.class);
        this.streams = collections.of(StreamDocument.class);
        this.reads = collections.of(ReadStateDocument.class);
    }

    @Override
    public Counters advance(ObjectId groupId, boolean newMessage, ObjectId lastMessageId, Instant at) {
        var update = new ArrayList<org.bson.conversions.Bson>();
        update.add(Updates.inc("rev", 1L));
        update.add(newMessage ? Updates.inc("seq", 1L) : Updates.setOnInsert("seq", 0L));
        update.add(Updates.set("updatedAt", at));
        if (lastMessageId != null) {
            update.add(Updates.set("lastMessageId", lastMessageId));
        }
        StreamDocument s = MongoTx.findOneAndUpdate(streams, Filters.eq("_id", groupId), Updates.combine(update), true);
        return new Counters(s.seq, s.rev);
    }

    @Override
    public void insert(ChatMessage message) {
        try {
            MongoTx.insert(messages, toDocument(message));
        } catch (RuntimeException e) {
            if (MongoErrors.duplicateKey(e)
                    .filter(m -> m.contains("ux_group_client"))
                    .isPresent()) {
                throw new DuplicateClientMessageException();
            }
            throw e;
        }
    }

    @Override
    public void replace(ChatMessage message) {
        MongoTx.findOneAndReplace(
                messages,
                Filters.and(Filters.eq("_id", message.id()), Filters.eq("groupId", message.groupId())),
                toDocument(message));
    }

    @Override
    public Optional<ChatMessage> findById(ObjectId groupId, ObjectId messageId) {
        return one(Filters.and(Filters.eq("_id", messageId), Filters.eq("groupId", groupId)));
    }

    @Override
    public Optional<ChatMessage> findByClientMessageId(ObjectId groupId, String clientMessageId) {
        return one(Filters.and(Filters.eq("groupId", groupId), Filters.eq("clientMessageId", clientMessageId)));
    }

    @Override
    public List<ChatMessage> before(ObjectId groupId, Long beforeSeq, int limit) {
        var filter = beforeSeq == null
                ? Filters.eq("groupId", groupId)
                : Filters.and(Filters.eq("groupId", groupId), Filters.lt("seq", beforeSeq));
        return map(MongoTx.find(messages, filter).sort(Sorts.descending("seq")).limit(limit));
    }

    @Override
    public List<ChatMessage> changedAfter(ObjectId groupId, long afterRev, int limit) {
        return map(MongoTx.find(messages, Filters.and(Filters.eq("groupId", groupId), Filters.gt("rev", afterRev)))
                .sort(Sorts.ascending("rev"))
                .limit(limit));
    }

    @Override
    public Optional<ChatMessage> latest(ObjectId groupId) {
        return Optional.ofNullable(MongoTx.find(messages, Filters.eq("groupId", groupId))
                        .sort(Sorts.descending("seq"))
                        .limit(1)
                        .first())
                .map(MongoChatRepository::toMessage);
    }

    @Override
    public long currentRev(ObjectId groupId) {
        StreamDocument s = MongoTx.findOne(streams, Filters.eq("_id", groupId));
        return s == null ? 0 : s.rev;
    }

    @Override
    public long readSeq(ObjectId groupId, ObjectId memberId) {
        ReadStateDocument r =
                MongoTx.findOne(reads, Filters.and(Filters.eq("groupId", groupId), Filters.eq("memberId", memberId)));
        return r == null ? 0 : r.lastReadSeq;
    }

    @Override
    public long markRead(ObjectId groupId, ObjectId memberId, long seq, Instant at) {
        var filter = Filters.and(Filters.eq("groupId", groupId), Filters.eq("memberId", memberId));
        var update = Updates.combine(Updates.max("lastReadSeq", seq), Updates.set("updatedAt", at));
        for (int attempt = 0; ; attempt++) {
            try {
                return MongoTx.findOneAndUpdate(reads, filter, update, true).lastReadSeq;
            } catch (RuntimeException e) {
                // Two first-time upserts racing: the loser retries and updates the winner's document.
                if (attempt > 0 || MongoErrors.duplicateKey(e).isEmpty()) {
                    throw e;
                }
            }
        }
    }

    @Override
    public long countUnread(ObjectId groupId, ObjectId memberId, long afterSeq) {
        return MongoTx.count(
                messages,
                Filters.and(
                        Filters.eq("groupId", groupId),
                        Filters.gt("seq", afterSeq),
                        Filters.ne("senderMemberId", memberId),
                        Filters.eq("deleted", false)));
    }

    private Optional<ChatMessage> one(org.bson.conversions.Bson filter) {
        return Optional.ofNullable(MongoTx.findOne(messages, filter)).map(MongoChatRepository::toMessage);
    }

    private static List<ChatMessage> map(Iterable<MessageDocument> docs) {
        List<ChatMessage> out = new ArrayList<>();
        docs.forEach(d -> out.add(toMessage(d)));
        return out;
    }

    static ChatMessage toMessage(MessageDocument d) {
        List<ChatMessage.Edit> history = d.editHistory == null
                ? List.of()
                : d.editHistory.stream()
                        .map(e -> new ChatMessage.Edit(e.text, e.editedAt))
                        .toList();
        return new ChatMessage(
                d.id,
                d.groupId,
                d.seq,
                d.rev,
                d.clientMessageId,
                d.senderMemberId,
                d.senderUserId,
                MessageKind.valueOf(d.kind),
                d.text,
                d.replyToMessageId,
                history,
                d.editedAt,
                d.deleted,
                d.deletedAt,
                d.deletedByMemberId,
                d.createdAt,
                d.updatedAt);
    }

    static MessageDocument toDocument(ChatMessage m) {
        MessageDocument d = new MessageDocument();
        d.id = m.id();
        d.groupId = m.groupId();
        d.seq = m.seq();
        d.rev = m.rev();
        d.clientMessageId = m.clientMessageId();
        d.senderMemberId = m.senderMemberId();
        d.senderUserId = m.senderUserId();
        d.kind = m.kind().name();
        d.text = m.text();
        d.replyToMessageId = m.replyToMessageId();
        d.editHistory = m.editHistory().stream()
                .map(e -> {
                    var ed = new MessageDocument.EditDocument();
                    ed.text = e.text();
                    ed.editedAt = e.editedAt();
                    return ed;
                })
                .toList();
        d.editedAt = m.editedAt();
        d.deleted = m.deleted();
        d.deletedAt = m.deletedAt();
        d.deletedByMemberId = m.deletedByMemberId();
        d.createdAt = m.createdAt();
        d.updatedAt = m.updatedAt();
        return d;
    }
}
