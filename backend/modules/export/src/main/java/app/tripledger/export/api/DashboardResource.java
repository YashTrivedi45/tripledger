package app.tripledger.export.api;

import app.tripledger.export.application.DashboardService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/** The home dashboard, and the response shapes of both dashboards. Money is a decimal string. */
@Path("/dashboard")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Dashboard")
public class DashboardResource {

    // ---- home ------------------------------------------------------------------------------------------------------

    public record HomeGroup(
            String groupId,
            String name,
            String currency,
            String status,
            String role,
            String net,
            int toConfirm,
            int paymentsToConfirm) {}

    public record HomeTotal(String currency, String toReceive, String toPay) {}

    public record HomeResponse(List<HomeGroup> groups, List<HomeTotal> totals, int pendingActions, long unread) {}

    // ---- group -----------------------------------------------------------------------------------------------------

    public record GroupInfo(
            String id,
            String name,
            String currency,
            String status,
            LocalDate startDate,
            LocalDate endDate,
            int memberCount,
            long ledgerSeq) {}

    public record Me(
            String memberId,
            String role,
            boolean custodian,
            String paidPersonally,
            String contributed,
            String share,
            String settled,
            String net) {}

    public record Category(String category, String amount, int count) {}

    public record Spending(String total, int count, String myShare, String paidFromFund, List<Category> byCategory) {}

    public record Fund(
            boolean enabled,
            String balance,
            String collected,
            String spent,
            String expected,
            String myContributed,
            String myRemaining) {}

    public record Actions(
            int expensesToConfirm,
            int contributionsToConfirm,
            int paymentsToConfirm,
            int paymentsToMake,
            String toPay,
            String toReceive) {}

    public record Settlement(String status, int planVersion, boolean complete) {}

    public record Reconciliation(
            boolean ok,
            long ledgerSeq,
            String totalExpenses,
            String paidPersonally,
            String totalShares,
            String fundCollected,
            String fundSpent,
            String fundBalance,
            String totalReceivable,
            String totalPayable) {}

    public record LastExport(String id, String status, Instant createdAt, String failure) {}

    public record Admin(
            Reconciliation reconciliation,
            int proposedExpenses,
            int proposedContributions,
            int paymentsInProgress,
            int paymentsDisputed,
            LastExport lastExport) {}

    /** {@code admin} is present for group admins only. */
    public record GroupDashboardResponse(
            GroupInfo group,
            Me me,
            Spending spending,
            Fund fund,
            Actions actions,
            Settlement settlement,
            Admin admin) {}

    private final DashboardService dashboards;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    DashboardResource(DashboardService dashboards, GroupAccessService access, CurrentUser currentUser) {
        this.dashboards = dashboards;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "Home: my trips, what I owe and am owed, and what waits for me")
    public HomeResponse home() {
        var h = dashboards.home(currentUser.userId());
        return new HomeResponse(
                h.groups().stream()
                        .map(l -> new HomeGroup(
                                l.view().group().id().toHexString(),
                                l.view().group().name(),
                                l.view().group().currency(),
                                String.valueOf(l.view().group().status()),
                                String.valueOf(l.view().me().role()),
                                m(l.net()),
                                l.toConfirm(),
                                l.paymentsToConfirm()))
                        .toList(),
                h.totals().stream()
                        .map(t -> new HomeTotal(t.currency(), m(t.toReceive()), m(t.toPay())))
                        .toList(),
                h.pendingActions(),
                h.unread());
    }

    static String m(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v)
                .setScale(2, RoundingMode.UNNECESSARY)
                .toPlainString();
    }
}
