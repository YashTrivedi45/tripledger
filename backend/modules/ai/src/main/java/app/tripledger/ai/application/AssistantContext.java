package app.tripledger.ai.application;

import app.tripledger.ai.domain.Plan;
import app.tripledger.ai.domain.PlanContext;
import app.tripledger.ai.domain.RosterEntry;
import app.tripledger.finance.application.Contribution;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.Expense;
import app.tripledger.finance.application.ExpenseRepository;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.finance.application.Roster;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Gathers the facts the planner may rely on (members, the fund, recent records), all from the database. Nothing here
 * comes from the model.
 */
@ApplicationScoped
class AssistantContext {

    static final Duration DUPLICATE_WINDOW = Duration.ofHours(24);

    private final ExpenseService expenses;
    private final ContributionService contributions;
    private final FinanceQueries finance;
    private final ExtractionRepository extractions;
    private final Clock clock;
    private final BigDecimal maxAmount;
    private final double confidenceThreshold;

    AssistantContext(
            ExpenseService expenses,
            ContributionService contributions,
            FinanceQueries finance,
            ExtractionRepository extractions,
            Clock clock,
            @ConfigProperty(name = "tripledger.finance.max-amount", defaultValue = "1000000") BigDecimal maxAmount,
            @ConfigProperty(name = "tripledger.ai.confidence-threshold", defaultValue = "0.8")
                    double confidenceThreshold) {
        this.expenses = expenses;
        this.contributions = contributions;
        this.finance = finance;
        this.extractions = extractions;
        this.clock = clock;
        this.maxAmount = maxAmount;
        this.confidenceThreshold = confidenceThreshold;
    }

    Roster roster(MemberContext ctx) {
        return expenses.roster(ctx);
    }

    /** {@code self}: the extraction being planned, left out of duplicate detection. */
    PlanContext plan(MemberContext speaker, Roster roster, String text, ObjectId self) {
        Instant now = Instant.now(clock);
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        boolean fundEnabled = speaker.group().fund().enabled();
        BigDecimal balance = fundEnabled ? finance.fund(speaker).balance() : BigDecimal.ZERO;
        ObjectId custodian = speaker.group().fund().custodianMemberId();
        return new PlanContext(
                text,
                speaker.memberId().toHexString(),
                custodian == null ? null : custodian.toHexString(),
                fundEnabled,
                balance,
                speaker.group().currency(),
                roster.all().stream()
                        .filter(m -> !m.isRemoved())
                        .map(AssistantContext::entry)
                        .toList(),
                recent(speaker, now, self),
                now,
                today,
                maxAmount,
                confidenceThreshold);
    }

    TransactionExtractor.Request request(MemberContext speaker, Roster roster, String text) {
        ObjectId custodian = speaker.group().fund().custodianMemberId();
        return new TransactionExtractor.Request(
                text,
                speaker.member().displayName(),
                roster.active().stream()
                        .map(m -> new TransactionExtractor.Person(m.displayName(), m.aliases()))
                        .toList(),
                custodian == null ? null : roster.name(custodian),
                speaker.group().fund().enabled(),
                speaker.group().currency(),
                LocalDate.ofInstant(Instant.now(clock), ZoneOffset.UTC));
    }

    private static RosterEntry entry(Member m) {
        return new RosterEntry(m.id().toHexString(), m.displayName(), m.aliases(), m.isActive());
    }

    /** Expenses, contributions and open proposals of the last 24 hours, newest first. */
    private List<PlanContext.RecentItem> recent(MemberContext ctx, Instant now, ObjectId self) {
        Instant since = now.minus(DUPLICATE_WINDOW);
        List<PlanContext.RecentItem> items = new ArrayList<>();
        LocalDate from = LocalDate.ofInstant(since, ZoneOffset.UTC).minusDays(1);
        for (Expense e : expenses.list(ctx, new ExpenseRepository.Filter(null, null, null, from, null))) {
            if (e.createdAt().isBefore(since) || e.supersededByExpenseId() != null || isClosed(e)) {
                continue;
            }
            for (Expense.Source s : e.fundingSources()) {
                items.add(new PlanContext.RecentItem(
                        s.memberId() == null ? null : s.memberId().toHexString(),
                        e.amount(),
                        e.description(),
                        false,
                        e.createdAt()));
            }
        }
        for (Contribution c : contributions.list(ctx, null)) {
            if (c.createdAt().isBefore(since)) {
                break; // newest first
            }
            if (c.closedAt() == null) {
                items.add(
                        new PlanContext.RecentItem(c.memberId().toHexString(), c.amount(), null, true, c.createdAt()));
            }
        }
        for (Extraction x : extractions.proposedSince(ctx.groupId(), since)) {
            if (x.id().equals(self)) {
                continue;
            }
            if (x.draft() instanceof Plan.ExpenseDraft d) {
                for (Plan.Source s : d.sources()) {
                    items.add(new PlanContext.RecentItem(
                            s.memberId(), d.amount(), d.description(), false, x.createdAt()));
                }
            } else if (x.draft() instanceof Plan.ContributionDraft d) {
                items.add(new PlanContext.RecentItem(d.memberId(), d.amount(), null, true, x.createdAt()));
            }
        }
        return items;
    }

    /** Rejected, reversed and corrected expenses are not duplicates of anything. */
    private static boolean isClosed(Expense e) {
        return e.closedAt() != null;
    }

    static Map<String, String> names(Roster roster) {
        Map<String, String> names = new java.util.HashMap<>();
        roster.all().forEach(m -> names.put(m.id().toHexString(), m.displayName()));
        return names;
    }
}
