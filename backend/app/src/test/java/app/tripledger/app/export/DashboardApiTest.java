package app.tripledger.app.export;

import static app.tripledger.app.finance.FinanceTestSupport.contribute;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.fund;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static app.tripledger.app.finance.FinanceTestSupport.postExpense;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Phase 9: the home dashboard, the group dashboard with the admin overview, and the audit log. */
@QuarkusTest
class DashboardApiTest {

    TestUsers.Session yash;
    TestUsers.Session ankit;
    TestUsers.Session mayur;
    String group;
    String yashId;
    String ankitId;
    String mayurId;

    /**
     * Ankit paid ₹900 of food for three; Yash put ₹1000 into the fund and it paid a ₹600 boat ride (other);
     * Mayur says he paid ₹500 into the fund, which waits for the admin.
     */
    @BeforeEach
    void trip() {
        yash = TestUsers.register("Yash");
        ankit = TestUsers.register("Ankit");
        mayur = TestUsers.register("Mayur");
        group = createFundGroup(yash, "Hampi");
        yashId = myMemberId(yash, group);
        ankitId = join(yash, group, ankit);
        mayurId = join(yash, group, mayur);
        expense(yash, group, ankitId, "900", "Thali");
        contribute(yash, group, yashId, "1000", "CASH", null).statusCode(201);
        var boat = expenseBody("600", "Coracle ride", List.of(fund()));
        boat.put("category", "ACTIVITY");
        postExpense(yash, group, boat).statusCode(201);
        contribute(mayur, group, mayurId, "500", "UPI", "412345678901").statusCode(201);
    }

    @Test
    void groupDashboardShowsMyPositionSpendingFundAndWhatWaits() {
        Map<String, BigDecimal> nets = nets(yash, group);

        mayur.req()
                .get(g(group) + "/dashboard")
                .then()
                .statusCode(200)
                .body("group.name", equalTo("Hampi"))
                .body("group.memberCount", equalTo(3))
                .body("me.memberId", equalTo(mayurId))
                .body("me.role", equalTo("MEMBER"))
                .body("me.share", equalTo("500.00")) // 300 thali + 200 boat
                .body("me.net", equalTo(nets.get(mayurId).setScale(2).toPlainString()))
                .body("spending.total", equalTo("1500.00"))
                .body("spending.count", equalTo(2))
                .body("spending.myShare", equalTo("500.00"))
                .body("spending.paidFromFund", equalTo("600.00"))
                .body("spending.byCategory.category", equalTo(List.of("FOOD", "ACTIVITY")))
                .body("spending.byCategory.amount", equalTo(List.of("900.00", "600.00")))
                .body("fund.enabled", equalTo(true))
                .body("fund.collected", equalTo("1000.00"))
                .body("fund.spent", equalTo("600.00"))
                .body("fund.balance", equalTo("400.00"))
                .body("fund.myContributed", equalTo("0.00"))
                .body("actions.contributionsToConfirm", equalTo(0))
                .body("actions.paymentsToMake", greaterThanOrEqualTo(1))
                .body("settlement.complete", equalTo(false))
                .body("admin", nullValue()); // members do not see the admin overview

        yash.req()
                .get(g(group) + "/dashboard")
                .then()
                .statusCode(200)
                .body("me.role", equalTo("ADMIN"))
                .body("me.custodian", equalTo(true))
                .body("me.contributed", equalTo("1000.00"))
                .body("fund.myContributed", equalTo("1000.00"))
                .body("actions.contributionsToConfirm", equalTo(1))
                .body("admin.reconciliation.ok", equalTo(true))
                .body("admin.reconciliation.totalExpenses", equalTo("1500.00"))
                .body("admin.reconciliation.fundBalance", equalTo("400.00"))
                .body("admin.proposedContributions", equalTo(1))
                .body("admin.proposedExpenses", equalTo(0))
                .body("admin.paymentsInProgress", equalTo(0))
                .body("admin.lastExport", nullValue());

        // What the dashboard says I must pay equals what the ledger says I owe.
        String toPay = mayur.req().get(g(group) + "/dashboard").then().extract().path("actions.toPay");
        assertThat(new BigDecimal(toPay)).isEqualByComparingTo(nets.get(mayurId).negate());

        TestUsers.register("Stranger").req().get(g(group) + "/dashboard").then().statusCode(404);
    }

    @Test
    void homeAddsUpEveryGroupAndCountsWhatWaitsForMe() {
        String other = createFundGroup(yash, "Gokarna");
        join(yash, other, ankit);
        expense(yash, other, myMemberId(yash, other), "400", "Fish curry"); // Yash is owed 200

        Map<String, BigDecimal> hampi = nets(yash, group);
        BigDecimal yashHampi = hampi.get(yashId);
        BigDecimal yashGokarna = nets(yash, other).get(myMemberId(yash, other));

        var home = yash.req()
                .get("/api/v1/dashboard")
                .then()
                .statusCode(200)
                .body("groups", hasSize(2))
                .body("groups.currency", everyItem(equalTo("INR")))
                .body("totals", hasSize(1))
                .body("unread", notNullValue())
                .extract();
        List<Map<String, Object>> groups = home.path("groups");
        Map<String, Object> h = groups.stream()
                .filter(x -> group.equals(x.get("groupId")))
                .findFirst()
                .orElseThrow();
        assertThat(new BigDecimal((String) h.get("net"))).isEqualByComparingTo(yashHampi);
        assertThat(h.get("role")).isEqualTo("ADMIN");
        assertThat((Integer) h.get("toConfirm")).isEqualTo(1); // Mayur's contribution
        assertThat((Integer) home.path("pendingActions")).isGreaterThanOrEqualTo(1);

        BigDecimal receive = BigDecimal.ZERO;
        BigDecimal pay = BigDecimal.ZERO;
        for (BigDecimal n : List.of(yashHampi, yashGokarna)) {
            if (n.signum() > 0) {
                receive = receive.add(n);
            } else {
                pay = pay.add(n.negate());
            }
        }
        assertThat(new BigDecimal(home.<String>path("totals[0].toReceive"))).isEqualByComparingTo(receive);
        assertThat(new BigDecimal(home.<String>path("totals[0].toPay"))).isEqualByComparingTo(pay);

        // Mayur is in one group and has nothing to confirm.
        mayur.req()
                .get("/api/v1/dashboard")
                .then()
                .body("groups", hasSize(1))
                .body("groups[0].toConfirm", equalTo(0))
                .body(
                        "totals[0].toPay",
                        equalTo(nets(yash, group)
                                .get(mayurId)
                                .negate()
                                .setScale(2)
                                .toPlainString()));
    }

    @Test
    void auditLogIsForAdminsNewestFirstAndPaged() {
        mayur.req().get(g(group) + "/audit-logs").then().statusCode(403);
        TestUsers.register("Stranger")
                .req()
                .get(g(group) + "/audit-logs")
                .then()
                .statusCode(404);

        List<Map<String, Object>> all = yash.req()
                .get(g(group) + "/audit-logs?limit=200")
                .then()
                .statusCode(200)
                .body("nextBefore", nullValue())
                .extract()
                .path("items");
        assertThat(all).hasSizeGreaterThanOrEqualTo(4);
        assertThat(all.stream().map(i -> (String) i.get("action")))
                .contains("EXPENSE_CONFIRMED", "CONTRIBUTION_CONFIRMED");
        List<String> at = all.stream().map(i -> (String) i.get("at")).toList();
        assertThat(at).isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // Two at a time, until the end.
        var first = yash.req()
                .get(g(group) + "/audit-logs?limit=2")
                .then()
                .body("items", hasSize(2))
                .extract();
        String before = first.path("nextBefore");
        assertThat(before).isNotNull();
        List<String> next = yash.req()
                .get(g(group) + "/audit-logs?limit=2&before=" + before)
                .then()
                .statusCode(200)
                .extract()
                .path("items.id");
        assertThat(next)
                .containsExactlyElementsOf(all.subList(2, Math.min(4, all.size())).stream()
                        .map(i -> (String) i.get("id"))
                        .toList());
        yash.req().get(g(group) + "/audit-logs?limit=0").then().statusCode(200).body("items", hasSize(1));
        yash.req().get(g(group) + "/audit-logs?before=nope").then().statusCode(400);
    }
}
