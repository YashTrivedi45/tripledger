package app.tripledger.finance.application;

import app.tripledger.finance.domain.ExpenseStatus;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for expenses (and their per-member split rows). */
public interface ExpenseRepository {

    /** Thrown when {@code clientRef} was already used in the group. */
    final class DuplicateClientRefException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    Expense insert(Expense expense);

    Optional<Expense> findById(ObjectId groupId, ObjectId id);

    Optional<Expense> findByClientRef(ObjectId groupId, String clientRef);

    /** Saves if the stored version matches {@code expense.version() - 1}; empty if someone else changed it. */
    Optional<Expense> updateIfVersion(Expense expense);

    record Filter(List<ExpenseStatus> statuses, String category, ObjectId memberId, LocalDate from, LocalDate to) {}

    List<Expense> list(ObjectId groupId, Filter filter, int limit);

    long countProposed(ObjectId groupId);

    List<Expense> listProposed(ObjectId groupId);
}
