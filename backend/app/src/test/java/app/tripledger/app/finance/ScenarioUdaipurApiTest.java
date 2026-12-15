package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.addPlaceholders;
import static app.tripledger.app.finance.FinanceTestSupport.contribute;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.fund;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.key;
import static app.tripledger.app.finance.FinanceTestSupport.ledgerSize;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static app.tripledger.app.finance.FinanceTestSupport.shareAmounts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ARCHITECTURE §4.8, Scenarios B–E, through the API exactly as the app would send them. */
@QuarkusTest
class ScenarioUdaipurApiTest {

    private static final List<String> CONTRIBUTORS =
            List.of("Ankit", "Mayur", "Bhargav", "Kishan", "Dhruv", "Dhaval", "Smit", "Urvil", "Parth");

    @Test
    void scenariosBToE() {
        var yash = TestUsers.register("Yash");
        String group = createFundGroup(yash, "Udaipur");
        String yashId = myMemberId(yash, group);
        Map<String, String> ids = addPlaceholders(
                yash,
                group,
                "Ankit",
                "Kedar",
                "Mayur",
                "Bhargav",
                "Kishan",
                "Dhruv",
                "Dhaval",
                "Smit",
                "Urvil",
                "Parth",
                "Harsh",
                "Ravi bhai",
                "Pruthvi");
        assertThat(ids).hasSize(13);

        // B: Kedar pays the ₹5,000 villa advance, split equally between all 14. The admin records it: confirmed.
        Map<String, Object> villa = expense(yash, group, ids.get("Kedar"), "5000", "Villa advance");
        assertThat(villa.get("status")).isEqualTo("CONFIRMED");
        assertThat(shareMultiset(villa)).isEqualTo(multiset("357.14", 10, "357.15", 4));

        // C: ten members give ₹1,000 each to Yash, the fund holder; D: Pruthvi too.
        contribute(yash, group, null, "1000", "CASH", null).statusCode(201).body("status", equalTo("CONFIRMED"));
        for (String name : CONTRIBUTORS) {
            contribute(yash, group, ids.get(name), "1000", "UPI", null)
                    .statusCode(201)
                    .body("status", equalTo("CONFIRMED"));
        }
        contribute(yash, group, ids.get("Pruthvi"), "1000", "UPI", null).statusCode(201);
        yash.req().get(g(group) + "/fund").then().statusCode(200).body("collected", equalTo("11000.00"));

        // E: ₹800 breakfast paid from the fund, equal split.
        Map<String, Object> breakfast = yash.req()
                .header("Idempotency-Key", key())
                .body(expenseBody("800", "Breakfast", List.of(fund())))
                .post(g(group) + "/fund/expenses")
                .then()
                .statusCode(201)
                .body("status", equalTo("CONFIRMED"))
                .body("fundingSources[0].type", equalTo("FUND"))
                .extract()
                .path("$");
        assertThat(shareMultiset(breakfast)).isEqualTo(multiset("57.14", 10, "57.15", 4));

        // Balances: Σ net = fund balance = 10,200.00; each member's net = paid + contributed − share.
        Map<String, BigDecimal> net = nets(yash, group);
        assertThat(net).hasSize(14);
        assertThat(net.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("10200.00");
        List<Map<String, Object>> rows =
                yash.req().get(g(group) + "/balances").then().extract().path("members");
        for (Map<String, Object> r : rows) {
            BigDecimal expected = dec(r.get("paidPersonally"))
                    .add(dec(r.get("contributed")))
                    .subtract(dec(r.get("share")))
                    .subtract(dec(r.get("settled")));
            assertThat(dec(r.get("net"))).isEqualByComparingTo(expected);
            // Every share is 357.14/.15 + 57.14/.15.
            assertThat(dec(r.get("share"))).isBetween(new BigDecimal("414.28"), new BigDecimal("414.30"));
        }
        BigDecimal kedarShare = new BigDecimal("5000").subtract(net.get(ids.get("Kedar")));
        assertThat(kedarShare).isBetween(new BigDecimal("414.28"), new BigDecimal("414.30"));
        assertThat(net.get(ids.get("Harsh"))).isBetween(new BigDecimal("-414.30"), new BigDecimal("-414.28"));
        assertThat(net.get(ids.get("Ravi bhai"))).isBetween(new BigDecimal("-414.30"), new BigDecimal("-414.28"));
        assertThat(net.get(yashId)).isBetween(new BigDecimal("585.70"), new BigDecimal("585.72"));

        BigDecimal payable =
                net.get(ids.get("Harsh")).add(net.get(ids.get("Ravi bhai"))).negate();
        yash.req()
                .get(g(group) + "/balances")
                .then()
                .body("complete", equalTo(true))
                .body("fundBalance", equalTo("10200.00"))
                .body("totals.totalExpenses", equalTo("5800.00"))
                .body("totals.fundCollected", equalTo("11000.00"))
                .body("totals.fundSpent", equalTo("800.00"))
                .body("totals.totalPayable", equalTo(payable.toPlainString()))
                .body(
                        "totals.totalReceivable",
                        equalTo(payable.add(new BigDecimal("10200.00")).toPlainString()))
                .body("totals.ok", equalTo(true));

        yash.req()
                .get(g(group) + "/fund")
                .then()
                .body("collected", equalTo("11000.00"))
                .body("spent", equalTo("800.00"))
                .body("balance", equalTo("10200.00"))
                .body("perMember.find { it.member.displayName == 'Harsh' }.remaining", equalTo("1000.00"))
                .body("perMember.find { it.member.displayName == 'Ankit' }.remaining", equalTo("0.00"));

        List<Map<String, Object>> statement = yash.req()
                .get(g(group) + "/fund/transactions")
                .then()
                .statusCode(200)
                .extract()
                .path("$");
        assertThat(statement).hasSize(12);
        assertThat(statement.get(statement.size() - 1).get("balanceAfter")).isEqualTo("10200.00");
        assertThat(statement.get(statement.size() - 1).get("amount")).isEqualTo("-800.00");

        yash.req()
                .get(g(group) + "/reconciliation")
                .then()
                .statusCode(200)
                .body("ok", equalTo(true))
                .body("projectionMatches", equalTo(true))
                .body("registerExpenses", equalTo("5800.00"))
                .body("registerContributions", equalTo("11000.00"))
                .body("projectedFund", equalTo("10200.00"))
                .body("ledgerSeq", equalTo(13));
        assertThat(ledgerSize(yash, group)).isEqualTo(13);
    }

    private static Map<BigDecimal, Long> shareMultiset(Map<String, Object> expense) {
        return shareAmounts(expense).stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        b -> b, java.util.TreeMap::new, java.util.stream.Collectors.counting()));
    }

    private static Map<BigDecimal, Long> multiset(String a, int na, String b, int nb) {
        var m = new java.util.TreeMap<BigDecimal, Long>();
        m.put(new BigDecimal(a), (long) na);
        m.put(new BigDecimal(b), (long) nb);
        return Collections.unmodifiableMap(m);
    }

    private static BigDecimal dec(Object o) {
        return new BigDecimal((String) o);
    }
}
