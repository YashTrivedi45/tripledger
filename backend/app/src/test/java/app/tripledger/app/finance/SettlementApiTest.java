package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.addPlaceholders;
import static app.tripledger.app.finance.FinanceTestSupport.contribute;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.fund;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.key;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Phase 7: settlement plans and manual settlement payments, through the API. */
@QuarkusTest
class SettlementApiTest {

    private static final List<String> CONTRIBUTORS =
            List.of("Ankit", "Mayur", "Bhargav", "Kishan", "Dhruv", "Dhaval", "Smit", "Urvil", "Parth", "Pruthvi");

    /** Scenario F: the Udaipur trip settles to zero, every plan version reproducible from the ledger. */
    @Test
    void scenarioFSettlesEveryoneToZero() {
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
        expense(yash, group, ids.get("Kedar"), "5000", "Villa advance");
        contribute(yash, group, null, "1000", "CASH", null).statusCode(201);
        for (String name : CONTRIBUTORS) {
            contribute(yash, group, ids.get(name), "1000", "UPI", null).statusCode(201);
        }
        yash.req()
                .header("Idempotency-Key", key())
                .body(expenseBody("800", "Breakfast", List.of(fund())))
                .post(g(group) + "/fund/expenses")
                .then()
                .statusCode(201);

        Map<String, Object> plan = current(yash, group)
                .body("planVersion", equalTo(1))
                .body("status", equalTo("PROVISIONAL"))
                .body("algorithm", equalTo("GREEDY_FUND_FIRST_V1"))
                .body("fundBalance", equalTo("10200.00"))
                .body("custodian.id", equalTo(yashId))
                .body("seesEverything", equalTo(true))
                .body("steps[0].kind", equalTo("RETAIN"))
                .body("steps[0].to.id", equalTo(yashId))
                .body("steps[0].from", nullValue())
                .extract()
                .path("$");
        List<Map<String, Object>> steps = steps(plan);
        // Fund money (kept + paid out) is the whole fund; members pay members only what Harsh and Ravi bhai owe.
        assertThat(sum(steps, "RETAIN").add(sum(steps, "FUND_PAYOUT"))).isEqualByComparingTo("10200.00");
        Map<String, BigDecimal> before = nets(yash, group);
        BigDecimal owed = before.get(ids.get("Harsh"))
                .add(before.get(ids.get("Ravi bhai")))
                .negate();
        assertThat(sum(steps, "TRANSFER")).isEqualByComparingTo(owed);
        assertThat(steps)
                .allMatch(s -> !"TRANSFER".equals(s.get("kind"))
                        || List.of(ids.get("Harsh"), ids.get("Ravi bhai")).contains(ref(s, "from")));
        assertThat(steps.size()).isLessThanOrEqualTo(before.size()); // at most one step per non-zero balance
        // Asking again changes nothing: same version.
        current(yash, group).body("id", equalTo(plan.get("id"))).body("planVersion", equalTo(1));
        check(yash, group, (String) plan.get("id"));

        yash.req()
                .post(g(group) + "/settlements/" + plan.get("id") + "/publish")
                .then()
                .statusCode(200)
                .body("status", equalTo("PUBLISHED"));

        // The admin records every step for the placeholder members; an admin's record counts at once.
        int payments = 0;
        for (int round = 0; round < 40; round++) {
            Map<String, Object> p = current(yash, group).extract().path("$");
            if (Boolean.TRUE.equals(p.get("complete"))) {
                break;
            }
            Map<String, Object> step = steps(p).get(0);
            record(yash, group, (String) p.get("id"), (String) step.get("id"), (String) step.get("amount"))
                    .statusCode(201)
                    .body("status", equalTo("CONFIRMED"))
                    .body("kind", equalTo(step.get("kind")));
            payments++;
        }
        assertThat(payments).isEqualTo(steps.size());

        Map<String, Object> done = current(yash, group)
                .body("complete", equalTo(true))
                .body("status", equalTo("COMPLETED"))
                .body("steps", hasSize(0))
                .body("fundBalance", equalTo("0.00"))
                .extract()
                .path("$");
        assertThat(nets(yash, group).values()).allMatch(v -> v.signum() == 0);
        yash.req().get(g(group) + "/reconciliation").then().body("ok", equalTo(true));
        yash.req().get(g(group) + "/fund").then().body("balance", equalTo("0.00"));
        List<Map<String, Object>> history = yash.req()
                .get(g(group) + "/settlements")
                .then()
                .statusCode(200)
                .extract()
                .path("$");
        assertThat(history).hasSize(payments + 1);
        assertThat(history.get(0).get("id")).isEqualTo(done.get("id"));
        assertThat(history.stream().filter(h -> "SUPERSEDED".equals(h.get("status"))))
                .hasSize(payments);
        for (Map<String, Object> h : history) {
            check(yash, group, (String) h.get("id"));
        }
        // Each confirmed payment is audited and was announced in the chat.
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<String> chat = yash.req()
                            .get(g(group) + "/messages?limit=100")
                            .then()
                            .statusCode(200)
                            .extract()
                            .path("messages.findAll { it.kind == 'SYSTEM_TRANSACTION' }.text");
                    assertThat(chat).anyMatch(t -> t.contains("shared the settlement plan"));
                    assertThat(chat).anyMatch(t -> t.contains("Yash kept ₹"));
                });
    }

    @Test
    void partialPaymentsAreReservedUntilTheReceiverConfirms() {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        var mayur = TestUsers.register("Mayur");
        String group = createFundGroup(yash, "Manali");
        String yashId = myMemberId(yash, group);
        String ankitId = join(yash, group, ankit);
        String mayurId = join(yash, group, mayur);
        expense(yash, group, ankitId, "900", "Cab");

        Map<String, Object> v1 = current(yash, group).extract().path("$");
        assertThat(steps(v1)).hasSize(2);
        // Q11: Mayur sees only his own step and balance.
        Map<String, Object> mine = current(mayur, group)
                .body("seesEverything", equalTo(false))
                .body("steps", hasSize(1))
                .body("steps[0].from.id", equalTo(mayurId))
                .body("steps[0].to.id", equalTo(ankitId))
                .body("steps[0].amount", equalTo("300.00"))
                .body("steps[0].mine", equalTo(true))
                .body("balances", hasSize(1))
                .body("balances[0].member.id", equalTo(mayurId))
                .body("totals.payable", equalTo("600.00"))
                .extract()
                .path("$");
        String stepId = (String) steps(mine).get(0).get("id");
        mayur.req().get(g(group) + "/settlements").then().statusCode(403);

        // Mayur pays ₹100 of his ₹300: reserved, not in the ledger yet.
        String partial = record(mayur, group, (String) mine.get("id"), stepId, "100")
                .statusCode(201)
                .body("status", equalTo("CLAIMED"))
                .body("canConfirm", equalTo(false))
                .body("canCancel", equalTo(true))
                .extract()
                .path("id");
        assertThat(nets(yash, group).get(mayurId)).isEqualByComparingTo("-300.00");
        Map<String, Object> v2 = current(mayur, group)
                .body("planVersion", equalTo(2))
                .body("steps[0].amount", equalTo("200.00"))
                .body("reserved", hasSize(1))
                .body("balances[0].ledgerNet", equalTo("-300.00"))
                .body("balances[0].outstanding", equalTo("-200.00"))
                .extract()
                .path("$");
        check(yash, group, (String) v1.get("id"));
        check(yash, group, (String) v2.get("id"));

        // The old plan is refused; more than what is left is refused.
        record(mayur, group, (String) v1.get("id"), stepId, "50")
                .statusCode(409)
                .body("reason", equalTo("plan-changed"));
        record(mayur, group, (String) v2.get("id"), (String) steps(v2).get(0).get("id"), "250")
                .statusCode(400)
                .body("reason", equalTo("more-than-due"));
        // Yash's step is not Mayur's to record.
        String yashStep = steps(current(yash, group).extract().path("$")).stream()
                .filter(s -> yashId.equals(ref(s, "from")))
                .map(s -> (String) s.get("id"))
                .findFirst()
                .orElseThrow();
        record(mayur, group, (String) v2.get("id"), yashStep, "10").statusCode(403);

        // Only the receiver (or an admin) confirms; the payer saying so is not enough.
        pay(mayur, group, partial, "confirm").statusCode(403);
        ankit.req()
                .get(g(group) + "/payments")
                .then()
                .body("size()", equalTo(1))
                .body("[0].canConfirm", equalTo(true));
        pay(ankit, group, partial, "confirm")
                .statusCode(200)
                .body("status", equalTo("CONFIRMED"))
                .body("confirmedBy.id", equalTo(ankitId));
        pay(ankit, group, partial, "confirm").statusCode(200); // repeat is harmless
        pay(mayur, group, partial, "cancel").statusCode(409).body("reason", equalTo("payment-confirmed"));
        assertThat(nets(yash, group).get(mayurId)).isEqualByComparingTo("-200.00");
        assertThat(nets(yash, group).get(ankitId)).isEqualByComparingTo("500.00");

        // Recorded and withdrawn: the plan goes back to ₹200 due.
        Map<String, Object> v = current(mayur, group).extract().path("$");
        String withdrawn = record(
                        mayur,
                        group,
                        (String) v.get("id"),
                        (String) steps(v).get(0).get("id"),
                        "200")
                .statusCode(201)
                .extract()
                .path("id");
        current(mayur, group).body("steps", hasSize(0)).body("reserved", hasSize(1));
        pay(mayur, group, withdrawn, "cancel").statusCode(200).body("status", equalTo("CANCELLED"));
        pay(ankit, group, withdrawn, "confirm").statusCode(409).body("reason", equalTo("payment-cancelled"));
        current(mayur, group).body("steps[0].amount", equalTo("200.00")).body("reserved", hasSize(0));

        // The receiver recording it counts at once.
        Map<String, Object> forAnkit = current(ankit, group).extract().path("$");
        Map<String, Object> fromYash = steps(forAnkit).stream()
                .filter(s -> yashId.equals(ref(s, "from")))
                .findFirst()
                .orElseThrow();
        record(ankit, group, (String) forAnkit.get("id"), (String) fromYash.get("id"), "300.00")
                .statusCode(201)
                .body("status", equalTo("CONFIRMED"));
        assertThat(nets(yash, group).get(yashId)).isEqualByComparingTo("0.00");

        // Mayur sees his own payments only; Yash (admin) sees all three.
        mayur.req().get(g(group) + "/payments").then().body("size()", equalTo(2));
        yash.req().get(g(group) + "/payments").then().body("size()", equalTo(3));
        yash.req().get(g(group) + "/payments?status=CONFIRMED").then().body("size()", equalTo(2));
        yash.req().get(g(group) + "/reconciliation").then().body("ok", equalTo(true));

        // Outsiders see nothing.
        var stranger = TestUsers.register("Stranger");
        for (String path :
                List.of("/settlements/current", "/settlements/" + v1.get("id"), "/payments", "/payments/" + partial)) {
            stranger.req().get(g(group) + path).then().statusCode(404);
        }
        pay(stranger, group, partial, "confirm").statusCode(404);
    }

    @Test
    void twoPeopleCannotBothPayTheSameStep() throws Exception {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        var mayur = TestUsers.register("Mayur");
        String group = createFundGroup(yash, "Goa");
        String ankitId = join(yash, group, ankit);
        String mayurId = join(yash, group, mayur);
        expense(yash, group, ankitId, "900", "Cab");
        Map<String, Object> plan = current(yash, group).extract().path("$");
        String step = steps(plan).stream()
                .filter(s -> mayurId.equals(ref(s, "from")))
                .map(s -> (String) s.get("id"))
                .findFirst()
                .orElseThrow();

        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (var who : List.of(mayur, ankit, mayur, ankit)) {
                results.add(pool.submit(() -> record(who, group, (String) plan.get("id"), step, "300")
                        .extract()
                        .statusCode()));
            }
            List<Integer> codes = new java.util.ArrayList<>();
            for (var f : results) {
                codes.add(f.get());
            }
            assertThat(codes).containsOnly(201, 409);
            assertThat(codes.stream().filter(c -> c == 201)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        BigDecimal paidOrClaimed = yash
                .req()
                .get(g(group) + "/payments")
                .then()
                .extract()
                .<List<String>>path("findAll { it.status != 'CANCELLED' }.amount")
                .stream()
                .map(BigDecimal::new)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(paidOrClaimed).isEqualByComparingTo("300.00");
    }

    // ---- helpers -------------------------------------------------------------------------------------------------

    private static ValidatableResponse current(TestUsers.Session s, String group) {
        return s.req().get(g(group) + "/settlements/current").then().statusCode(200);
    }

    private static void check(TestUsers.Session admin, String group, String settlementId) {
        admin.req()
                .get(g(group) + "/settlements/" + settlementId + "/check")
                .then()
                .statusCode(200)
                .body("reproducible", equalTo(true));
    }

    private static ValidatableResponse record(
            TestUsers.Session s, String group, String settlementId, String stepId, String amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settlementId", settlementId);
        body.put("stepId", stepId);
        body.put("amount", amount);
        return s.req()
                .header("Idempotency-Key", key())
                .body(body)
                .post(g(group) + "/payments")
                .then();
    }

    private static ValidatableResponse pay(TestUsers.Session s, String group, String paymentId, String action) {
        return s.req()
                .body(Map.of())
                .post(g(group) + "/payments/" + paymentId + "/" + action)
                .then();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> steps(Map<String, Object> plan) {
        return (List<Map<String, Object>>) plan.get("steps");
    }

    @SuppressWarnings("unchecked")
    private static String ref(Map<String, Object> step, String field) {
        Object m = step.get(field);
        return m == null ? null : (String) ((Map<String, Object>) m).get("id");
    }

    private static BigDecimal sum(List<Map<String, Object>> steps, String kind) {
        return steps.stream()
                .filter(s -> kind.equals(s.get("kind")))
                .map(s -> new BigDecimal((String) s.get("amount")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
