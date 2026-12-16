package app.tripledger.finance.infrastructure;

import app.tripledger.finance.application.FundTransaction;
import app.tripledger.finance.application.LedgerRepository;
import app.tripledger.finance.application.PostedJournal;
import app.tripledger.finance.domain.Account;
import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.Journal;
import app.tripledger.finance.domain.JournalLine;
import app.tripledger.finance.domain.JournalType;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoLedgerRepository implements LedgerRepository {

    private final MongoCollection<JournalDocument> journals;
    private final MongoCollection<BalanceProjectionDocument> balances;
    private final MongoCollection<FundTransactionDocument> fund;
    private final Clock clock;

    MongoLedgerRepository(Collections collections, Clock clock) {
        this.journals = collections.of(JournalDocument.class);
        this.balances = collections.of(BalanceProjectionDocument.class);
        this.fund = collections.of(FundTransactionDocument.class);
        this.clock = clock;
    }

    @Override
    public PostedJournal insert(PostedJournal j) {
        JournalDocument d = new JournalDocument();
        d.id = j.id();
        d.groupId = j.groupId();
        d.seq = j.seq();
        d.type = j.journal().type().name();
        d.reversedType = j.journal().reversedType() == null
                ? null
                : j.journal().reversedType().name();
        d.lines = j.journal().lines().stream()
                .map(l -> {
                    JournalDocument.Line x = new JournalDocument.Line();
                    x.account = l.account().type().name();
                    x.memberId = l.account().isFund()
                            ? null
                            : new ObjectId(l.account().memberId());
                    x.debit = l.debit();
                    x.credit = l.credit();
                    return x;
                })
                .toList();
        d.sourceType = j.source().type();
        d.sourceId = j.source().id();
        d.postingKey = j.reversesJournalId() != null
                ? "REVERSAL:" + j.reversesJournalId().toHexString()
                : j.journal().type().name() + ":" + j.source().id().toHexString();
        d.reversesJournalId = j.reversesJournalId();
        d.effectiveDate = j.effectiveDate();
        d.postedByMemberId = j.postedByMemberId();
        d.createdAt = j.createdAt();
        try {
            MongoTx.insert(journals, d);
        } catch (RuntimeException e) {
            if (MongoErrors.duplicateKey(e).isPresent()) {
                throw new AlreadyPostedException();
            }
            throw e;
        }
        return j;
    }

    @Override
    public void markReversed(ObjectId groupId, ObjectId journalId, ObjectId reversalId) {
        var r = MongoTx.updateOne(
                journals,
                Filters.and(
                        Filters.eq("_id", journalId),
                        Filters.eq("groupId", groupId),
                        Filters.eq("reversedByJournalId", null)),
                Updates.set("reversedByJournalId", reversalId));
        if (r.getMatchedCount() != 1) {
            throw new AlreadyPostedException();
        }
    }

    @Override
    public Optional<PostedJournal> findById(ObjectId groupId, ObjectId journalId) {
        return Optional.ofNullable(MongoTx.findOne(
                        journals, Filters.and(Filters.eq("_id", journalId), Filters.eq("groupId", groupId))))
                .map(MongoLedgerRepository::toPosted);
    }

    @Override
    public List<PostedJournal> all(ObjectId groupId) {
        return MongoTx.list(journals, Filters.eq("groupId", groupId), Sorts.ascending("seq")).stream()
                .map(MongoLedgerRepository::toPosted)
                .toList();
    }

    @Override
    public List<PostedJournal> page(ObjectId groupId, long afterSeq, int limit) {
        return MongoTx.find(journals, Filters.and(Filters.eq("groupId", groupId), Filters.gt("seq", afterSeq)))
                .sort(Sorts.ascending("seq"))
                .limit(limit)
                .map(MongoLedgerRepository::toPosted)
                .into(new ArrayList<>());
    }

    @Override
    public Projection applyDeltas(
            ObjectId groupId, long seq, BigDecimal fundDelta, Map<String, BigDecimal> memberDeltas) {
        List<Bson> updates = new ArrayList<>();
        updates.add(Updates.inc("fund", fundDelta));
        memberDeltas.forEach((memberId, delta) -> updates.add(Updates.inc("members." + memberId, delta)));
        updates.add(Updates.max("seq", seq));
        updates.add(Updates.set("updatedAt", Instant.now(clock)));
        BalanceProjectionDocument d =
                MongoTx.findOneAndUpdate(balances, Filters.eq("_id", groupId), Updates.combine(updates), true);
        return toProjection(d);
    }

    @Override
    public List<ObjectId> groupIdsWithLedger() {
        // A balance projection exists for every group with at least one posting.
        List<ObjectId> ids = new java.util.ArrayList<>();
        MongoTx.find(balances, Filters.empty())
                .projection(com.mongodb.client.model.Projections.include("_id"))
                .forEach(d -> ids.add(d.id));
        return ids;
    }

    @Override
    public Optional<Projection> projection(ObjectId groupId) {
        return Optional.ofNullable(MongoTx.findOne(balances, Filters.eq("_id", groupId)))
                .map(MongoLedgerRepository::toProjection);
    }

    @Override
    public Map<ObjectId, Projection> projections(List<ObjectId> groupIds) {
        Map<ObjectId, Projection> out = new HashMap<>();
        if (groupIds.isEmpty()) {
            return out;
        }
        for (BalanceProjectionDocument d : MongoTx.list(balances, Filters.in("_id", groupIds), null)) {
            out.put(d.id, toProjection(d));
        }
        return out;
    }

    @Override
    public FundTransaction insertFundTransaction(FundTransaction t) {
        FundTransactionDocument d = new FundTransactionDocument();
        d.id = t.id();
        d.groupId = t.groupId();
        d.type = t.type();
        d.amount = t.amount();
        d.balanceAfter = t.balanceAfter();
        d.memberId = t.memberId();
        d.sourceType = t.source().type();
        d.sourceId = t.source().id();
        d.journalId = t.journalId();
        d.custodianMemberId = t.custodianMemberId();
        d.description = t.description();
        d.occurredAt = t.occurredAt();
        MongoTx.insert(fund, d);
        return t;
    }

    @Override
    public List<FundTransaction> fundStatement(ObjectId groupId) {
        return MongoTx.list(fund, Filters.eq("groupId", groupId), Sorts.ascending("occurredAt", "_id")).stream()
                .map(d -> new FundTransaction(
                        d.id,
                        d.groupId,
                        d.type,
                        Amounts.of(d.amount),
                        Amounts.of(d.balanceAfter),
                        d.memberId,
                        new PostedJournal.SourceRef(d.sourceType, d.sourceId),
                        d.journalId,
                        d.custodianMemberId,
                        d.description,
                        d.occurredAt))
                .toList();
    }

    private static Projection toProjection(BalanceProjectionDocument d) {
        Map<String, BigDecimal> members = new LinkedHashMap<>();
        if (d.members != null) {
            d.members.forEach((k, v) -> members.put(k, Amounts.of(v)));
        }
        return new Projection(d.seq, d.fund == null ? Amounts.ZERO : Amounts.of(d.fund), members);
    }

    static PostedJournal toPosted(JournalDocument d) {
        List<JournalLine> lines = d.lines.stream()
                .map(l -> new JournalLine(
                        "FUND_CASH".equals(l.account) ? Account.FUND : Account.member(l.memberId.toHexString()),
                        l.debit,
                        l.credit))
                .toList();
        Journal journal = new Journal(
                JournalType.valueOf(d.type),
                d.reversedType == null ? null : JournalType.valueOf(d.reversedType),
                lines);
        return new PostedJournal(
                d.id,
                d.groupId,
                d.seq,
                journal,
                new PostedJournal.SourceRef(d.sourceType, d.sourceId),
                d.reversesJournalId,
                d.reversedByJournalId,
                d.effectiveDate,
                d.postedByMemberId,
                d.createdAt);
    }
}
