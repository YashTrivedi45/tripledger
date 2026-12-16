package app.tripledger.app.ops;

import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;

import app.tripledger.app.support.TestUsers;
import app.tripledger.finance.application.LedgerIntegrityCheck;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

/** Phase 10: request ids, business metrics, health and the nightly ledger check. */
@QuarkusTest
class OperationsApiTest {

    @Inject
    LedgerIntegrityCheck integrity;

    @Inject
    MongoClient mongo;

    @ConfigProperty(name = "quarkus.mongodb.database")
    String database;

    @Test
    void everyResponseCarriesARequestIdThatAlsoLandsInTheAuditLog() {
        TestUsers.Session yash = TestUsers.register("Yash");
        // Generated when none is sent.
        yash.req().get("/api/v1/me").then().statusCode(200).header("X-Request-Id", matchesPattern("[0-9a-f-]{36}"));
        // A caller's id is kept; a hostile one is replaced.
        yash.req()
                .header("X-Request-Id", "app-trace-12345678")
                .get("/api/v1/me")
                .then()
                .header("X-Request-Id", "app-trace-12345678");
        yash.req()
                .header("X-Request-Id", "bad id\nInjected: yes")
                .get("/api/v1/me")
                .then()
                .header("X-Request-Id", matchesPattern("[0-9a-f-]{36}"));

        String group = createFundGroup(yash, "Coorg");
        String ankitId = join(yash, group, TestUsers.register("Ankit"));
        String rid = "expense-trace-0001";
        yash.req()
                .header("X-Request-Id", rid)
                .header("Idempotency-Key", app.tripledger.app.finance.FinanceTestSupport.key())
                .body(app.tripledger.app.finance.FinanceTestSupport.expenseBody(
                        "600", "Jeep", List.of(app.tripledger.app.finance.FinanceTestSupport.paidBy(ankitId))))
                .post(g(group) + "/expenses")
                .then()
                .statusCode(201);
        var doc = mongo.getDatabase(database)
                .getCollection("audit_logs")
                .find(Filters.and(
                        Filters.eq("groupId", new ObjectId(group)), Filters.eq("action", "EXPENSE_CONFIRMED")))
                .first();
        assertThat(doc).isNotNull();
        assertThat(doc.getString("requestId")).isEqualTo(rid);
    }

    @Test
    void businessMetricsAreScraped() {
        TestUsers.Session yash = TestUsers.register("Yash");
        String group = createFundGroup(yash, "Wayanad");
        String ankitId = join(yash, group, TestUsers.register("Ankit"));
        expense(yash, group, ankitId, "300", "Tea");

        String metrics =
                given().get("/q/metrics").then().statusCode(200).extract().asString();
        assertThat(metrics)
                .contains("tripledger_ledger_postings_total{type=\"PERSONAL_EXPENSE\"")
                .contains("tripledger_outbox_pending")
                .contains("tripledger_outbox_failed")
                .contains("tripledger_ledger_unreconciled_groups")
                // Group ids are folded into one route, so metrics do not grow with every group.
                .doesNotContain(group);
    }

    @Test
    void theNightlyCheckFindsAGroupThatDoesNotReconcileAndNothingElse() {
        TestUsers.Session yash = TestUsers.register("Yash");
        String good = createFundGroup(yash, "Ooty");
        String bad = createFundGroup(yash, "Munnar");
        for (String gid : List.of(good, bad)) {
            String ankitId = join(yash, gid, TestUsers.register("Ankit"));
            expense(yash, gid, ankitId, "900", "Stay");
        }
        mongo.getDatabase(database)
                .getCollection("finance_balances")
                .updateOne(
                        Filters.eq("_id", new ObjectId(bad)),
                        Updates.set("fund", new Decimal128(new BigDecimal("42.00"))));

        LedgerIntegrityCheck.Result r = integrity.run();
        assertThat(r.unreconciled()).contains(new ObjectId(bad)).doesNotContain(new ObjectId(good));
        assertThat(r.groupsChecked()).isGreaterThanOrEqualTo(2);
        assertThat(r.clean()).isFalse();

        // Recorded for the admins of that group, by the system.
        List<Map<String, Object>> items = yash.req()
                .get(g(bad) + "/audit-logs?limit=200")
                .then()
                .statusCode(200)
                .body("items.action", hasItem("LEDGER_RECONCILIATION_FAILED"))
                .extract()
                .path("items");
        assertThat(items.stream()
                        .filter(i -> "LEDGER_RECONCILIATION_FAILED".equals(i.get("action")))
                        .findFirst()
                        .orElseThrow()
                        .get("actorType"))
                .isEqualTo("SYSTEM");
        yash.req()
                .get(g(good) + "/audit-logs?limit=200")
                .then()
                .body("items.action", org.hamcrest.Matchers.not(hasItem("LEDGER_RECONCILIATION_FAILED")));

        // Health shows the outcome without failing the probe; metrics carry it for alerting.
        given().get("/q/health/live")
                .then()
                .statusCode(200)
                .body("checks.find { it.name == 'ledger-integrity' }.status", equalTo("UP"))
                .body("checks.find { it.name == 'ledger-integrity' }.data.clean", equalTo(false));
        assertThat(given().get("/q/metrics").then().extract().asString())
                .containsPattern("tripledger_ledger_unreconciled_groups [1-9]");
    }

    @Test
    void healthEndpointsAnswer() {
        given().get("/q/health/ready")
                .then()
                .statusCode(200)
                .body("checks.name", hasItem(org.hamcrest.Matchers.containsString("MongoDB")));
        given().get("/q/health/group/dependencies")
                .then()
                .statusCode(200)
                .body("checks.find { it.name == 'object-storage' }.status", equalTo("UP"));
    }
}
