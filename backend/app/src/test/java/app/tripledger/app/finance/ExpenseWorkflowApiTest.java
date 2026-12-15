package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.act;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.ledgerSize;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static app.tripledger.app.finance.FinanceTestSupport.paidBy;
import static app.tripledger.app.finance.FinanceTestSupport.postExpense;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import app.tripledger.app.support.TestUsers;
import app.tripledger.platform.audit.AuditLogDocument;
import app.tripledger.platform.mongo.Collections;
import com.mongodb.client.model.Filters;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ExpenseWorkflowApiTest {

    @Inject
    Collections collections;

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
        group = createFundGroup(yash, "Goa");
        yashId = myMemberId(yash, group);
        ankitId = join(yash, group, ankit);
        mayurId = join(yash, group, mayur);
    }

    @Test
    void proposalsWaitForThePayerAndDoNotTouchBalances() {
        // Ankit says Mayur paid ₹900 for dinner: only Mayur (or an admin) can confirm that.
        Map<String, Object> dinner = expense(ankit, group, mayurId, "900", "Dinner");
        String id = (String) dinner.get("id");
        assertThat(dinner.get("status")).isEqualTo("PROPOSED");
        assertThat(dinner.get("actions")).isEqualTo(List.of("REJECT", "CORRECT"));
        yash.req()
                .get(g(group) + "/expenses/" + id)
                .then()
                .body("awaiting.id", hasItem(mayurId))
                .body("actions", hasItem("CONFIRM"));
        assertThat(nets(yash, group).values()).allMatch(v -> v.signum() == 0);
        assertThat(ledgerSize(yash, group)).isZero();
        yash.req()
                .get(g(group) + "/pending")
                .then()
                .body("expenses.id", contains(id))
                .body("contributions.size()", equalTo(0));

        act(ankit, group, "expenses", id, "confirm", null).statusCode(403);

        act(mayur, group, "expenses", id, "confirm", null)
                .statusCode(200)
                .body("status", equalTo("CONFIRMED"))
                .body("confirmedBy.id", equalTo(mayurId));
        // A repeated tap is harmless: still one journal.
        act(mayur, group, "expenses", id, "confirm", null).statusCode(200).body("status", equalTo("CONFIRMED"));
        assertThat(ledgerSize(yash, group)).isEqualTo(1);

        Map<String, BigDecimal> net = nets(yash, group);
        assertThat(net.get(mayurId)).isEqualByComparingTo("600.00");
        assertThat(net.get(ankitId)).isEqualByComparingTo("-300.00");
        assertThat(net.get(yashId)).isEqualByComparingTo("-300.00");

        // Rejecting a confirmed expense is not possible: it must be reversed (admin) or corrected.
        act(mayur, group, "expenses", id, "reject", "oops").statusCode(409);
    }

    @Test
    void payerRecordingTheirOwnPaymentConfirmsIt() {
        Map<String, Object> taxi = expense(ankit, group, ankitId, "300", "Taxi");
        assertThat(taxi.get("status")).isEqualTo("CONFIRMED");
        assertThat(nets(yash, group).get(ankitId)).isEqualByComparingTo("200.00");
    }

    @Test
    void rejectingKeepsTheRecordAndPostsNothing() {
        String id = (String) expense(ankit, group, yashId, "450", "Snacks").get("id");
        act(yash, group, "expenses", id, "reject", "I did not pay for this")
                .statusCode(200)
                .body("status", equalTo("REJECTED"))
                .body("closeReason", equalTo("I did not pay for this"))
                .body("actions.size()", equalTo(0));
        act(yash, group, "expenses", id, "confirm", null).statusCode(409);
        assertThat(ledgerSize(yash, group)).isZero();
        yash.req()
                .get(g(group) + "/expenses?status=REJECTED")
                .then()
                .statusCode(200)
                .body("id", contains(id));
    }

    @Test
    void correctingAConfirmedExpenseReversesAndRepostsBothOnRecord() {
        String id = (String) expense(mayur, group, mayurId, "900", "Dinner").get("id");

        Map<String, Object> fix = expenseBody("1200", "Dinner (with dessert)", List.of(paidBy(mayurId)));
        Map<String, Object> corrected = mayur.req()
                .header("Idempotency-Key", FinanceTestSupport.key())
                .body(Map.of("expense", fix, "reason", "Forgot the dessert bill"))
                .post(g(group) + "/expenses/" + id + "/corrections")
                .then()
                .statusCode(201)
                .body("status", equalTo("CONFIRMED"))
                .body("amount", equalTo("1200.00"))
                .body("supersedesExpenseId", equalTo(id))
                .extract()
                .path("$");
        String newId = (String) corrected.get("id");

        yash.req()
                .get(g(group) + "/expenses/" + id)
                .then()
                .body("status", equalTo("SUPERSEDED"))
                .body("supersededByExpenseId", equalTo(newId))
                .body("closeReason", equalTo("Forgot the dessert bill"));
        Map<String, BigDecimal> net = nets(yash, group);
        assertThat(net.get(mayurId)).isEqualByComparingTo("800.00");
        assertThat(net.get(ankitId)).isEqualByComparingTo("-400.00");
        // original, its reversal, the corrected one
        assertThat(ledgerSize(yash, group)).isEqualTo(3);
        List<Map<String, Object>> ledger =
                yash.req().get(g(group) + "/ledger").then().extract().path("$");
        assertThat(ledger.get(1).get("type")).isEqualTo("REVERSAL");
        assertThat(ledger.get(1).get("reversesJournalId"))
                .isEqualTo(ledger.get(0).get("id"));

        // Someone who could not confirm the expense cannot correct it either.
        ankit.req()
                .body(Map.of("expense", expenseBody("10", "x", List.of(paidBy(mayurId))), "reason", "no"))
                .post(g(group) + "/expenses/" + newId + "/corrections")
                .then()
                .statusCode(403);
        // The superseded version is closed for good.
        mayur.req()
                .body(Map.of("expense", fix, "reason", "again"))
                .post(g(group) + "/expenses/" + id + "/corrections")
                .then()
                .statusCode(409);

        assertThat(auditActions()).contains("EXPENSE_CONFIRMED", "EXPENSE_CORRECTED");
    }

    @Test
    void onlyAdminsReverseAndMustSayWhy() {
        String id = (String) expense(ankit, group, ankitId, "600", "Fuel").get("id");
        act(ankit, group, "expenses", id, "reverse", "mistake").statusCode(403);
        act(yash, group, "expenses", id, "reverse", null).statusCode(400);
        act(yash, group, "expenses", id, "reverse", "Duplicate of the fuel entry")
                .statusCode(200)
                .body("status", equalTo("REVERSED"))
                .body("closedBy.id", equalTo(yashId));
        // A retried tap returns the same result and posts nothing more.
        act(yash, group, "expenses", id, "reverse", "again").statusCode(200).body("status", equalTo("REVERSED"));
        assertThat(nets(yash, group).values()).allMatch(v -> v.signum() == 0);
        assertThat(ledgerSize(yash, group)).isEqualTo(2);
        assertThat(auditActions()).contains("EXPENSE_CONFIRMED", "EXPENSE_REVERSED");
    }

    @Test
    void retriesNeverRecordTwice() {
        Map<String, Object> body = expenseBody("300", "Water", List.of(paidBy(ankitId)));
        String key = FinanceTestSupport.key();
        String first = ankit.req()
                .header("Idempotency-Key", key)
                .body(body)
                .post(g(group) + "/expenses")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        ankit.req()
                .header("Idempotency-Key", key)
                .body(body)
                .post(g(group) + "/expenses")
                .then()
                .statusCode(200)
                .body("id", equalTo(first));
        // Same clientRef without the header (e.g. after the app restarted): the same expense comes back.
        ankit.req().body(body).post(g(group) + "/expenses").then().body("id", equalTo(first));
        // Someone else cannot reuse it.
        mayur.req()
                .body(body)
                .post(g(group) + "/expenses")
                .then()
                .statusCode(409)
                .body("reason", equalTo("client-ref-used"));
        assertThat(ledgerSize(yash, group)).isEqualTo(1);
    }

    @Test
    void splitTypesAndValidation() {
        Map<String, Object> exact = expenseBody("1000", "Rafting", List.of(paidBy(yashId)));
        exact.put("splitType", "EXACT");
        exact.put("splitValues", Map.of(yashId, "500", ankitId, "300", mayurId, "200"));
        postExpense(yash, group, exact)
                .statusCode(201)
                .body("splits.find { it.member.id == '" + ankitId + "' }.amount", equalTo("300.00"));

        Map<String, Object> wrong = expenseBody("1000", "Rafting", List.of(paidBy(yashId)));
        wrong.put("splitType", "EXACT");
        wrong.put("splitValues", Map.of(yashId, "500", ankitId, "300"));
        postExpense(yash, group, wrong).statusCode(400);

        Map<String, Object> pct = expenseBody("100", "Tip", List.of(paidBy(yashId)));
        pct.put("splitType", "PERCENTAGE");
        pct.put("splitValues", Map.of(yashId, "50", ankitId, "25", mayurId, "25"));
        yash.req()
                .body(pct)
                .post(g(group) + "/expenses/preview")
                .then()
                .statusCode(200)
                .body("splits.amount", containsInAnyOrder("50.00", "25.00", "25.00"));

        Map<String, Object> some = expenseBody("100", "Ice cream", List.of(paidBy(yashId)));
        some.put("participantIds", List.of(yashId, ankitId));
        postExpense(yash, group, some).statusCode(201).body("splits.size()", equalTo(2));

        postExpense(yash, group, expenseBody("10.005", "Sub-paisa", List.of(paidBy(yashId))))
                .statusCode(400);
        postExpense(yash, group, expenseBody("-5", "Negative", List.of(paidBy(yashId))))
                .statusCode(400);
        postExpense(yash, group, expenseBody("abc", "Junk", List.of(paidBy(yashId))))
                .statusCode(400)
                .body("violations.field", hasItem("amount"));
        postExpense(yash, group, expenseBody("100", "Stranger", List.of(paidBy(new ObjectId().toHexString()))))
                .statusCode(400);
    }

    @Test
    void concurrentConfirmationsPostOnce() throws Exception {
        String id = (String) expense(ankit, group, yashId, "700", "Boat").get("id");
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return act(yash, group, "expenses", id, "confirm", null)
                        .extract()
                        .statusCode();
            }));
        }
        go.countDown();
        for (var c : calls) {
            assertThat(c.get()).isIn(200, 409);
        }
        assertThat(ledgerSize(yash, group)).isEqualTo(1);
        yash.req().get(g(group) + "/expenses/" + id).then().body("status", equalTo("CONFIRMED"));
        assertThat(nets(yash, group).get(yashId)).isBetween(new BigDecimal("466.66"), new BigDecimal("466.67"));
    }

    @Test
    void chatGetsATransactionMessageAndReadersStillWork() {
        expense(ankit, group, ankitId, "1500", "Hotel");
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    List<Map<String, Object>> msgs = yash.req()
                            .get(g(group) + "/messages")
                            .then()
                            .extract()
                            .path("messages.findAll { it.kind == 'SYSTEM_TRANSACTION' }");
                    assertThat(msgs).hasSize(1);
                    assertThat((String) msgs.get(0).get("text"))
                            .contains("₹1,500.00")
                            .contains("Hotel");
                });
        yash.req().get(g(group) + "/expenses?status=CONFIRMED,PROPOSED").then().body("size()", equalTo(1));
        yash.req().get(g(group) + "/expenses?status=NOPE").then().statusCode(400);
        yash.req().get(g(group) + "/expenses/not-an-id").then().statusCode(404);
        yash.req()
                .get(g(group) + "/expenses/" + new ObjectId().toHexString())
                .then()
                .statusCode(404);
        ankit.req()
                .get("/api/v1/finance/me")
                .then()
                .statusCode(200)
                .body("find { it.groupId == '" + group + "' }.net", equalTo("1000.00"))
                .body("find { it.groupId == '" + group + "' }.awaitingMe", not(equalTo(null)));
    }

    private List<String> auditActions() {
        return collections
                .of(AuditLogDocument.class)
                .find(Filters.eq("groupId", new ObjectId(group)))
                .map(d -> d.action)
                .into(new ArrayList<>());
    }
}
