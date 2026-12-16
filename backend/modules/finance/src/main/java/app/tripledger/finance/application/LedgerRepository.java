package app.tripledger.finance.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for the append-only ledger, its balance projection and the fund statement. */
public interface LedgerRepository {

    /** Thrown when a source (expense, contribution) already has a posting of that type. */
    final class AlreadyPostedException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    PostedJournal insert(PostedJournal journal);

    /** Links a reversal to the journal it reverses; the only change ever made to a stored journal. */
    void markReversed(ObjectId groupId, ObjectId journalId, ObjectId reversalId);

    Optional<PostedJournal> findById(ObjectId groupId, ObjectId journalId);

    /** All journals of a group in sequence order. */
    List<PostedJournal> all(ObjectId groupId);

    List<PostedJournal> page(ObjectId groupId, long afterSeq, int limit);

    /** Cached balances, kept in step with every posting. */
    record Projection(long seq, BigDecimal fund, Map<String, BigDecimal> members) {}

    /** Adds the deltas to the projection and returns it afterwards. */
    Projection applyDeltas(ObjectId groupId, long seq, BigDecimal fundDelta, Map<String, BigDecimal> memberDeltas);

    Optional<Projection> projection(ObjectId groupId);

    /** Every group that has posted to the ledger (for the nightly integrity check). */
    List<ObjectId> groupIdsWithLedger();

    Map<ObjectId, Projection> projections(List<ObjectId> groupIds);

    FundTransaction insertFundTransaction(FundTransaction tx);

    List<FundTransaction> fundStatement(ObjectId groupId);
}
