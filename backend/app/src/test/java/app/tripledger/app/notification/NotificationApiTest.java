package app.tripledger.app.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;

import app.tripledger.app.finance.FinanceTestSupport;
import app.tripledger.app.support.FakeExpoPush;
import app.tripledger.app.support.SeaweedS3Resource;
import app.tripledger.app.support.TestUsers;
import app.tripledger.notification.application.Reminders;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.common.TestResourceScope;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Phase 8: notification feed, phone registration, push delivery and settle-up reminders. */
@QuarkusTest
@WithTestResource(value = SeaweedS3Resource.class, scope = TestResourceScope.GLOBAL)
@WithTestResource(value = FakeExpoPush.class, scope = TestResourceScope.GLOBAL)
class NotificationApiTest {

    @Inject
    Reminders reminders;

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
        group = FinanceTestSupport.createFundGroup(yash, "Goa");
        yashId = FinanceTestSupport.myMemberId(yash, group);
        ankitId = FinanceTestSupport.join(yash, group, ankit);
        mayurId = FinanceTestSupport.join(yash, group, mayur);
        FinanceTestSupport.expense(yash, group, ankitId, "900", "Cab");
    }

    @Test
    void settlingUpNotifiesTheRightPeopleAndPushesToTheirPhones() {
        String ankitPhone = token();
        String mayurPhone = token();
        device(ankit, "ankit-phone-1", ankitPhone, "android").statusCode(204);
        device(mayur, "mayur-phone-1", mayurPhone, "ios").statusCode(204);

        // The admin shares the plan: everyone else hears about it.
        Map<String, Object> plan = plan(yash);
        yash.req()
                .post(FinanceTestSupport.g(group) + "/settlements/" + plan.get("id") + "/publish")
                .then()
                .statusCode(200);
        awaitFeed(mayur, "SETTLEMENT_CHANGED");
        awaitFeed(ankit, "SETTLEMENT_CHANGED");
        assertThat(types(yash)).doesNotContain("SETTLEMENT_CHANGED"); // not told about what you did yourself

        // Mayur hands Ankit cash: Ankit is asked to confirm, with a link to the settle screen.
        String step = stepFrom(plan(mayur), mayurId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settlementId", plan(mayur).get("id"));
        body.put("stepId", step);
        body.put("amount", "300");
        body.put("method", "CASH");
        String paymentId = mayur.req()
                .header("Idempotency-Key", FinanceTestSupport.key())
                .body(body)
                .post(FinanceTestSupport.g(group) + "/payments")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        Map<String, Object> ask = awaitFeed(ankit, "CONFIRMATION_REQUEST");
        assertThat((String) ask.get("title")).isEqualTo("Goa · Did you receive a payment?");
        assertThat(ask.get("data")).isEqualTo(Map.of("groupId", group, "screen", "settle", "id", paymentId));
        assertThat(types(yash)).doesNotContain("CONFIRMATION_REQUEST");

        // It reached Ankit's phone too.
        await().atMost(Duration.ofSeconds(15))
                .until(() -> FakeExpoPush.sentTo(ankitPhone).stream()
                        .anyMatch(s -> s.title().endsWith("Did you receive a payment?")));
        var pushed = FakeExpoPush.sentTo(ankitPhone).stream()
                .filter(s -> s.title().endsWith("Did you receive a payment?"))
                .findFirst()
                .orElseThrow();
        assertThat(pushed.data()).containsEntry("screen", "settle").containsEntry("id", paymentId);

        // Ankit confirms: Mayur hears it was received.
        ankit.req()
                .body(Map.of())
                .post(FinanceTestSupport.g(group) + "/payments/" + paymentId + "/confirm")
                .then()
                .statusCode(200);
        awaitFeed(mayur, "PAYMENT_RECEIVED");

        // Unread count and mark-as-read.
        long unread = ankit.req()
                .get("/api/v1/notifications")
                .then()
                .extract()
                .jsonPath()
                .getLong("unread");
        assertThat(unread).isGreaterThanOrEqualTo(2);
        String first = ankit.req().get("/api/v1/notifications").then().extract().path("items[0].id");
        ankit.req()
                .body(Map.of("ids", List.of(first)))
                .post("/api/v1/notifications/read")
                .then()
                .statusCode(200)
                .body("marked", equalTo(1))
                .body("unread", equalTo((int) unread - 1));
        ankit.req().body(Map.of()).post("/api/v1/notifications/read").then().body("unread", equalTo(0));
        // Nobody can mark someone else's notifications.
        mayur.req()
                .body(Map.of("ids", List.of(first)))
                .post("/api/v1/notifications/read")
                .then()
                .body("marked", equalTo(0));
    }

    @Test
    void phonesAreValidatedAndDeadTokensForgotten() {
        device(ankit, "short", token(), "android").statusCode(400);
        device(ankit, "ankit-phone-2", "not-a-token", "android").statusCode(400);
        device(ankit, "ankit-phone-2", token(), "blackberry").statusCode(400);

        String dead = "ExponentPushToken[gone" + UUID.randomUUID().toString().replace("-", "") + "]";
        device(ankit, "ankit-phone-2", dead, "android").statusCode(204);
        yash.req()
                .post(FinanceTestSupport.g(group) + "/settlements/" + plan(yash).get("id") + "/publish")
                .then()
                .statusCode(200);
        await().atMost(Duration.ofSeconds(15))
                .until(() -> !FakeExpoPush.sentTo(dead).isEmpty());
        await().atMost(Duration.ofSeconds(5))
                .until(() -> mongo.getDatabase(database)
                                .getCollection("devices")
                                .countDocuments(Filters.eq("expoPushToken", dead))
                        == 0);

        // Signing out removes the phone.
        String live = token();
        device(ankit, "ankit-phone-3", live, "ios").statusCode(204);
        ankit.req().delete("/api/v1/me/devices/ankit-phone-3").then().statusCode(204);
        assertThat(mongo.getDatabase(database)
                        .getCollection("devices")
                        .countDocuments(Filters.eq("expoPushToken", live)))
                .isZero();
    }

    @Test
    void remindersGoToPayersOnceADayAndAdminsCanSendThemNow() {
        Map<String, Object> plan = plan(yash);
        yash.req()
                .post(FinanceTestSupport.g(group) + "/settlements/" + plan.get("id") + "/publish")
                .then()
                .statusCode(200);

        // Only an admin may nudge.
        ankit.req().post(FinanceTestSupport.g(group) + "/reminders").then().statusCode(403);
        yash.req()
                .post(FinanceTestSupport.g(group) + "/reminders")
                .then()
                .statusCode(200)
                .body("notified", equalTo(1));
        // Mayur owes; Yash (who sent it) is not reminded even though he owes too; Ankit is owed, not reminded.
        awaitFeed(mayur, "PAYMENT_REMINDER");
        assertThat(types(ankit)).doesNotContain("PAYMENT_REMINDER");

        // The daily run: nothing until the plan has been shared for a day, then once that day.
        reminders.runDaily();
        assertThat(count(yash, "PAYMENT_REMINDER")).isZero();
        mongo.getDatabase(database)
                .getCollection("settlements")
                .updateOne(
                        Filters.eq("_id", new ObjectId((String) plan.get("id"))),
                        Updates.set("publishedAt", Date.from(Instant.now().minus(Duration.ofDays(2)))));
        reminders.runDaily();
        reminders.runDaily();
        assertThat(count(yash, "PAYMENT_REMINDER")).isEqualTo(1);
        assertThat(count(mayur, "PAYMENT_REMINDER")).isEqualTo(2); // the manual one and today's
    }

    @Test
    void notificationsStayWithTheirOwner() {
        yash.req()
                .post(FinanceTestSupport.g(group) + "/settlements/" + plan(yash).get("id") + "/publish")
                .then()
                .statusCode(200);
        awaitFeed(mayur, "SETTLEMENT_CHANGED");
        var stranger = TestUsers.register("Stranger");
        stranger.req().get("/api/v1/notifications").then().statusCode(200).body("items.size()", equalTo(0));
        stranger.req().post(FinanceTestSupport.g(group) + "/reminders").then().statusCode(404);
        io.restassured.RestAssured.given().get("/api/v1/notifications").then().statusCode(401);
    }

    // ---- helpers -------------------------------------------------------------------------------------------------

    private static String token() {
        return "ExponentPushToken[" + UUID.randomUUID().toString().replace("-", "") + "]";
    }

    private static ValidatableResponse device(TestUsers.Session s, String id, String token, String platform) {
        return s.req()
                .body(Map.of("expoPushToken", token, "platform", platform))
                .put("/api/v1/me/devices/" + id)
                .then();
    }

    private Map<String, Object> plan(TestUsers.Session s) {
        return s.req()
                .get(FinanceTestSupport.g(group) + "/settlements/current")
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

    private List<Map<String, Object>> items(TestUsers.Session s) {
        return s.req()
                .get("/api/v1/notifications?limit=100")
                .then()
                .statusCode(200)
                .extract()
                .path("items");
    }

    private List<String> types(TestUsers.Session s) {
        return items(s).stream()
                .filter(i -> group.equals(i.get("groupId")))
                .map(i -> (String) i.get("type"))
                .toList();
    }

    private long count(TestUsers.Session s, String type) {
        return types(s).stream().filter(type::equals).count();
    }

    private Map<String, Object> awaitFeed(TestUsers.Session s, String type) {
        await().atMost(Duration.ofSeconds(15)).until(() -> types(s).contains(type));
        s.req().get("/api/v1/notifications").then().body("items.type", hasItem(type));
        return items(s).stream()
                .filter(i -> type.equals(i.get("type")) && group.equals(i.get("groupId")))
                .findFirst()
                .orElseThrow();
    }
}
