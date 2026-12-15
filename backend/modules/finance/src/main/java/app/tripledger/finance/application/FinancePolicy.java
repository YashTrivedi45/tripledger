package app.tripledger.finance.application;

import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.bson.types.ObjectId;

/**
 * Who may confirm what (docs/ARCHITECTURE.md §2, Q2): the person whose money it is. The payer confirms their own
 * expense, the custodian confirms money in or out of the fund, and an admin can always confirm. Someone who records
 * that another person paid cannot confirm it for them. While the group is settling, only admins confirm (Q10).
 */
final class FinancePolicy {

    private FinancePolicy() {}

    static void requireWritable(MemberContext ctx) {
        if (!ctx.group().acceptsFinancialChanges()) {
            throw FinanceErrors.conflict(
                    "group-closed", "This group is settled or archived; its records can no longer change");
        }
    }

    static boolean canConfirmExpense(MemberContext ctx, List<Expense.Source> sources) {
        if (ctx.isAdmin()) {
            return true;
        }
        if (ctx.group().isSettling()) {
            return false;
        }
        return sources.stream()
                .allMatch(s -> s.isFund() ? ctx.isCustodian() : s.memberId().equals(ctx.memberId()));
    }

    static boolean canConfirmContribution(MemberContext ctx) {
        return ctx.isAdmin() || ctx.isCustodian();
    }

    /** People (besides admins) whose confirmation is awaited: payers with the app, and the custodian for fund money. */
    static List<ObjectId> awaitingExpense(MemberContext ctx, Roster roster, List<Expense.Source> sources) {
        Set<ObjectId> who = new LinkedHashSet<>();
        for (Expense.Source s : sources) {
            ObjectId id = s.isFund() ? ctx.group().fund().custodianMemberId() : s.memberId();
            roster.find(id).filter(m -> !m.isPlaceholder() && m.isActive()).ifPresent(m -> who.add(m.id()));
        }
        if (ctx.group().isSettling() || who.isEmpty()) {
            return admins(roster);
        }
        return new ArrayList<>(who);
    }

    static List<ObjectId> awaitingContribution(MemberContext ctx, Roster roster) {
        ObjectId custodian = ctx.group().fund().custodianMemberId();
        return roster.find(custodian)
                .filter(Member::isActive)
                .map(m -> List.of(m.id()))
                .orElseGet(() -> admins(roster));
    }

    static List<ObjectId> admins(Roster roster) {
        return roster.active().stream().filter(Member::isAdmin).map(Member::id).toList();
    }
}
