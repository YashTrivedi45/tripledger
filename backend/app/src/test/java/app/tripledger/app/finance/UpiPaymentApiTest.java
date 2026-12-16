package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.addPlaceholders;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.key;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;

import app.tripledger.app.support.TestUsers;
import app.tripledger.payment.application.SettlementPaymentService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Phase 8: UPI payments — link and QR, "I've paid" with UTR, dispute, admin resolution, expiry. */
@QuarkusTest
class UpiPaymentApiTest {

    @Inject
    SettlementPaymentService paymentService;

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

    /** Ankit paid ₹900 for three: Yash and Mayur owe him ₹300 each. */
    @BeforeEach
    void trip() {
        yash = TestUsers.register("Yash");
        ankit = TestUsers.register("Ankit");
        mayur = TestUsers.register("Mayur");
        group = createFundGroup(yash, "Manali");
        yashId = myMemberId(yash, group);
        ankitId = join(yash, group, ankit);
        mayurId = join(yash, group, mayur);
        expense(yash, group, ankitId, "900", "Cab");
    }

    @Test
    void payByUpiClaimDisputeAndAdminResolves() {
        // Ankit has no UPI ID yet: a UPI payment cannot start.
        Map<String, Object> plan = plan(mayur);
        String step = stepFrom(plan, mayurId);
        startUpi(mayur, plan, step, "300").statusCode(409).body("reason", equalTo("payee-no-upi"));

        ankit.req()
                .body(Map.of("upiVpa", "Ankit.P@okaxis"))
                .patch("/api/v1/me")
                .then()
                .statusCode(200);
        ankit.req()
                .get(g(group) + "/members/" + ankitId + "/upi-id")
                .then()
                .body("upiVpa", equalTo("Ankit.P@okaxis"))
                .body("source", equalTo("PROFILE"));

        // Only the payer starts it; the amount is reserved at once.
        startUpi(ankit, plan(ankit), stepFrom(plan(ankit), mayurId), "300").statusCode(403);
        Map<String, Object> started = startUpi(mayur, plan(mayur), stepFrom(plan(mayur), mayurId), "300")
                .statusCode(201)
                .body("status", equalTo("INITIATED"))
                .body("method", equalTo("UPI"))
                .body("upiTxnRef", startsWith("TL"))
                .body("canPayWithUpi", equalTo(true))
                .body("canClaim", equalTo(true))
                .body("canConfirm", equalTo(false))
                .extract()
                .path("$");
        String id = (String) started.get("id");
        mayur.req()
                .get(g(group) + "/settlements/current")
                .then()
                .body("steps", hasSize(0))
                .body("reserved", hasSize(1));

        // The link: any UPI app opens it prefilled; the QR is a PNG.
        Map<String, Object> link = mayur.req()
                .get(g(group) + "/payments/" + id + "/upi-link")
                .then()
                .statusCode(200)
                .body("payeeName", equalTo("Ankit"))
                .body("amount", equalTo("300.00"))
                .extract()
                .path("$");
        assertThat((String) link.get("uri"))
                .startsWith("upi://pay?pa=Ankit.P%40okaxis&pn=Ankit&am=300.00&cu=INR&tn=TripLedger%20Manali&tr=TL")
                .endsWith((String) started.get("upiTxnRef"));
        byte[] png = Base64.getDecoder().decode((String) link.get("qrPngBase64"));
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        ankit.req().get(g(group) + "/payments/" + id + "/upi-link").then().statusCode(403);

        // "I've paid" with the UTR. A malformed UTR is refused.
        act(mayur, id, "claim", Map.of("utr", "12345")).statusCode(400);
        act(mayur, id, "claim", Map.of("utr", "4123 5678 9012"))
                .statusCode(200)
                .body("status", equalTo("CLAIMED"))
                .body("utr", equalTo("412356789012"));
        // Ankit says it never arrived; he cannot then confirm it himself, and Mayur cannot confirm at all.
        act(ankit, id, "dispute", Map.of()).statusCode(400);
        act(ankit, id, "dispute", Map.of("reason", "Nothing in my account"))
                .statusCode(200)
                .body("status", equalTo("DISPUTED"))
                .body("disputeReason", equalTo("Nothing in my account"));
        act(ankit, id, "confirm", Map.of()).statusCode(403);
        act(mayur, id, "confirm", Map.of()).statusCode(403);
        mayur.req().get(g(group) + "/settlements/current").then().body("steps", hasSize(0)); // still reserved
        assertThat(nets(yash, group).get(mayurId)).isEqualByComparingTo("-300.00");

        // The admin checked the bank statement: it did arrive.
        act(yash, id, "confirm", Map.of())
                .statusCode(200)
                .body("status", equalTo("CONFIRMED"))
                .body("history.status", equalTo(List.of("INITIATED", "CLAIMED", "DISPUTED", "CONFIRMED")))
                .body("history[3].by.id", equalTo(yashId));
        assertThat(nets(yash, group).get(mayurId)).isEqualByComparingTo("0.00");
        act(mayur, id, "cancel", Map.of()).statusCode(409).body("reason", equalTo("payment-confirmed"));

        // The same bank reference cannot back a second payment.
        Map<String, Object> p2 = plan(yash);
        String second = (String) startUpi(yash, p2, stepFrom(p2, yashId), "300")
                .statusCode(201)
                .extract()
                .path("id");
        act(yash, second, "claim", Map.of("utr", "412356789012"))
                .statusCode(409)
                .body("reason", equalTo("utr-used"));
        act(yash, second, "claim", Map.of("utr", "998877665544")).statusCode(200);
        act(ankit, second, "confirm", Map.of()).statusCode(200);
        assertThat(nets(yash, group).values()).allMatch(v -> v.signum() == 0);

        // History filters; outsiders see nothing.
        yash.req()
                .get(g(group) + "/payments?status=CONFIRMED&memberId=" + mayurId)
                .then()
                .body("size()", equalTo(1));
        var stranger = TestUsers.register("Stranger");
        stranger.req().get(g(group) + "/payments/" + id + "/upi-link").then().statusCode(404);
    }

    @Test
    void unclaimedLinksExpireAndReleaseTheReservation() {
        ankit.req()
                .body(Map.of("upiVpa", "ankit@okaxis"))
                .patch("/api/v1/me")
                .then()
                .statusCode(200);
        Map<String, Object> plan = plan(mayur);
        String id = (String) startUpi(mayur, plan, stepFrom(plan, mayurId), "120")
                .statusCode(201)
                .extract()
                .path("id");
        mayur.req().get(g(group) + "/settlements/current").then().body("steps[0].amount", equalTo("180.00"));

        // Pretend the 30 minutes passed.
        mongo.getDatabase(database)
                .getCollection("settlement_payments")
                .updateOne(
                        Filters.eq("_id", new ObjectId(id)),
                        Updates.set("expiresAt", Date.from(Instant.now().minusSeconds(60))));
        act(mayur, id, "claim", Map.of()).statusCode(409).body("reason", equalTo("link-expired"));
        assertThat(paymentService.expireLapsed(100)).isGreaterThanOrEqualTo(1);

        mayur.req()
                .get(g(group) + "/payments/" + id)
                .then()
                .body("status", equalTo("EXPIRED"))
                .body("history[1].by", equalTo(null));
        mayur.req()
                .get(g(group) + "/settlements/current")
                .then()
                .body("steps[0].amount", equalTo("300.00"))
                .body("reserved", hasSize(0));
        act(mayur, id, "claim", Map.of()).statusCode(409).body("reason", equalTo("payment-expired"));
    }

    @Test
    void adminsSetUpiIdsForPeopleNotOnTheApp() {
        String kedar = addPlaceholders(yash, group, "Kedar").get("Kedar");
        String path = g(group) + "/members/" + kedar + "/upi-id";
        yash.req().get(path).then().statusCode(200).body("upiVpa", equalTo(null));
        mayur.req().body(Map.of("upiVpa", "kedar@okaxis")).put(path).then().statusCode(403);
        yash.req().body(Map.of("upiVpa", "not a upi id")).put(path).then().statusCode(400);
        yash.req()
                .body(Map.of("upiVpa", " Kedar@OkAxis "))
                .put(path)
                .then()
                .statusCode(200)
                .body("upiVpa", equalTo("kedar@okaxis"))
                .body("source", equalTo("GROUP"));
        // A member sets their own for this group; it wins over the profile.
        mayur.req()
                .body(Map.of("upiVpa", "mayur@ybl"))
                .put(g(group) + "/members/" + mayurId + "/upi-id")
                .then()
                .statusCode(200);
        mayur.req()
                .body(Map.of("upiVpa", ""))
                .put(g(group) + "/members/" + mayurId + "/upi-id")
                .then()
                .body("upiVpa", equalTo(null));
    }

    @Test
    void cashRecordedByThePayerWaitsForTheReceiver() {
        Map<String, Object> plan = plan(mayur);
        recordCash(mayur, plan, stepFrom(plan, mayurId), "300", "CASH", null)
                .statusCode(201)
                .body("status", equalTo("CLAIMED"))
                .body("method", equalTo("CASH"));
        Map<String, Object> p2 = plan(yash);
        recordCash(yash, p2, stepFrom(p2, yashId), "300", "CASH", "123456789012")
                .statusCode(400); // a UTR for cash makes no sense
        recordCash(yash, p2, stepFrom(p2, yashId), "300", "BANK_TRANSFER", "123456789012")
                .statusCode(201)
                .body("status", equalTo("CONFIRMED")); // Yash is an admin
        recordCash(yash, plan(yash), stepFrom(plan(yash), mayurId), "1", "CHEQUE", null)
                .statusCode(400);
    }

    // ---- helpers -------------------------------------------------------------------------------------------------

    private Map<String, Object> plan(TestUsers.Session s) {
        return s.req()
                .get(g(group) + "/settlements/current")
                .then()
                .statusCode(200)
                .extract()
                .path("$");
    }

    @SuppressWarnings("unchecked")
    private static String stepFrom(Map<String, Object> plan, String memberId) {
        return ((List<Map<String, Object>>) plan.get("steps"))
                .stream()
                        .filter(s -> s.get("from") != null
                                && memberId.equals(((Map<String, Object>) s.get("from")).get("id")))
                        .map(s -> (String) s.get("id"))
                        .findFirst()
                        .orElse("none");
    }

    private ValidatableResponse startUpi(TestUsers.Session s, Map<String, Object> plan, String step, String amount) {
        return s.req()
                .header("Idempotency-Key", key())
                .body(Map.of("settlementId", plan.get("id"), "stepId", step, "amount", amount))
                .post(g(group) + "/payments/upi")
                .then();
    }

    private ValidatableResponse recordCash(
            TestUsers.Session s, Map<String, Object> plan, String step, String amount, String method, String utr) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settlementId", plan.get("id"));
        body.put("stepId", step);
        body.put("amount", amount);
        body.put("method", method);
        if (utr != null) {
            body.put("utr", utr);
        }
        return s.req()
                .header("Idempotency-Key", key())
                .body(body)
                .post(g(group) + "/payments")
                .then();
    }

    private ValidatableResponse act(TestUsers.Session s, String id, String action, Map<String, Object> body) {
        return s.req()
                .body(body)
                .post(g(group) + "/payments/" + id + "/" + action)
                .then();
    }
}
