package app.tripledger.finance.application;

import app.tripledger.finance.domain.Account;
import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.Journal;
import app.tripledger.finance.domain.JournalLine;
import app.tripledger.finance.domain.JournalType;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.GroupLedgerSequence;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.mongo.MongoTx;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * The only way anything reaches the ledger. Inside the caller's transaction it takes the group's next ledger
 * sequence, stores the (balanced) journal, updates the balance projection, enforces that the fund never goes negative
 * and that Σ member balances == fund cash, and writes the fund statement line. Any failure aborts the whole
 * transaction, so a confirmation and its journal are saved together or not at all.
 */
@ApplicationScoped
public class LedgerPoster {

    private final LedgerRepository ledger;
    private final GroupLedgerSequence sequence;
    private final Clock clock;
    private final MeterRegistry registry;

    LedgerPoster(LedgerRepository ledger, GroupLedgerSequence sequence, Clock clock, MeterRegistry registry) {
        this.registry = registry;
        this.ledger = ledger;
        this.sequence = sequence;
        this.clock = clock;
    }

    @MongoTransactional
    public PostedJournal post(
            MemberContext ctx,
            Journal journal,
            PostedJournal.SourceRef source,
            LocalDate effectiveDate,
            ObjectId reverses,
            String description) {
        long seq = sequence.next(ctx.groupId());
        Instant now = Instant.now(clock);
        PostedJournal posted;
        try {
            posted = ledger.insert(new PostedJournal(
                    new ObjectId(),
                    ctx.groupId(),
                    seq,
                    journal,
                    source,
                    reverses,
                    null,
                    effectiveDate,
                    ctx.memberId(),
                    now));
        } catch (LedgerRepository.AlreadyPostedException e) {
            throw FinanceErrors.conflict("already-posted", "This has already been recorded in the ledger");
        }
        if (reverses != null) {
            ledger.markReversed(ctx.groupId(), reverses, posted.id());
        }

        BigDecimal fundDelta = Amounts.ZERO;
        Map<String, BigDecimal> memberDeltas = new HashMap<>();
        for (JournalLine line : journal.lines()) {
            if (line.account().isFund()) {
                fundDelta = fundDelta.add(line.debit()).subtract(line.credit());
            } else {
                memberDeltas.merge(line.account().memberId(), line.credit().subtract(line.debit()), BigDecimal::add);
            }
        }
        LedgerRepository.Projection after = ledger.applyDeltas(ctx.groupId(), seq, fundDelta, memberDeltas);
        if (after.fund().signum() < 0) {
            throw FinanceErrors.fundInsufficient(after.fund().subtract(fundDelta));
        }
        BigDecimal memberSum = Amounts.sum(after.members().values());
        if (memberSum.compareTo(after.fund()) != 0) {
            // Cannot happen with balanced journals; if it ever does, refuse to record anything.
            throw new IllegalStateException("Ledger invariant broken in group " + ctx.groupId() + ": Σ members "
                    + memberSum + " ≠ fund " + after.fund());
        }

        if (fundDelta.signum() != 0
                || journal.lines().stream().anyMatch(l -> l.account().equals(Account.FUND))) {
            ledger.insertFundTransaction(new FundTransaction(
                    new ObjectId(),
                    ctx.groupId(),
                    fundType(journal),
                    fundDelta,
                    after.fund(),
                    fundMember(journal),
                    source,
                    posted.id(),
                    ctx.group().fund().custodianMemberId(),
                    description,
                    now));
        }
        // Counted once the transaction has committed, so retried or rolled-back postings are not counted.
        String type = String.valueOf(journal.type());
        MongoTx.afterCommit(() ->
                registry.counter("tripledger.ledger.postings", "type", type).increment());
        return posted;
    }

    private static String fundType(Journal j) {
        if (j.type() == JournalType.REVERSAL) {
            return FundTransaction.REVERSAL;
        }
        if (j.type() == JournalType.FUND_PAYOUT) {
            return FundTransaction.PAYOUT;
        }
        return j.type() == JournalType.CONTRIBUTION ? FundTransaction.CONTRIBUTION : FundTransaction.EXPENSE;
    }

    private static ObjectId fundMember(Journal j) {
        if (j.effectiveType() != JournalType.CONTRIBUTION && j.effectiveType() != JournalType.FUND_PAYOUT) {
            return null;
        }
        return j.lines().stream()
                .filter(l -> !l.account().isFund())
                .map(l -> new ObjectId(l.account().memberId()))
                .findFirst()
                .orElse(null);
    }
}
