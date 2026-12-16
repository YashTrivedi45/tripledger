package app.tripledger.app.finance;

import app.tripledger.app.support.TestUsers;
import io.restassured.response.ValidatableResponse;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Helpers for finance API tests. Money in the API is a decimal string. */
public final class FinanceTestSupport {

    public static final String GROUPS = "/api/v1/groups";

    private FinanceTestSupport() {}

    public static String g(String groupId) {
        return GROUPS + "/" + groupId;
    }

    public static String key() {
        return "k-" + UUID.randomUUID().toString().replace("-", "");
    }

    /** A group with the common fund on; the creator is admin and fund holder. */
    public static String createFundGroup(TestUsers.Session admin, String name) {
        return admin.req()
                .body(Map.of("name", name, "currency", "INR", "fundEnabled", true, "targetPerMember", "1000"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
    }

    /** Adds members without app accounts; returns name → memberId in the order given. */
    public static Map<String, String> addPlaceholders(TestUsers.Session admin, String groupId, String... names) {
        List<Map<String, Object>> added = admin.req()
                .body(Map.of(
                        "members",
                        java.util.Arrays.stream(names)
                                .map(n -> Map.of("displayName", n))
                                .toList()))
                .post(g(groupId) + "/members")
                .then()
                .statusCode(201)
                .extract()
                .path("$");
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> m : added) {
            out.put((String) m.get("displayName"), (String) m.get("id"));
        }
        return out;
    }

    /** Joins via a fresh invite and returns the new member's id. */
    public static String join(TestUsers.Session admin, String groupId, TestUsers.Session joiner) {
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

    public static String myMemberId(TestUsers.Session s, String groupId) {
        return s.req().get(g(groupId)).then().statusCode(200).extract().path("me.memberId");
    }

    public static Map<String, Object> paidBy(String memberId) {
        return Map.of("type", "MEMBER", "memberId", memberId);
    }

    public static Map<String, Object> fund() {
        return Map.of("type", "FUND");
    }

    public static Map<String, Object> expenseBody(
            String amount, String description, List<Map<String, Object>> sources) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(
                "clientRef",
                "e-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        body.put("amount", amount);
        body.put("description", description);
        body.put("category", "FOOD");
        body.put("splitType", "EQUAL");
        body.put("fundingSources", sources);
        return body;
    }

    public static ValidatableResponse postExpense(TestUsers.Session s, String groupId, Map<String, Object> body) {
        return s.req()
                .header("Idempotency-Key", key())
                .body(body)
                .post(g(groupId) + "/expenses")
                .then();
    }

    /** Records an equal-split expense paid by one member and returns the response. */
    public static Map<String, Object> expense(
            TestUsers.Session s, String groupId, String payerId, String amount, String desc) {
        return postExpense(s, groupId, expenseBody(amount, desc, List.of(paidBy(payerId))))
                .statusCode(201)
                .extract()
                .path("$");
    }

    public static ValidatableResponse act(
            TestUsers.Session s, String groupId, String kind, String id, String action, String reason) {
        var req = s.req();
        req = reason == null ? req.body(Map.of()) : req.body(Map.of("reason", reason));
        return req.post(g(groupId) + "/" + kind + "/" + id + "/" + action).then();
    }

    public static ValidatableResponse contribute(
            TestUsers.Session s, String groupId, String memberId, String amount, String method, String reference) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(
                "clientRef",
                "c-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        if (memberId != null) {
            body.put("memberId", memberId);
        }
        body.put("amount", amount);
        body.put("method", method);
        if (reference != null) {
            body.put("reference", reference);
        }
        return s.req()
                .header("Idempotency-Key", key())
                .body(body)
                .post(g(groupId) + "/contributions")
                .then();
    }

    /** memberId → net, as the admin sees it. */
    public static Map<String, BigDecimal> nets(TestUsers.Session s, String groupId) {
        List<Map<String, Object>> rows = s.req()
                .get(g(groupId) + "/balances")
                .then()
                .statusCode(200)
                .extract()
                .path("members");
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) r.get("member");
            out.put((String) m.get("id"), new BigDecimal((String) r.get("net")));
        }
        return out;
    }

    public static List<BigDecimal> shareAmounts(Map<String, Object> expense) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> splits = (List<Map<String, Object>>) expense.get("splits");
        List<BigDecimal> out = new ArrayList<>();
        for (Map<String, Object> s : splits) {
            out.add(new BigDecimal((String) s.get("amount")));
        }
        return out;
    }

    public static int ledgerSize(TestUsers.Session admin, String groupId) {
        return admin.req()
                .get(g(groupId) + "/ledger?limit=200")
                .then()
                .statusCode(200)
                .extract()
                .<List<?>>path("$")
                .size();
    }
}
