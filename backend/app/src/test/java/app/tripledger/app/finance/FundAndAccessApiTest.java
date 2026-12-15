package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.act;
import static app.tripledger.app.finance.FinanceTestSupport.contribute;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.fund;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.ledgerSize;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.paidBy;
import static app.tripledger.app.finance.FinanceTestSupport.postExpense;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class FundAndAccessApiTest {

    TestUsers.Session yash;
    TestUsers.Session ankit;
    TestUsers.Session mayur;
    String group;
    String yashId;
    String ankitId;
    String mayurId;

    @BeforeEach
    void trip() {
        yash = TestUsers.register("Yash");
        ankit = TestUsers.register("Ankit");
        mayur = TestUsers.register("Mayur");
        group = createFundGroup(yash, "Manali");
        yashId = myMemberId(yash, group);
        ankitId = join(yash, group, ankit);
        mayurId = join(yash, group, mayur);
    }

    @Test
    void contributionsCountOnlyOnceTheFundHolderConfirms() {
        String id = contribute(ankit, group, null, "1000", "UPI", "UTR 4417 0021")
                .statusCode(201)
                .body("status", equalTo("PROPOSED"))
                .body("member.id", equalTo(ankitId))
                .body("awaiting.id", equalTo(List.of(yashId)))
                .extract()
                .path("id");
        yash.req()
                .get(g(group) + "/fund")
                .then()
                .body("balance", equalTo("0.00"))
                .body("pending", equalTo("1000.00"));

        act(ankit, group, "contributions", id, "confirm", null).statusCode(403);
        act(mayur, group, "contributions", id, "confirm", null).statusCode(403);
        act(yash, group, "contributions", id, "confirm", null)
                .statusCode(200)
                .body("status", equalTo("CONFIRMED"))
                .body("confirmedBy.id", equalTo(yashId));
        yash.req()
                .get(g(group) + "/fund")
                .then()
                .body("balance", equalTo("1000.00"))
                .body("pending", equalTo("0.00"));

        // One bank transfer cannot be claimed twice.
        contribute(mayur, group, null, "1000", "UPI", "UTR 4417 0021")
                .statusCode(409)
                .body("reason", equalTo("reference-used"));
        // Members cannot report money on someone else's behalf.
        contribute(mayur, group, ankitId, "500", "CASH", null).statusCode(403);

        String rejected = contribute(mayur, group, null, "800", "CASH", null)
                .statusCode(201)
                .extract()
                .path("id");
        act(yash, group, "contributions", rejected, "reject", "Not received")
                .statusCode(200)
                .body("status", equalTo("REJECTED"));
        yash.req().get(g(group) + "/contributions?memberId=" + mayurId).then().body("size()", equalTo(1));
    }

    @Test
    void theFundCanNeverGoNegative() {
        contribute(yash, group, ankitId, "1000", "CASH", null).statusCode(201).body("status", equalTo("CONFIRMED"));

        yash.req()
                .header("Idempotency-Key", FinanceTestSupport.key())
                .body(expenseBody("1500", "Paragliding", List.of(fund())))
                .post(g(group) + "/fund/expenses")
                .then()
                .statusCode(409)
                .body("reason", equalTo("fund-insufficient"))
                .body("fundBalance", equalTo("1000.00"));
        yash.req().get(g(group) + "/expenses").then().body("size()", equalTo(0));

        // Split the payment: ₹1,000 from the fund and ₹500 from Yash.
        Map<String, Object> split = expenseBody(
                "1500",
                "Paragliding",
                List.of(
                        Map.of("type", "FUND", "amount", "1000"),
                        Map.of("type", "MEMBER", "memberId", yashId, "amount", "500")));
        postExpense(yash, group, split).statusCode(201).body("status", equalTo("CONFIRMED"));
        yash.req()
                .get(g(group) + "/fund")
                .then()
                .body("balance", equalTo("0.00"))
                .body("spent", equalTo("1000.00"));

        // Taking back a contribution the fund has already spent is refused too.
        String contribution =
                yash.req().get(g(group) + "/contributions").then().extract().path("[0].id");
        act(yash, group, "contributions", contribution, "reverse", "Returned the cash")
                .statusCode(409)
                .body("reason", equalTo("fund-insufficient"));
        yash.req().get(g(group) + "/reconciliation").then().body("ok", equalTo(true));
    }

    @Test
    void outsidersSeeNothing() {
        var stranger = TestUsers.register("Stranger");
        String e = (String) expense(yash, group, yashId, "300", "Chai").get("id");
        for (String path : List.of(
                "/expenses",
                "/expenses/" + e,
                "/balances",
                "/balances/me",
                "/fund",
                "/fund/transactions",
                "/contributions",
                "/ledger",
                "/reconciliation",
                "/pending")) {
            stranger.req().get(g(group) + path).then().statusCode(404);
        }
        postExpense(stranger, group, expenseBody("10", "x", List.of(paidBy(yashId))))
                .statusCode(404);
        act(stranger, group, "expenses", e, "confirm", null).statusCode(404);
        contribute(stranger, group, null, "10", "CASH", null).statusCode(404);
        // An expense id from another group is not found either.
        String other = createFundGroup(stranger, "Elsewhere");
        stranger.req().get(g(other) + "/expenses/" + e).then().statusCode(404);
    }

    @Test
    void membersSeeTheirOwnBalanceUnlessTheGroupSharesAll() {
        expense(yash, group, yashId, "300", "Chai");
        ankit.req()
                .get(g(group) + "/balances")
                .then()
                .statusCode(200)
                .body("complete", equalTo(false))
                .body("members.size()", equalTo(1))
                .body("members[0].member.id", equalTo(ankitId))
                .body("members[0].net", equalTo("-100.00"))
                .body("totals.totalExpenses", equalTo("300.00"));
        ankit.req().get(g(group) + "/balances/me").then().body("net", equalTo("-100.00"));
        ankit.req().get(g(group) + "/ledger").then().statusCode(403);
        ankit.req().get(g(group) + "/reconciliation").then().statusCode(403);

        yash.req()
                .body(Map.of("membersSeeAllBalances", true))
                .patch(g(group))
                .then()
                .statusCode(200);
        ankit.req()
                .get(g(group) + "/balances")
                .then()
                .body("complete", equalTo(true))
                .body("members.size()", equalTo(3));
    }

    @Test
    void membersWithABalanceCannotLeaveAndCurrencyLocks() {
        yash.req().body(Map.of("currency", "USD")).patch(g(group)).then().statusCode(200);
        yash.req().body(Map.of("currency", "INR")).patch(g(group)).then().statusCode(200);

        expense(yash, group, yashId, "300", "Chai");
        yash.req().body(Map.of("currency", "USD")).patch(g(group)).then().statusCode(409);

        yash.req().delete(g(group) + "/members/" + ankitId).then().statusCode(409);
        ankit.req().delete(g(group) + "/members/" + ankitId).then().statusCode(409);

        // Once square, they may go.
        Map<String, Object> back = expenseBody("200", "Chai back", List.of(paidBy(ankitId)));
        back.put("participantIds", List.of(yashId, ankitId));
        postExpense(ankit, group, back).statusCode(201);
        // Ankit: −100 (his share of the chai) +200 (paid) −100 (his share) = 0
        ankit.req().get(g(group) + "/balances/me").then().body("net", equalTo("0.00"));
        ankit.req().delete(g(group) + "/members/" + ankitId).then().statusCode(204);
    }

    @Test
    void archivedGroupsAreReadOnly() {
        String e = (String) expense(ankit, group, yashId, "300", "Chai").get("id");
        yash.req()
                .body(Map.of("status", "ARCHIVED"))
                .post(g(group) + "/status")
                .then()
                .statusCode(200);

        postExpense(yash, group, expenseBody("10", "late", List.of(paidBy(yashId))))
                .statusCode(409)
                .body("reason", equalTo("group-closed"));
        act(yash, group, "expenses", e, "confirm", null).statusCode(409);
        contribute(yash, group, null, "10", "CASH", null).statusCode(409);
        yash.req().get(g(group) + "/expenses/" + e).then().statusCode(200).body("actions.size()", equalTo(0));
        yash.req().get(g(group) + "/balances").then().statusCode(200);
        assertThat(ledgerSize(yash, group)).isZero();
    }

    @Test
    void groupsWithoutAFundRefuseFundMoney() {
        String plain = yash.req()
                .body(Map.of("name", "No fund", "currency", "INR"))
                .post(FinanceTestSupport.GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        contribute(yash, plain, null, "100", "CASH", null).statusCode(409);
        postExpense(yash, plain, expenseBody("100", "x", List.of(fund()))).statusCode(400);
        yash.req().get(g(plain) + "/fund").then().statusCode(200).body("enabled", equalTo(false));
    }
}
