package app.tripledger.app.export;

import static app.tripledger.app.finance.FinanceTestSupport.act;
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
import static app.tripledger.app.finance.FinanceTestSupport.paidBy;
import static app.tripledger.app.finance.FinanceTestSupport.postExpense;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;

import app.tripledger.app.support.FakeExpoPush;
import app.tripledger.app.support.SeaweedS3Resource;
import app.tripledger.app.support.TestUsers;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.common.TestResourceScope;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Phase 9: the admin exports the trip to Excel. The file is built from the ledger, its formulas are
 * evaluated and checked against the ledger before it is published, and its totals equal {@code
 * /reconciliation} and {@code /balances}.
 */
@QuarkusTest
@WithTestResource(value = SeaweedS3Resource.class, scope = TestResourceScope.GLOBAL)
@WithTestResource(value = FakeExpoPush.class, scope = TestResourceScope.GLOBAL)
class ExportApiTest {

    @Inject
    MongoClient mongo;

    @ConfigProperty(name = "quarkus.mongodb.database")
    String database;

    TestUsers.Session yash;
    TestUsers.Session ankit;
    TestUsers.Session mayur;
    String group;
    String yashId;
    String ankitId;
    String mayurId;
    String kedarId;

    /** A trip with a fund, personal and fund expenses, a correction, a reversal and a settled payment. */
    @BeforeEach
    void trip() {
        yash = TestUsers.register("Yash");
        ankit = TestUsers.register("Ankit");
        mayur = TestUsers.register("Mayur");
        group = createFundGroup(yash, "Udaipur");
        yashId = myMemberId(yash, group);
        ankitId = join(yash, group, ankit);
        mayurId = join(yash, group, mayur);
        kedarId = addPlaceholders(yash, group, "Kedar*").get("Kedar*");

        for (String m : List.of(yashId, ankitId, mayurId)) {
            confirmContribution(contribute(yash, group, m, "1000", "CASH", null)
                    .statusCode(201)
                    .extract()
                    .path("id"));
        }
        // A contribution still waiting for the admin: on the sheet, not in the totals.
        contribute(mayur, group, mayurId, "500", "UPI", "412345678901").statusCode(201);

        expense(yash, group, ankitId, "1800", "Hotel");
        postExpense(yash, group, expenseBody("1200", "Boat ride", List.of(fund())))
                .statusCode(201);
        String dinner = (String) expense(yash, group, mayurId, "900", "Dinner").get("id");
        yash.req()
                .header("Idempotency-Key", key())
                .body(Map.of(
                        "expense",
                        expenseBody("1000", "Dinner (with dessert)", List.of(paidBy(mayurId))),
                        "reason",
                        "Dessert"))
                .post(g(group) + "/expenses/" + dinner + "/corrections")
                .then()
                .statusCode(201);
        String cab = (String) expense(yash, group, yashId, "400", "Cab").get("id");
        act(yash, group, "expenses", cab, "reverse", "Double entry").statusCode(200);

        // Kedar settles part of what he owes to Ankit in cash; Ankit confirms.
        Map<String, Object> plan = yash.req()
                .get(g(group) + "/settlements/current")
                .then()
                .statusCode(200)
                .extract()
                .path("$");
        @SuppressWarnings("unchecked")
        Map<String, Object> step = ((List<Map<String, Object>>) plan.get("steps"))
                .stream()
                        .filter(s -> s.get("from") != null && kedarId.equals(((Map<?, ?>) s.get("from")).get("id")))
                        .findFirst()
                        .orElseThrow();
        Map<String, Object> pay = new LinkedHashMap<>();
        pay.put("settlementId", plan.get("id"));
        pay.put("stepId", step.get("id"));
        pay.put("amount", "100");
        pay.put("method", "CASH");
        String payment = yash.req()
                .header("Idempotency-Key", key())
                .body(pay)
                .post(g(group) + "/payments")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        String receiver = (String) ((Map<?, ?>) step.get("to")).get("id");
        TestUsers.Session confirmer = receiver.equals(ankitId) ? ankit : receiver.equals(mayurId) ? mayur : yash;
        confirmer
                .req()
                .body(Map.of())
                .post(g(group) + "/payments/" + payment + "/confirm")
                .then()
                .statusCode(200)
                .body("status", equalTo("CONFIRMED"));
    }

    @Test
    void theWorkbookAgreesWithTheLedger() throws Exception {
        // Only the admin exports; strangers do not learn the group exists.
        mayur.req().body(Map.of()).post(g(group) + "/exports").then().statusCode(403);
        TestUsers.register("Stranger")
                .req()
                .body(Map.of())
                .post(g(group) + "/exports")
                .then()
                .statusCode(404);

        String id = yash.req()
                .body(Map.of())
                .post(g(group) + "/exports")
                .then()
                .statusCode(202)
                .body("status", equalTo("PENDING"))
                .extract()
                .path("id");
        Map<String, Object> done = awaitDone(id);
        assertThat(done.get("status")).as("failure: %s", done.get("failure")).isEqualTo("READY");
        assertThat((String) done.get("fileName"))
                .startsWith("TripLedger-Udaipur-")
                .endsWith(".xlsx");
        assertThat((String) done.get("sha256")).hasSize(64);

        // Members cannot download it; the admin gets a short-lived link.
        mayur.req().get(g(group) + "/exports/" + id + "/download").then().statusCode(403);
        String url = yash.req()
                .get(g(group) + "/exports/" + id + "/download")
                .then()
                .statusCode(200)
                .body("expiresAt", notNullValue())
                .extract()
                .path("url");
        HttpResponse<byte[]> file = HttpClient.newHttpClient()
                .send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.headers().firstValue("Content-Disposition").orElse(""))
                .contains(done.get("fileName").toString());
        assertThat((Number) done.get("sizeBytes")).isEqualTo(file.body().length);

        Map<String, Object> rec = yash.req()
                .get(g(group) + "/reconciliation")
                .then()
                .statusCode(200)
                .body("ok", equalTo(true))
                .extract()
                .path("figures");
        Map<String, BigDecimal> nets = netsByName();

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(file.body()))) {
            XSSFFormulaEvaluator.evaluateAllFormulaCells(wb);
            assertThat(sheetNames(wb))
                    .containsExactly(
                            "Dashboard",
                            "Members",
                            "Chat History",
                            "Collections",
                            "Expense Register",
                            "Individual Balances",
                            "Common Fund Ledger",
                            "Settlement Plan",
                            "Payment History",
                            "Audit Log");

            // Excel's own totals, recomputed here from the formulas, equal the API's.
            Sheet dash = wb.getSheet("Dashboard");
            Map<String, String> expected = new LinkedHashMap<>();
            expected.put("Total expenses", "totalExpenses");
            expected.put("Paid personally by members", "totalPaidPersonally");
            expected.put("Total of everyone's shares", "totalShares");
            expected.put("Fund collected", "fundCollected");
            expected.put("Fund spent", "fundSpent");
            expected.put("Fund balance", "fundBalance");
            expected.put("Total receivable (owed to members)", "totalReceivable");
            expected.put("Total payable (owed by members)", "totalPayable");
            int r = 1;
            for (var e : expected.entrySet()) {
                Row row = dash.getRow(r++);
                assertThat(row.getCell(0).getStringCellValue()).isEqualTo(e.getKey());
                assertThat(number(row.getCell(1))).as(e.getKey()).isEqualByComparingTo(new BigDecimal((String)
                        rec.get(e.getValue())));
            }
            assertThat(dash.getRow(10).getCell(1).getStringCellValue()).isEqualTo("OK");
            assertThat(new BigDecimal((String) rec.get("totalExpenses")))
                    .isEqualByComparingTo("4000"); // 1800+1200+1000

            // Each member's net, by SUMIFS over the registers, equals /balances.
            Sheet balances = wb.getSheet("Individual Balances");
            int seen = 0;
            for (int i = 1; i <= balances.getLastRowNum(); i++) {
                Row row = balances.getRow(i);
                String name = row.getCell(0).getStringCellValue();
                if (!nets.containsKey(name)) {
                    continue;
                }
                assertThat(number(row.getCell(5))).as(name).isEqualByComparingTo(nets.get(name));
                assertThat(row.getCell(7).getStringCellValue()).as(name).isEqualTo("OK");
                seen++;
            }
            assertThat(seen).isEqualTo(4);
        }

        // While a file is being made, asking again returns that job instead of starting another.
        String again = yash.req()
                .body(Map.of())
                .post(g(group) + "/exports")
                .then()
                .statusCode(202)
                .extract()
                .path("id");
        assertThat(again).isNotEqualTo(id);
        String same = yash.req()
                .body(Map.of())
                .post(g(group) + "/exports")
                .then()
                .statusCode(202)
                .extract()
                .path("id");
        if (!same.equals(again)) {
            // Only possible if the worker had already finished the second one.
            assertThat(awaitDone(again).get("finishedAt")).isNotNull();
        }
        assertThat(awaitDone(again).get("status")).isEqualTo("READY");
        yash.req().get(g(group) + "/exports").then().statusCode(200).body("id", hasItem(id));

        // On record, and the admin is told the file is ready.
        yash.req()
                .get(g(group) + "/audit-logs?limit=200")
                .then()
                .statusCode(200)
                .body("items.action", hasItem("EXPORT_REQUESTED"))
                .body("items.action", hasItem("EXPORT_READY"))
                .body("items.action", hasItem("EXPORT_DOWNLOADED"));
        mayur.req().get(g(group) + "/audit-logs").then().statusCode(403);
        await().atMost(Duration.ofSeconds(15))
                .until(() ->
                        yash
                                .req()
                                .get("/api/v1/notifications")
                                .then()
                                .extract()
                                .<List<Map<String, Object>>>path("items")
                                .stream()
                                .anyMatch(n -> "EXPORT_READY".equals(n.get("type"))
                                        && Map.of("groupId", group, "screen", "export", "id", id)
                                                .equals(n.get("data"))));
    }

    @Test
    void aLedgerThatDoesNotReconcileIsNeverPublished() {
        // The cached balances drift from the journal (as if a write were lost).
        mongo.getDatabase(database)
                .getCollection("finance_balances")
                .updateOne(
                        Filters.eq("_id", new ObjectId(group)),
                        Updates.set("fund", new Decimal128(new BigDecimal("999999.00"))));
        yash.req().get(g(group) + "/reconciliation").then().body("ok", equalTo(false));

        String id = yash.req()
                .body(Map.of())
                .post(g(group) + "/exports")
                .then()
                .statusCode(202)
                .extract()
                .path("id");
        Map<String, Object> done = awaitDone(id);
        assertThat(done.get("status")).isEqualTo("FAILED");
        assertThat(done.get("failure")).isEqualTo("ledger-does-not-reconcile");
        assertThat(done.get("sizeBytes")).isNull();
        yash.req().get(g(group) + "/exports/" + id + "/download").then().statusCode(409);
        yash.req().get(g(group) + "/audit-logs?limit=200").then().body("items.action", hasItem("EXPORT_FAILED"));
    }

    @Test
    void nothingToDownloadUntilItIsReady() {
        yash.req()
                .get(g(group) + "/exports/" + "0123456789abcdef01234567")
                .then()
                .statusCode(404);
        yash.req().get(g(group) + "/exports/not-an-id").then().statusCode(404);
    }

    private void confirmContribution(String id) {
        Map<String, Object> c = yash.req()
                .get(g(group) + "/contributions/" + id)
                .then()
                .statusCode(200)
                .extract()
                .path("$");
        if (!"CONFIRMED".equals(c.get("status"))) {
            act(yash, group, "contributions", id, "confirm", null).statusCode(200);
        }
    }

    private Map<String, Object> awaitDone(String id) {
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(250))
                .until(() -> {
                    String s = yash.req()
                            .get(g(group) + "/exports/" + id)
                            .then()
                            .statusCode(200)
                            .extract()
                            .path("status");
                    return "READY".equals(s) || "FAILED".equals(s);
                });
        return yash.req().get(g(group) + "/exports/" + id).then().extract().path("$");
    }

    /** Display name → net, from /balances. */
    private Map<String, BigDecimal> netsByName() {
        List<Map<String, Object>> rows = yash.req()
                .get(g(group) + "/balances")
                .then()
                .statusCode(200)
                .extract()
                .path("members");
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<?, ?> m = (Map<?, ?>) row.get("member");
            out.put((String) m.get("displayName"), new BigDecimal((String) row.get("net")));
        }
        return out;
    }

    private static List<String> sheetNames(XSSFWorkbook wb) {
        return java.util.stream.IntStream.range(0, wb.getNumberOfSheets())
                .mapToObj(wb::getSheetName)
                .toList();
    }

    private static BigDecimal number(Cell c) {
        CellType t = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
        assertThat(t).isEqualTo(CellType.NUMERIC);
        return BigDecimal.valueOf(c.getNumericCellValue()).setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
