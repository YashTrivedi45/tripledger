package app.tripledger.finance.infrastructure;

import app.tripledger.finance.application.Expense;
import app.tripledger.finance.application.ExpenseRepository;
import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ExpenseCategory;
import app.tripledger.finance.domain.ExpenseStatus;
import app.tripledger.finance.domain.SplitType;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoExpenseRepository implements ExpenseRepository {

    private final MongoCollection<ExpenseDocument> expenses;
    private final MongoCollection<ExpenseSplitDocument> splits;

    MongoExpenseRepository(Collections collections) {
        this.expenses = collections.of(ExpenseDocument.class);
        this.splits = collections.of(ExpenseSplitDocument.class);
    }

    @Override
    public Expense insert(Expense e) {
        try {
            MongoTx.insert(expenses, toDocument(e));
        } catch (RuntimeException ex) {
            if (MongoErrors.duplicateKey(ex).isPresent()) {
                throw new DuplicateClientRefException();
            }
            throw ex;
        }
        for (Expense.Share s : e.splits()) {
            ExpenseSplitDocument d = new ExpenseSplitDocument();
            d.id = new ObjectId();
            d.groupId = e.groupId();
            d.expenseId = e.id();
            d.memberId = s.memberId();
            d.shareAmount = s.amount();
            d.inputValue = e.splitValues().get(s.memberId().toHexString());
            d.status = e.status().name();
            d.createdAt = e.createdAt();
            MongoTx.insert(splits, d);
        }
        return e;
    }

    @Override
    public Optional<Expense> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(
                        MongoTx.findOne(expenses, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoExpenseRepository::toExpense);
    }

    @Override
    public Optional<Expense> findByClientRef(ObjectId groupId, String clientRef) {
        return Optional.ofNullable(MongoTx.findOne(
                        expenses, Filters.and(Filters.eq("groupId", groupId), Filters.eq("clientRef", clientRef))))
                .map(MongoExpenseRepository::toExpense);
    }

    @Override
    public Optional<Expense> updateIfVersion(Expense e) {
        ExpenseDocument d = toDocument(e);
        ExpenseDocument saved = MongoTx.findOneAndReplace(
                expenses,
                Filters.and(
                        Filters.eq("_id", e.id()),
                        Filters.eq("groupId", e.groupId()),
                        Filters.eq("version", e.version() - 1)),
                d);
        if (saved == null) {
            return Optional.empty();
        }
        MongoTx.updateMany(
                splits,
                Filters.and(Filters.eq("groupId", e.groupId()), Filters.eq("expenseId", e.id())),
                Updates.set("status", e.status().name()));
        return Optional.of(e);
    }

    @Override
    public List<Expense> list(ObjectId groupId, Filter f, int limit) {
        List<Bson> and = new ArrayList<>();
        and.add(Filters.eq("groupId", groupId));
        if (f.statuses() != null && !f.statuses().isEmpty()) {
            and.add(Filters.in("status", f.statuses().stream().map(Enum::name).toList()));
        }
        if (f.category() != null) {
            and.add(Filters.eq("category", f.category()));
        }
        if (f.memberId() != null) {
            and.add(Filters.or(
                    Filters.eq("splits.memberId", f.memberId()), Filters.eq("fundingSources.memberId", f.memberId())));
        }
        if (f.from() != null) {
            and.add(Filters.gte("expenseDate", f.from()));
        }
        if (f.to() != null) {
            and.add(Filters.lte("expenseDate", f.to()));
        }
        return MongoTx.find(expenses, Filters.and(and))
                .sort(Sorts.orderBy(Sorts.descending("expenseDate"), Sorts.descending("_id")))
                .limit(limit)
                .map(MongoExpenseRepository::toExpense)
                .into(new ArrayList<>());
    }

    @Override
    public long countProposed(ObjectId groupId) {
        return MongoTx.count(
                expenses,
                Filters.and(Filters.eq("groupId", groupId), Filters.eq("status", ExpenseStatus.PROPOSED.name())));
    }

    @Override
    public List<Expense> listProposed(ObjectId groupId) {
        return list(groupId, new Filter(List.of(ExpenseStatus.PROPOSED), null, null, null, null), 500);
    }

    static ExpenseDocument toDocument(Expense e) {
        ExpenseDocument d = new ExpenseDocument();
        d.id = e.id();
        d.groupId = e.groupId();
        d.clientRef = e.clientRef();
        d.status = e.status().name();
        d.fundingSources = e.fundingSources().stream()
                .map(s -> {
                    ExpenseDocument.Source x = new ExpenseDocument.Source();
                    x.type = s.isFund() ? "FUND" : "MEMBER";
                    x.memberId = s.memberId();
                    x.amount = s.amount();
                    return x;
                })
                .toList();
        d.amount = e.amount();
        d.currency = e.currency();
        d.category = e.category().name();
        d.description = e.description();
        d.expenseDate = e.expenseDate();
        d.splitType = e.splitType().name();
        d.splitValues = e.splitValues();
        d.splits = e.splits().stream()
                .map(s -> {
                    ExpenseDocument.Share x = new ExpenseDocument.Share();
                    x.memberId = s.memberId();
                    x.amount = s.amount();
                    return x;
                })
                .toList();
        d.channel = e.channel();
        d.journalId = e.journalId();
        d.supersedesExpenseId = e.supersedesExpenseId();
        d.supersededByExpenseId = e.supersededByExpenseId();
        d.proposedByMemberId = e.proposedByMemberId();
        d.confirmedByMemberId = e.confirmedByMemberId();
        d.confirmedAt = e.confirmedAt();
        d.closedByMemberId = e.closedByMemberId();
        d.closedAt = e.closedAt();
        d.closeReason = e.closeReason();
        d.createdAt = e.createdAt();
        d.updatedAt = e.updatedAt();
        d.version = e.version();
        return d;
    }

    static Expense toExpense(ExpenseDocument d) {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        if (d.splitValues != null) {
            d.splitValues.forEach((k, v) -> values.put(k, v));
        }
        return new Expense(
                d.id,
                d.groupId,
                d.clientRef,
                ExpenseStatus.valueOf(d.status),
                d.fundingSources.stream()
                        .map(s -> new Expense.Source("FUND".equals(s.type) ? null : s.memberId, Amounts.of(s.amount)))
                        .toList(),
                Amounts.of(d.amount),
                d.currency,
                ExpenseCategory.valueOf(d.category),
                d.description,
                d.expenseDate,
                SplitType.valueOf(d.splitType),
                values,
                d.splits.stream()
                        .map(s -> new Expense.Share(s.memberId, Amounts.of(s.amount)))
                        .toList(),
                d.channel,
                d.journalId,
                d.supersedesExpenseId,
                d.supersededByExpenseId,
                d.proposedByMemberId,
                d.confirmedByMemberId,
                d.confirmedAt,
                d.closedByMemberId,
                d.closedAt,
                d.closeReason,
                d.createdAt,
                d.updatedAt,
                d.version);
    }
}
