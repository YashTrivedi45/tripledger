package app.tripledger.app.identity;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class AuthFlowTest {

    @Test
    void registerReturnsSessionAndProfileWithoutSecrets() {
        String email = TestUsers.uniqueEmail("Yash");
        given().contentType(ContentType.JSON)
                .body(Map.of(
                        "email",
                        "  " + email.toUpperCase() + " ",
                        "password",
                        TestUsers.PASSWORD,
                        "displayName",
                        "  Yash  "))
                .post("/api/v1/auth/register")
                .then()
                .statusCode(201)
                .body("tokenType", equalTo("Bearer"))
                .body("expiresIn", equalTo(900))
                .body("accessToken", notNullValue())
                .body("refreshToken", startsWith("rt_"))
                .body("user.email", equalTo(email))
                .body("user.displayName", equalTo("Yash"))
                .body("user.passwordHash", nullValue());
    }

    @Test
    void duplicateEmailIsAConflict() {
        var s = TestUsers.register("Ankit");
        given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", TestUsers.PASSWORD, "displayName", "Other"))
                .post("/api/v1/auth/register")
                .then()
                .statusCode(409)
                .body("field", equalTo("email"));
    }

    @Test
    void registrationValidation() {
        given().contentType(ContentType.JSON)
                .body(Map.of("email", "not-an-email", "password", TestUsers.PASSWORD, "displayName", "X"))
                .post("/api/v1/auth/register")
                .then()
                .statusCode(400)
                .body("violations.field", hasItem("email"));
        given().contentType(ContentType.JSON)
                .body(Map.of("email", TestUsers.uniqueEmail("x"), "password", "short", "displayName", "X"))
                .post("/api/v1/auth/register")
                .then()
                .statusCode(400)
                .body("violations.field", hasItem("password"));
    }

    @Test
    void loginWithCorrectAndWrongPassword() {
        var s = TestUsers.register("Kedar");
        given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", TestUsers.PASSWORD))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(200)
                .body("user.id", equalTo(s.userId()));

        // Same message for wrong password and unknown email (no account enumeration)
        String wrong = given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", "wrong-password-123"))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(401)
                .header("WWW-Authenticate", "Bearer")
                .extract()
                .path("detail");
        String unknown = given().contentType(ContentType.JSON)
                .body(Map.of("email", TestUsers.uniqueEmail("nobody"), "password", "wrong-password-123"))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(401)
                .extract()
                .path("detail");
        assertThat(wrong).isEqualTo(unknown);
    }

    @Test
    void repeatedFailedLoginsForOneEmailAreThrottled() {
        var s = TestUsers.register("Parth");
        for (int i = 0; i < 10; i++) {
            given().contentType(ContentType.JSON)
                    .body(Map.of("email", s.email(), "password", "wrong-password-" + i))
                    .post("/api/v1/auth/login")
                    .then()
                    .statusCode(401);
        }
        given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", TestUsers.PASSWORD))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue())
                .body("code", equalTo("rate-limited"));
    }

    @Test
    void protectedEndpointsRequireAValidToken() {
        given().get("/api/v1/me")
                .then()
                .statusCode(401)
                .contentType("application/problem+json")
                .body("code", equalTo("unauthorized"));
        given().auth().oauth2("not.a.jwt").get("/api/v1/me").then().statusCode(401);
    }

    @Test
    void refreshRotatesTokensAndDetectsReuse() {
        var s = TestUsers.register("Mayur");

        String rotated = given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(200)
                .extract()
                .path("refreshToken");
        assertThat(rotated).isNotEqualTo(s.refreshToken());

        // Re-using the old (already rotated) token is treated as theft ...
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
        // ... and revokes the whole session, including the newest token.
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", rotated))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
    }

    @Test
    void logoutEndsOnlyThatSession() {
        var s = TestUsers.register("Bhargav");
        String otherDevice = given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", TestUsers.PASSWORD))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(200)
                .extract()
                .path("refreshToken");

        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/logout")
                .then()
                .statusCode(204);
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", otherDevice))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(200);
    }

    @Test
    void logoutAllEndsEverySession() {
        var s = TestUsers.register("Kishan");
        s.req().post("/api/v1/auth/logout-all").then().statusCode(204);
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
    }

    @Test
    void profileReadAndUpdate() {
        var s = TestUsers.register("Dhruv");
        s.req().get("/api/v1/me").then().statusCode(200).body("displayName", equalTo("Dhruv"));

        s.req()
                .body(Map.of("displayName", "Dhruv P", "upiVpa", "dhruv@okicici", "phone", "+919800000001"))
                .patch("/api/v1/me")
                .then()
                .statusCode(200)
                .body("displayName", equalTo("Dhruv P"))
                .body("upiVpa", equalTo("dhruv@okicici"))
                .body("phone", equalTo("+919800000001"));

        // Empty string clears an optional field; omitted fields stay unchanged
        s.req()
                .body(Map.of("upiVpa", ""))
                .patch("/api/v1/me")
                .then()
                .statusCode(200)
                .body("upiVpa", nullValue())
                .body("displayName", equalTo("Dhruv P"));

        s.req()
                .body(Map.of("upiVpa", "not a vpa"))
                .patch("/api/v1/me")
                .then()
                .statusCode(400)
                .body("violations.field", hasItem("upiVpa"));
    }

    @Test
    void phoneMustBeUnique() {
        var a = TestUsers.register("Dhaval");
        var b = TestUsers.register("Smit");
        String phone = "+9198" + (10_000_000 + (int) (Math.random() * 89_999_999));
        a.req().body(Map.of("phone", phone)).patch("/api/v1/me").then().statusCode(200);
        b.req().body(Map.of("phone", phone)).patch("/api/v1/me").then().statusCode(409);
    }

    @Test
    void changePasswordSignsOutOtherSessions() {
        var s = TestUsers.register("Urvil");
        String otherDevice = given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", TestUsers.PASSWORD))
                .post("/api/v1/auth/login")
                .then()
                .extract()
                .path("refreshToken");

        s.req()
                .body(Map.of("currentPassword", "wrong-password-1", "newPassword", "new-password-2026"))
                .post("/api/v1/me/password")
                .then()
                .statusCode(400);
        s.req()
                .body(Map.of("currentPassword", TestUsers.PASSWORD, "newPassword", "new-password-2026"))
                .post("/api/v1/me/password")
                .then()
                .statusCode(204);

        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", otherDevice))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
        given().contentType(ContentType.JSON)
                .body(Map.of("refreshToken", s.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(200);
        given().contentType(ContentType.JSON)
                .body(Map.of("email", s.email(), "password", "new-password-2026"))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(200);
    }
}
