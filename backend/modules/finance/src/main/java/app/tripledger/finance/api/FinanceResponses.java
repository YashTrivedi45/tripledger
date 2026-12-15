package app.tripledger.finance.api;

import app.tripledger.finance.application.BalanceService;
import app.tripledger.finance.application.Contribution;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.Expense;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.finance.application.FundTransaction;
import app.tripledger.finance.application.PostedJournal;
import app.tripledger.finance.application.Roster;
import app.tripledger.finance.domain.MemberTotals;
import app.tripledger.finance.domain.Reconciliation;
import app.tripledger.group.application.Member;
import app.tripledger.platform.error.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** JSON shapes of the finance API. Money is always a decimal string with two places ("5000.00"). */
public final class FinanceResponses {

    private FinanceResponses() {}

    // ---- shared ----------------------------------------------------------------------------------------------------

    public record MemberRef(String id, String displayName, boolean removed) {

        static MemberRef of(Roster roster, ObjectId id) {
            if (id == null) {
                return null;
            }
            return roster.find(id).map(MemberRef::of).orElse(new MemberRef(id.toHexString(), "Former member", true));
        }

        static MemberRef of(Member m) {
            return m == null ? null : new MemberRef(m.id().toHexString(), m.displayName(), m.isRemoved());
        }

        static List<MemberRef> all(Roster roster, List<ObjectId> ids) {
            return ids.stream().map(id -> of(roster, id)).toList();
        }
    }

    static String money(BigDecimal v) {
        return v == null
                ? null
                : v.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }

    static String hex(ObjectId id) {
        return id == null ? null : id.toHexString();
    }

    /** Parses a decimal amount sent as a string (or JSON number). Scale is checked later by the domain. */
    static BigDecimal parseMoney(String field, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(raw.strip());
        } catch (NumberFormatException e) {
            throw ApiException.invalid(field, "Must be a decimal amount such as 1250.50");
        }
    }

    static Map<String, BigDecimal> parseValues(Map<String, String> raw) {
        if (raw == null) {
            return null;
        }
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            BigDecimal d = parseMoney("splitValues." + k, v);
            if (d == null) {
                throw ApiException.invalid("splitValues." + k, "A value is required");
            }
            out.put(k, d);
        });
        return out;
    }

    // ---- expenses --------------------------------------------------------------------------------------------------

    /** {@code type} FUND (paid from the common fund) or MEMBER (with member). */
    public record SourceResponse(String type, MemberRef member, String amount) {}

    public record ShareResponse(MemberRef member, String amount) {}

    public record ExpenseResponse(
            String id,
            String status,
            String amount,
            String currency,
            String category,
            String description,
            LocalDate expenseDate,
            String splitType,
            Map<String, String> splitValues,
            List<SourceResponse> fundingSources,
            List<ShareResponse> splits,
            String channel,
            MemberRef proposedBy,
            MemberRef confirmedBy,
            Instant confirmedAt,
            MemberRef closedBy,
            Instant closedAt,
            String closeReason,
            String supersedesExpenseId,
            String supersededByExpenseId,
            /** Who can confirm it now (pending only). */
            List<MemberRef> awaiting,
            /** What the caller may do: CONFIRM, REJECT, CORRECT, REVERSE. */
            List<String> actions,
            Instant createdAt,
            Instant updatedAt,
            long version) {

        static ExpenseResponse from(ExpenseService.Outcome o) {
            return from(o.expense(), o.roster(), o.awaiting(), o.actions());
        }

        static ExpenseResponse from(Expense e, Roster r, List<ObjectId> awaiting, List<String> actions) {
            return new ExpenseResponse(
                    hex(e.id()),
                    e.status().name(),
                    money(e.amount()),
                    e.currency(),
                    e.category().name(),
                    e.description(),
                    e.expenseDate(),
                    e.splitType().name(),
                    stringValues(e.splitValues()),
                    sources(r, e.fundingSources()),
                    e.splits().stream()
                            .map(s -> new ShareResponse(MemberRef.of(r, s.memberId()), money(s.amount())))
                            .toList(),
                    e.channel(),
                    MemberRef.of(r, e.proposedByMemberId()),
                    MemberRef.of(r, e.confirmedByMemberId()),
                    e.confirmedAt(),
                    MemberRef.of(r, e.closedByMemberId()),
                    e.closedAt(),
                    e.closeReason(),
                    hex(e.supersedesExpenseId()),
                    hex(e.supersededByExpenseId()),
                    MemberRef.all(r, awaiting),
                    actions,
                    e.createdAt(),
                    e.updatedAt(),
                    e.version());
        }
    }

    static List<SourceResponse> sources(Roster r, List<Expense.Source> sources) {
        return sources.stream()
                .map(s -> s.isFund()
                        ? new SourceResponse("FUND", null, money(s.amount()))
                        : new SourceResponse("MEMBER", MemberRef.of(r, s.memberId()), money(s.amount())))
                .toList();
    }

    private static Map<String, String> stringValues(Map<String, BigDecimal> values) {
        Map<String, String> out = new LinkedHashMap<>();
        if (values != null) {
            values.forEach((k, v) -> out.put(k, v.toPlainString()));
        }
        return out;
    }

    /** What the expense would look like if saved now. Nothing is stored. */
    public record PreviewResponse(
            String amount,
            String category,
            String description,
            LocalDate expenseDate,
            String splitType,
            List<SourceResponse> fundingSources,
            List<ShareResponse> splits) {

        static PreviewResponse from(ExpenseService.Draft d, Roster r) {
            return new PreviewResponse(
                    money(d.amount()),
                    d.category().name(),
                    d.description(),
                    d.expenseDate(),
                    d.splitType().name(),
                    sources(r, d.sources()),
                    d.splits().stream()
                            .map(s -> new ShareResponse(MemberRef.of(r, s.memberId()), money(s.amount())))
                            .toList());
        }
    }

    // ---- contributions ---------------------------------------------------------------------------------------------

    public record ContributionResponse(
            String id,
            String status,
            MemberRef member,
            String amount,
            String currency,
            String method,
            String reference,
            String note,
            MemberRef proposedBy,
            MemberRef confirmedBy,
            Instant confirmedAt,
            MemberRef closedBy,
            Instant closedAt,
            String closeReason,
            List<MemberRef> awaiting,
            /** CONFIRM, REJECT, REVERSE. */
            List<String> actions,
            Instant createdAt,
            Instant updatedAt,
            long version) {

        static ContributionResponse from(ContributionService.Outcome o) {
            Contribution c = o.contribution();
            Roster r = o.roster();
            return new ContributionResponse(
                    hex(c.id()),
                    c.status().name(),
                    MemberRef.of(r, c.memberId()),
                    money(c.amount()),
                    c.currency(),
                    c.method().name(),
                    c.reference(),
                    c.note(),
                    MemberRef.of(r, c.proposedByMemberId()),
                    MemberRef.of(r, c.confirmedByMemberId()),
                    c.confirmedAt(),
                    MemberRef.of(r, c.closedByMemberId()),
                    c.closedAt(),
                    c.closeReason(),
                    MemberRef.all(r, o.awaiting()),
                    o.actions(),
                    c.createdAt(),
                    c.updatedAt(),
                    c.version());
        }
    }

    // ---- fund ------------------------------------------------------------------------------------------------------

    public record MemberFundResponse(MemberRef member, String contributed, String pending, String remaining) {}

    public record FundResponse(
            boolean enabled,
            MemberRef custodian,
            String targetPerMember,
            String expected,
            String collected,
            String spent,
            String balance,
            String pending,
            List<MemberFundResponse> perMember) {

        static FundResponse from(FinanceQueries.FundOverview f) {
            return new FundResponse(
                    f.enabled(),
                    MemberRef.of(f.custodian()),
                    money(f.targetPerMember()),
                    money(f.expected()),
                    money(f.collected()),
                    money(f.spent()),
                    money(f.balance()),
                    money(f.pending()),
                    f.perMember().stream()
                            .map(m -> new MemberFundResponse(
                                    MemberRef.of(m.member()),
                                    money(m.contributed()),
                                    money(m.pending()),
                                    money(m.remaining())))
                            .toList());
        }
    }

    /** One line of the fund statement: money in (positive) or out (negative), and the balance after it. */
    public record FundTransactionResponse(
            String id,
            String type,
            String amount,
            String balanceAfter,
            MemberRef member,
            String sourceType,
            String sourceId,
            String description,
            Instant occurredAt) {

        static FundTransactionResponse from(FundTransaction t, Roster r) {
            return new FundTransactionResponse(
                    hex(t.id()),
                    t.type(),
                    money(t.amount()),
                    money(t.balanceAfter()),
                    MemberRef.of(r, t.memberId()),
                    t.source() == null ? null : t.source().type(),
                    t.source() == null ? null : hex(t.source().id()),
                    t.description(),
                    t.occurredAt());
        }
    }

    // ---- balances --------------------------------------------------------------------------------------------------

    /** net &gt; 0: the group owes this member; net &lt; 0: the member owes the group. */
    public record BalanceResponse(
            MemberRef member, String paidPersonally, String contributed, String share, String settled, String net) {

        static BalanceResponse from(Member m, MemberTotals t) {
            return new BalanceResponse(
                    MemberRef.of(m),
                    money(t.paidPersonally()),
                    money(t.contributed()),
                    money(t.share()),
                    money(t.settled()),
                    money(t.net()));
        }
    }

    public record TotalsResponse(
            String totalExpenses,
            String totalPaidPersonally,
            String fundCollected,
            String fundSpent,
            String fundBalance,
            String totalShares,
            String totalReceivable,
            String totalPayable,
            boolean ok) {

        static TotalsResponse from(Reconciliation r) {
            return new TotalsResponse(
                    money(r.totalExpenses()),
                    money(r.totalPaidPersonally()),
                    money(r.fundCollected()),
                    money(r.fundSpent()),
                    money(r.fundBalance()),
                    money(r.totalShares()),
                    money(r.totalReceivable()),
                    money(r.totalPayable()),
                    r.ok());
        }
    }

    /**
     * {@code complete} is false when the caller may only see their own row. Group totals are shown to every member
     * (Q11); they reveal no individual balance.
     */
    public record BalancesResponse(
            List<BalanceResponse> members,
            boolean complete,
            String fundBalance,
            long ledgerSeq,
            TotalsResponse totals) {

        static BalancesResponse from(BalanceService.GroupBalances b) {
            return new BalancesResponse(
                    b.members().stream()
                            .map(x -> BalanceResponse.from(x.member(), x.totals()))
                            .toList(),
                    b.complete(),
                    money(b.fundBalance()),
                    b.ledgerSeq(),
                    TotalsResponse.from(b.totals()));
        }
    }

    public record ReconciliationResponse(
            TotalsResponse figures,
            String registerExpenses,
            String registerContributions,
            String projectedFund,
            boolean projectionMatches,
            boolean ok,
            long ledgerSeq) {

        static ReconciliationResponse from(BalanceService.ReconciliationReport r) {
            return new ReconciliationResponse(
                    TotalsResponse.from(r.figures()),
                    money(r.registerExpenses()),
                    money(r.registerContributions()),
                    money(r.projectedFund()),
                    r.projectionMatches(),
                    r.ok(),
                    r.ledgerSeq());
        }
    }

    public record LineResponse(String account, MemberRef member, String debit, String credit) {}

    public record JournalResponse(
            String id,
            long seq,
            String type,
            String reversedType,
            List<LineResponse> lines,
            String sourceType,
            String sourceId,
            String reversesJournalId,
            String reversedByJournalId,
            LocalDate effectiveDate,
            MemberRef postedBy,
            Instant createdAt) {

        static JournalResponse from(PostedJournal p, Roster r) {
            return new JournalResponse(
                    hex(p.id()),
                    p.seq(),
                    p.journal().type().name(),
                    p.journal().reversedType() == null
                            ? null
                            : p.journal().reversedType().name(),
                    p.journal().lines().stream()
                            .map(l -> new LineResponse(
                                    l.account().type().name(),
                                    l.account().isFund()
                                            ? null
                                            : MemberRef.of(
                                                    r, new ObjectId(l.account().memberId())),
                                    money(l.debit()),
                                    money(l.credit())))
                            .toList(),
                    p.source() == null ? null : p.source().type(),
                    p.source() == null ? null : hex(p.source().id()),
                    hex(p.reversesJournalId()),
                    hex(p.reversedByJournalId()),
                    p.effectiveDate(),
                    MemberRef.of(r, p.postedByMemberId()),
                    p.createdAt());
        }
    }

    public record PendingResponse(List<ExpenseResponse> expenses, List<ContributionResponse> contributions) {}

    /** One of my groups on the Expenses tab. */
    public record GroupSummaryResponse(
            String groupId, String name, String currency, boolean readOnly, String net, int awaitingMe) {

        static GroupSummaryResponse from(BalanceService.GroupSummary s) {
            var g = s.view().group();
            return new GroupSummaryResponse(
                    hex(g.id()), g.name(), g.currency(), g.isReadOnly(), money(s.net()), s.awaitingMe());
        }
    }
}
