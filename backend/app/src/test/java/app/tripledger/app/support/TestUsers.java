package app.tripledger.app.support;

import static io.restassured.RestAssured.given;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;

/** Helpers for creating signed-in users in API tests. */
public final class TestUsers {

    public static final String PASSWORD = "udaipur-trip-2026";

    private TestUsers() {}

    public record Session(String userId, String email, String accessToken, String refreshToken) {

        /** A request carrying this user's access token. */
        public RequestSpecification req() {
            return given().contentType(ContentType.JSON).auth().oauth2(accessToken);
        }
    }

    public static String uniqueEmail(String name) {
        return name.toLowerCase().replace(' ', '.') + "."
                + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
    }

    public static Session register(String displayName) {
        return register(displayName, uniqueEmail(displayName));
    }

    public static Session register(String displayName, String email) {
        Response r = given().contentType(ContentType.JSON)
                .body(Map.of("email", email, "password", PASSWORD, "displayName", displayName))
                .post("/api/v1/auth/register")
                .then()
                .statusCode(201)
                .extract()
                .response();
        return new Session(r.path("user.id"), email, r.path("accessToken"), r.path("refreshToken"));
    }
}
