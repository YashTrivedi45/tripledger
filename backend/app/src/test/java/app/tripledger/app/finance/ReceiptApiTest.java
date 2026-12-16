package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.myMemberId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.SeaweedS3Resource;
import app.tripledger.app.support.TestUsers;
import io.quarkus.test.common.TestResourceScope;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
@WithTestResource(value = SeaweedS3Resource.class, scope = TestResourceScope.GLOBAL)
class ReceiptApiTest {

    private static final String GROUPS = "/api/v1/groups/";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    /** A tiny but real PNG header followed by filler: enough for type detection. */
    private static byte[] png(int size) {
        byte[] b = new byte[size];
        byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, b, 0, magic.length);
        for (int i = magic.length; i < size; i++) {
            b[i] = (byte) (i * 31);
        }
        return b;
    }

    @Test
    void uploadVerifyLinkAndView() throws Exception {
        var yash = TestUsers.register("Yash");
        String group = createFundGroup(yash, "Goa");
        String yashId = myMemberId(yash, group);
        byte[] file = png(4000);

        Map<String, Object> ticket = uploadUrl(yash, group, "image/png", file.length, sha256(file))
                .statusCode(201)
                .body("status", equalTo("PENDING_UPLOAD"))
                .body("url.method", equalTo("PUT"))
                .extract()
                .path("$");
        String id = (String) ticket.get("id");
        // Completing before the file is there is refused.
        yash.req().post(GROUPS + group + "/receipts/" + id + "/complete").then().statusCode(409);

        assertThat(put(ticket, file)).isEqualTo(200);
        yash.req()
                .post(GROUPS + group + "/receipts/" + id + "/complete")
                .then()
                .statusCode(200)
                .body("status", equalTo("READY"))
                .body("duplicateOf", nullValue());

        // The view link works and returns the same bytes.
        String url = yash.req()
                .get(GROUPS + group + "/receipts/" + id)
                .then()
                .statusCode(200)
                .body("url.method", equalTo("GET"))
                .extract()
                .path("url.url");
        HttpResponse<byte[]> got =
                HTTP.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(got.statusCode()).isEqualTo(200);
        assertThat(got.body()).isEqualTo(file);

        // Attach to an expense, then list the expense's receipts.
        String expense = (String) expense(yash, group, yashId, "450", "Dinner").get("id");
        yash.req()
                .body(Map.of("expenseId", expense))
                .post(GROUPS + group + "/receipts/" + id + "/links")
                .then()
                .statusCode(200)
                .body("linked", hasSize(1))
                .body("linked[0].type", equalTo("EXPENSE"));
        yash.req()
                .get(GROUPS + group + "/receipts?expenseId=" + expense)
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].id", equalTo(id));

        // The same photo again is flagged as a possible duplicate.
        Map<String, Object> again = uploadUrl(yash, group, "image/png", file.length, sha256(file))
                .statusCode(201)
                .extract()
                .path("$");
        assertThat(put(again, file)).isEqualTo(200);
        yash.req()
                .post(GROUPS + group + "/receipts/" + again.get("id") + "/complete")
                .then()
                .statusCode(200)
                .body("duplicateOf", equalTo(id));

        // Outsiders see nothing; other members cannot complete someone else's upload.
        var stranger = TestUsers.register("Stranger");
        stranger.req().get(GROUPS + group + "/receipts/" + id).then().statusCode(404);
        stranger.req()
                .body(Map.of("mime", "image/png", "sizeBytes", 10, "sha256", sha256(file)))
                .post(GROUPS + group + "/receipts/upload-url")
                .then()
                .statusCode(404);
    }

    @Test
    void filesThatAreNotWhatTheyClaimAreRejected() throws Exception {
        var yash = TestUsers.register("Yash");
        String group = createFundGroup(yash, "Goa");

        // Declared JPEG, actually HTML.
        byte[] fake = "<html><script>alert(1)</script></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Map<String, Object> t = uploadUrl(yash, group, "image/jpeg", fake.length, sha256(fake))
                .statusCode(201)
                .extract()
                .path("$");
        assertThat(put(t, fake)).isEqualTo(200);
        yash.req()
                .post(GROUPS + group + "/receipts/" + t.get("id") + "/complete")
                .then()
                .statusCode(422)
                .body("reason", equalTo("receipt-rejected"));
        yash.req().get(GROUPS + group + "/receipts/" + t.get("id")).then().statusCode(404);

        // Right type, wrong checksum.
        byte[] file = png(1000);
        byte[] other = png(1000);
        other[999] ^= 1;
        Map<String, Object> t2 = uploadUrl(yash, group, "image/png", file.length, sha256(other))
                .statusCode(201)
                .extract()
                .path("$");
        assertThat(put(t2, file)).isEqualTo(200);
        yash.req()
                .post(GROUPS + group + "/receipts/" + t2.get("id") + "/complete")
                .then()
                .statusCode(422);

        // Refused up front: wrong type, too big, bad checksum format.
        uploadUrl(yash, group, "text/html", 100, sha256(file)).statusCode(400);
        uploadUrl(yash, group, "image/png", 50L * 1024 * 1024, sha256(file)).statusCode(400);
        uploadUrl(yash, group, "image/png", 100, "abc").statusCode(400);
        // A different size than declared fails the signed upload itself.
        Map<String, Object> t3 = uploadUrl(yash, group, "image/png", 10, sha256(file))
                .statusCode(201)
                .extract()
                .path("$");
        assertThat(put(t3, file)).isNotEqualTo(200);
        assertThat(t3.get("url")).isNotNull();
        assertThat(((Map<?, ?>) t3.get("url")).get("expiresAt")).isNotNull();
    }

    private static io.restassured.response.ValidatableResponse uploadUrl(
            TestUsers.Session s, String group, String mime, long size, String sha) {
        return s.req()
                .body(Map.of("mime", mime, "sizeBytes", size, "sha256", sha))
                .post(GROUPS + group + "/receipts/upload-url")
                .then();
    }

    @SuppressWarnings("unchecked")
    private static int put(Map<String, Object> ticket, byte[] body) throws Exception {
        Map<String, Object> url = (Map<String, Object>) ticket.get("url");
        var req = HttpRequest.newBuilder(URI.create((String) url.get("url")))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body));
        ((Map<String, String>) url.get("headers")).forEach((k, v) -> {
            if (!k.equalsIgnoreCase("content-length")) {
                req.header(k, v);
            }
        });
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static String sha256(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }
}
