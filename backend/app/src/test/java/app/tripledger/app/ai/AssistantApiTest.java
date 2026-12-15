package app.tripledger.app.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.Intent.Funding;
import app.tripledger.ai.domain.Intent.ParticipantsMode;
import app.tripledger.ai.domain.TxType;
import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The assistant reads chat messages and only proposes. These tests check that no ledger entry exists until a person
 * confirms, and that confirming follows the same rules as the forms.
 */
@QuarkusTest
class AssistantApiTest {

    private static final String GROUPS = "/api/v1/groups";

    // ---- helpers -------------------------------------------------------------------------------------------------

    private static String g(String groupId) {
        return GROUPS + "/" + groupId;
    }

    private static String fundGroup(TestUsers.Session admin) {
        return admin.req()
                .body(Map.of("name", "Udaipur AI", "currency", "INR", "fundEnabled", true, "targetPerMember", "1000"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
    }

    private static String join(TestUsers.Session admin, String groupId, TestUsers.Session joiner) {
        String code = admin.req()
                .body(Map.of())
                .post(g(groupId) + "/invitations")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        return joiner.req()
                .body(Map.of())
                .post("/api/v1/invitations/" + code + "/accept")
                .then()
                .statusCode(200)
                .extract()
                .path("me.memberId");
    }

    private static String placeholder(TestUsers.Session admin, String groupId, String name) {
        List<Map<String, Object>> added = admin.req()
                .body(Map.of("members", List.of(Map.of("displayName", name))))
                .post(g(groupId) + "/members")
                .then()
                .statusCode(201)
                .extract()
                .path("$");
        return (String) added.get(0).get("id");
    }

    /** Sends a uniquely worded message (the script is keyed by text) and returns its text. */
    private static String say(TestUsers.Session s, String groupId, String text) {
        s.req()
                .body(Map.of("clientMessageId", "m-" + UUID.randomUUID(), "text", text))
                .post(g(groupId) + "/messages")
                .then()
                .statusCode(201);
        return text;
    }

    private static Map<String, Object> awaitExtraction(TestUsers.Session s, String groupId, String status) {
        return await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofMillis(200))
                .until(
                        () -> {
                            List<Map<String, Object>> all = s.req()
                                    .get(g(groupId) + "/extractions")
                                    .then()
                                    .statusCode(200)
                                    .extract()
                                    .path("$");
                            return all.stream()
                                    .filter(x -> status.equals(x.get("status")))
                                    .findFirst()
                                    .orElse(null);
                        },
                        x -> x != null);
    }

    private static int ledgerSize(TestUsers.Session admin, String groupId) {
        return admin.req()
                .get(g(groupId) + "/ledger?limit=200")
                .then()
                .statusCode(200)
                .extract()
                .<List<?>>path("$")
                .size();
    }

    private static int expenseCount(TestUsers.Session s, String groupId) {
        return s.req()
                .get(g(groupId) + "/expenses")
                .then()
                .statusCode(200)
                .extract()
                .<List<?>>path("$")
                .size();
    }

    private static Intent expense(String amount, String payer, boolean speaker, ParticipantsMode mode) {
        return new Intent(
                TxType.PERSONAL_EXPENSE,
                amount,
                payer,
                null,
                speaker,
                mode,
                List.of(),
                "EQUAL",
                List.of(),
                "FOOD",
                "Dinner",
                Funding.UNSPECIFIED,
                null,
                null,
                null,
                Set.of(),
                0.95);
    }

    private static String unique(String text) {
        return text + " #" + UUID.randomUUID().toString().substring(0, 6);
    }

    // ---- tests ---------------------------------------------------------------------------------------------------

    @Test
    void proposalWritesNothingUntilThePayerConfirms() {
        var yash = TestUsers.register("Yash");
        String gid = fundGroup(yash);
        placeholder(yash, gid, "Ankit");
        placeholder(yash, gid, "Kedar");
        String text = unique("Maine dinner ke 1200 diye sab ke liye");
        ScriptedExtractor.script(text, expense("1200", null, true, ParticipantsMode.ALL_ACTIVE));
        say(yash, gid, text);

        Map<String, Object> card = awaitExtraction(yash, gid, "PROPOSED");
        assertThat(card.get("cardMessageId")).isNotNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> proposal = (Map<String, Object>) card.get("proposal");
        assertThat(proposal.get("amount")).isEqualTo("1200.00");
        assertThat(proposal.get("kind")).isEqualTo("EXPENSE");
        // The proposal is in the chat, but nothing is recorded.
        assertThat(ledgerSize(yash, gid)).isZero();
        assertThat(expenseCount(yash, gid)).isZero();
        List<Map<String, Object>> messages = yash.req()
                .get(g(gid) + "/messages")
                .then()
                .statusCode(200)
                .extract()
                .path("messages");
        assertThat(messages)
                .anyMatch(m -> "AI_PROPOSAL".equals(m.get("kind"))
                        && ((String) m.get("text")).contains("₹1,200.00")
                        && card.get("cardMessageId").equals(m.get("id")));

        String id = (String) card.get("id");
        yash.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(200)
                .body("status", equalTo("ACCEPTED"))
                .body("result.type", equalTo("EXPENSE"))
                .body("result.recorded", equalTo(true));
        assertThat(ledgerSize(yash, gid)).isEqualTo(1);
        yash.req()
                .get(g(gid) + "/expenses")
                .then()
                .body("[0].status", equalTo("CONFIRMED"))
                .body("[0].amount", equalTo("1200.00"));

        // A second tap is harmless.
        yash.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(200)
                .body("status", equalTo("ACCEPTED"));
        assertThat(ledgerSize(yash, gid)).isEqualTo(1);
    }

    @Test
    void confirmingSomeoneElsesPaymentWaitsForThem() {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        var dhruv = TestUsers.register("Dhruv");
        String gid = fundGroup(yash);
        join(yash, gid, ankit);
        join(yash, gid, dhruv);
        placeholder(yash, gid, "Kedar");
        String text = unique("Kedar paid 600 for the cab, split between everyone");
        ScriptedExtractor.script(text, expense("600", "Kedar", false, ParticipantsMode.ALL_ACTIVE));
        say(ankit, gid, text);

        Map<String, Object> card = awaitExtraction(ankit, gid, "PROPOSED");
        String id = (String) card.get("id");
        // Dhruv neither sent it nor paid: he cannot confirm it.
        dhruv.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(403);
        // Someone outside the group cannot even see it.
        var outsider = TestUsers.register("Outsider");
        outsider.req().get(g(gid) + "/extractions/" + id).then().statusCode(404);

        ankit.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(200)
                .body("result.recorded", equalTo(false));
        // Ankit is not the payer: the expense waits, and the ledger is untouched.
        assertThat(ledgerSize(yash, gid)).isZero();
        String expenseId = yash.req().get(g(gid) + "/expenses").then().extract().path("[0].id");
        yash.req().get(g(gid) + "/expenses/" + expenseId).then().body("status", equalTo("PROPOSED"));
        yash.req()
                .body(Map.of())
                .post(g(gid) + "/expenses/" + expenseId + "/confirm")
                .then()
                .statusCode(200);
        assertThat(ledgerSize(yash, gid)).isEqualTo(1);
    }

    @Test
    void asksWhoSharesItThenProposesAndCanBeRejected() {
        var yash = TestUsers.register("Yash");
        String gid = fundGroup(yash);
        String ankitId = placeholder(yash, gid, "Ankit");
        String text = unique("Ankit paid 900 for snacks");
        ScriptedExtractor.script(text, expense("900", "Ankit", false, ParticipantsMode.UNSPECIFIED));
        say(yash, gid, text);

        Map<String, Object> asking = awaitExtraction(yash, gid, "ASKING");
        @SuppressWarnings("unchecked")
        Map<String, Object> q = (Map<String, Object>) asking.get("question");
        assertThat(q.get("key")).isEqualTo("participants");
        String id = (String) asking.get("id");
        yash.req()
                .body(Map.of("value", "not-an-option"))
                .post(g(gid) + "/extractions/" + id + "/answer")
                .then()
                .statusCode(400);
        yash.req()
                .body(Map.of("value", "ALL"))
                .post(g(gid) + "/extractions/" + id + "/answer")
                .then()
                .statusCode(200)
                .body("status", equalTo("PROPOSED"))
                .body("proposal.payers[0].memberId", equalTo(ankitId))
                .body("proposal.amount", equalTo("900.00"));
        yash.req()
                .body(Map.of("reason", "Already in the form"))
                .post(g(gid) + "/extractions/" + id + "/reject")
                .then()
                .statusCode(200)
                .body("status", equalTo("REJECTED"));
        yash.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(409);
        assertThat(expenseCount(yash, gid)).isZero();
        assertThat(ledgerSize(yash, gid)).isZero();
    }

    @Test
    void anAmountNotInTheMessageIsQuestionedAndEditsApply() {
        var yash = TestUsers.register("Yash");
        String gid = fundGroup(yash);
        placeholder(yash, gid, "Ankit");
        String text = unique("chai and samosa 150 maine diye sab ke liye");
        // The model misread the amount: the app does not trust it.
        ScriptedExtractor.script(text, expense("1500", null, true, ParticipantsMode.ALL_ACTIVE));
        say(yash, gid, text);

        Map<String, Object> asking = awaitExtraction(yash, gid, "ASKING");
        @SuppressWarnings("unchecked")
        Map<String, Object> q = (Map<String, Object>) asking.get("question");
        assertThat(q.get("key")).isEqualTo("amount");
        String id = (String) asking.get("id");
        yash.req()
                .body(Map.of("value", "150"))
                .post(g(gid) + "/extractions/" + id + "/answer")
                .then()
                .statusCode(200)
                .body("status", equalTo("PROPOSED"))
                .body("proposal.amount", equalTo("150.00"));
        yash.req()
                .body(Map.of("amount", "160", "description", "Chai and samosa"))
                .post(g(gid) + "/extractions/" + id + "/confirm")
                .then()
                .statusCode(200)
                .body("proposal.amount", equalTo("160.00"))
                .body("result.recorded", equalTo(true));
        yash.req()
                .get(g(gid) + "/expenses")
                .then()
                .body("[0].amount", equalTo("160.00"))
                .body("[0].description", equalTo("Chai and samosa"));
    }

    @Test
    void contributionProposalIsRecordedWhenTheFundHolderConfirms() {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        String gid = fundGroup(yash);
        String ankitId = join(yash, gid, ankit);
        String text = unique("Sent 2000 to Yash for the fund via UPI");
        ScriptedExtractor.script(
                text,
                new Intent(
                        TxType.COMMON_FUND_CONTRIBUTION,
                        "2000",
                        null,
                        null,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        Funding.FUND,
                        "UPI",
                        null,
                        null,
                        Set.of(),
                        0.97));
        say(ankit, gid, text);

        Map<String, Object> card = awaitExtraction(yash, gid, "PROPOSED");
        @SuppressWarnings("unchecked")
        Map<String, Object> proposal = (Map<String, Object>) card.get("proposal");
        assertThat(proposal.get("kind")).isEqualTo("CONTRIBUTION");
        assertThat(((Map<?, ?>) proposal.get("contributor")).get("id")).isEqualTo(ankitId);
        assertThat(ledgerSize(yash, gid)).isZero();

        yash.req()
                .body(Map.of())
                .post(g(gid) + "/extractions/" + card.get("id") + "/confirm")
                .then()
                .statusCode(200)
                .body("result.type", equalTo("CONTRIBUTION"))
                .body("result.recorded", equalTo(true));
        yash.req().get(g(gid) + "/fund").then().statusCode(200).body("balance", equalTo("2000.00"));
    }

    @Test
    void chatterIsIgnoredAndPlainMessagesAreNotSentToTheModel() {
        var yash = TestUsers.register("Yash");
        String gid = fundGroup(yash);
        int before = ScriptedExtractor.CALLS.get();
        say(yash, gid, "see you at the lake, bring jackets");
        String withNumber = say(yash, gid, unique("meet at 5 near gate 2"));
        Map<String, Object> ignored = awaitExtraction(yash, gid, "IGNORED");
        assertThat(ignored.get("proposal")).isNull();
        assertThat(withNumber).isNotBlank();
        // Only the message with a number reached the model.
        assertThat(ScriptedExtractor.CALLS.get() - before).isEqualTo(1);
        assertThat(ledgerSize(yash, gid)).isZero();
    }
}
