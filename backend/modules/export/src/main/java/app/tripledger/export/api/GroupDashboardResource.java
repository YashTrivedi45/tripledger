package app.tripledger.export.api;

import static app.tripledger.export.api.DashboardResource.m;

import app.tripledger.export.api.DashboardResource.Actions;
import app.tripledger.export.api.DashboardResource.Admin;
import app.tripledger.export.api.DashboardResource.Category;
import app.tripledger.export.api.DashboardResource.Fund;
import app.tripledger.export.api.DashboardResource.GroupDashboardResponse;
import app.tripledger.export.api.DashboardResource.GroupInfo;
import app.tripledger.export.api.DashboardResource.LastExport;
import app.tripledger.export.api.DashboardResource.Me;
import app.tripledger.export.api.DashboardResource.Reconciliation;
import app.tripledger.export.api.DashboardResource.Settlement;
import app.tripledger.export.api.DashboardResource.Spending;
import app.tripledger.export.application.DashboardService;
import app.tripledger.export.application.ExportJob;
import app.tripledger.finance.application.BalanceService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * A trip's dashboard. Its own resource class: JAX-RS picks the class by path first and does not fall back, so
 * it cannot live under {@code /} beside the group resources.
 */
@Path("/groups/{groupId}/dashboard")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Dashboard")
public class GroupDashboardResource {

    private final DashboardService dashboards;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    GroupDashboardResource(DashboardService dashboards, GroupAccessService access, CurrentUser currentUser) {
        this.dashboards = dashboards;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "A trip's dashboard; admins also get the reconciliation and an overview")
    public GroupDashboardResponse group(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var d = dashboards.group(ctx);
        var g = ctx.group();
        BalanceService.Figures me = d.me();
        Admin admin = null;
        if (d.admin() != null) {
            var r = d.admin().reconciliation();
            var t = r.totals();
            ExportJob last = d.admin().lastExport();
            admin = new Admin(
                    new Reconciliation(
                            r.ok(),
                            r.ledgerSeq(),
                            m(t.totalExpenses()),
                            m(t.paidPersonally()),
                            m(t.totalShares()),
                            m(t.fundCollected()),
                            m(t.fundSpent()),
                            m(t.fundBalance()),
                            m(t.totalReceivable()),
                            m(t.totalPayable())),
                    d.admin().proposedExpenses(),
                    d.admin().proposedContributions(),
                    d.admin().paymentsInProgress(),
                    d.admin().paymentsDisputed(),
                    last == null
                            ? null
                            : new LastExport(
                                    last.id().toHexString(), last.status().name(), last.createdAt(), last.failure()));
        }
        return new GroupDashboardResponse(
                new GroupInfo(
                        g.id().toHexString(),
                        g.name(),
                        g.currency(),
                        String.valueOf(g.status()),
                        g.startDate(),
                        g.endDate(),
                        g.memberCount(),
                        g.ledgerSeq()),
                new Me(
                        ctx.memberId().toHexString(),
                        String.valueOf(ctx.member().role()),
                        ctx.isCustodian(),
                        m(me.paidPersonally()),
                        m(me.contributed()),
                        m(me.share()),
                        m(me.settled()),
                        m(me.net())),
                new Spending(
                        m(d.spending().total()),
                        d.spending().count(),
                        m(d.spending().myShare()),
                        m(d.spending().paidFromFund()),
                        d.spending().byCategory().stream()
                                .map(c -> new Category(c.category(), m(c.amount()), c.count()))
                                .toList()),
                new Fund(
                        d.fund().enabled(),
                        m(d.fund().balance()),
                        m(d.fund().collected()),
                        m(d.fund().spent()),
                        m(d.fund().expected()),
                        m(d.fund().myContributed()),
                        m(d.fund().myRemaining())),
                new Actions(
                        d.actions().expensesToConfirm(),
                        d.actions().contributionsToConfirm(),
                        d.actions().paymentsToConfirm(),
                        d.actions().paymentsToMake(),
                        m(d.actions().toPay()),
                        m(d.actions().toReceive())),
                new Settlement(
                        d.settlement().status(),
                        d.settlement().planVersion(),
                        d.settlement().complete()),
                admin);
    }
}
