package app.tripledger.export.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Everything the workbook shows, already read and labelled. Members are referred to by unique labels; money is
 * BigDecimal. The {@code ledger*} values are what the ledger says, which the workbook's own formulas must reproduce.
 */
public record ExportData(
        Info info,
        List<MemberRow> members,
        List<ChatRow> chat,
        boolean chatTruncated,
        List<ContributionRow> contributions,
        List<ExpenseRow> expenses,
        List<FundRow> fund,
        Plan plan,
        List<PaymentRow> payments,
        List<AuditRow> audit,
        boolean auditTruncated,
        Totals ledger) {

    public record Info(
            String groupName,
            String currency,
            String status,
            LocalDate startDate,
            LocalDate endDate,
            Instant generatedAt,
            ZoneId zone,
            String requestedBy,
            long ledgerSeq,
            String fundHolder) {}

    /** {@code ledger*}: the member's figures according to the ledger. */
    public record MemberRow(
            String label,
            String role,
            String status,
            boolean custodian,
            Instant joinedAt,
            BigDecimal ledgerContributed,
            BigDecimal ledgerPaid,
            BigDecimal ledgerShare,
            BigDecimal ledgerSettled,
            BigDecimal ledgerNet) {}

    public record ChatRow(
            long seq, Instant at, String sender, String kind, String text, boolean edited, boolean deleted) {}

    public record ContributionRow(
            Instant at,
            String member,
            BigDecimal amount,
            String method,
            String reference,
            String status,
            String confirmedBy,
            String note) {}

    /** {@code paidBy} and {@code shares}: member label → amount; members not involved are absent. */
    public record ExpenseRow(
            LocalDate date,
            String description,
            String category,
            String status,
            BigDecimal amount,
            BigDecimal paidFromFund,
            Map<String, BigDecimal> paidBy,
            Map<String, BigDecimal> shares,
            String splitType,
            String proposedBy,
            String confirmedBy,
            String note) {}

    /** {@code amount}: signed change of the fund's cash; {@code recordedBalance}: the balance the ledger recorded. */
    public record FundRow(
            Instant at,
            String type,
            String member,
            String description,
            BigDecimal amount,
            BigDecimal recordedBalance) {}

    public record Plan(
            int version,
            String status,
            long basedOnLedgerSeq,
            String algorithm,
            Instant publishedAt,
            boolean complete,
            List<PlanRow> rows) {}

    /** A step still to do, or a payment in progress against the plan. */
    public record PlanRow(String kind, String from, String to, String carriedOutBy, BigDecimal amount, String status) {}

    public record PaymentRow(
            Instant createdAt,
            String from,
            String to,
            String carriedOutBy,
            BigDecimal amount,
            String method,
            String status,
            String verification,
            String utr,
            String upiRef,
            String recordedBy,
            String confirmedBy,
            Instant confirmedAt,
            String note) {}

    public record AuditRow(Instant at, String actor, String action, String entity, String details) {}

    /** The §4.4 figures as the ledger computes them. */
    public record Totals(
            BigDecimal totalExpenses,
            BigDecimal paidPersonally,
            BigDecimal totalShares,
            BigDecimal fundCollected,
            BigDecimal fundSpent,
            BigDecimal fundBalance,
            BigDecimal totalReceivable,
            BigDecimal totalPayable,
            boolean ok) {}
}
