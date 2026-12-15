package app.tripledger.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

/** Boots the whole application against a real MongoDB replica set (Dev Services / Testcontainers). */
@QuarkusTest
class PlatformSmokeTest {

    @Test
    void readinessIncludesMongo() {
        given().when()
                .get("/q/health/ready")
                .then()
                .statusCode(200)
                .body("status", equalTo("UP"))
                .body("checks.name", hasItems(containsString("MongoDB")));
    }

    @Test
    void metaEndpoint() {
        given().when()
                .get("/api/v1/meta")
                .then()
                .statusCode(200)
                .body("name", equalTo("tripledger-api"))
                .body("apiVersion", equalTo(1))
                .body("version", notNullValue())
                .body("serverTime", notNullValue());
    }

    @Test
    void openApiDocumentIsServed() {
        given().accept("application/json")
                .when()
                .get("/q/openapi")
                .then()
                .statusCode(200)
                .body("info.title", equalTo("TripLedger API"))
                .body("paths", org.hamcrest.Matchers.hasKey("/api/v1/meta"));
    }

    @Test
    void unknownRouteReturnsProblemJson() {
        given().when()
                .get("/api/v1/does-not-exist")
                .then()
                .statusCode(404)
                .contentType("application/problem+json")
                .body("type", equalTo("https://tripledger.app/errors/not-found"))
                .body("status", equalTo(404))
                .body("instance", equalTo("/api/v1/does-not-exist"));
    }

    @Test
    void validationErrorsListFields() {
        given().contentType(ContentType.JSON)
                .body("{\"name\":\"\",\"amount\":-5}")
                .when()
                .post("/api/v1/__test/problems/validate")
                .then()
                .statusCode(400)
                .contentType("application/problem+json")
                .body("code", equalTo("validation-failed"))
                .body("violations.field", hasItems("name", "amount"));
    }

    @Test
    void malformedJsonIsA400() {
        given().contentType(ContentType.JSON)
                .body("{not json")
                .when()
                .post("/api/v1/__test/problems/validate")
                .then()
                .statusCode(400)
                .contentType("application/problem+json");
    }

    @Test
    void apiExceptionCarriesCodeAndExtensions() {
        given().when()
                .get("/api/v1/__test/problems/api-error")
                .then()
                .statusCode(409)
                .contentType("application/problem+json")
                .body("code", equalTo("conflict"))
                .body("detail", equalTo("Expense already confirmed"))
                .body("expenseId", equalTo("abc"));
    }

    @Test
    void unexpectedErrorsDoNotLeakInternals() {
        given().when()
                .get("/api/v1/__test/problems/boom")
                .then()
                .statusCode(500)
                .contentType("application/problem+json")
                .body("code", equalTo("internal-error"))
                .body("errorId", notNullValue())
                .body(not(containsString("secret internal detail")));
    }
}
