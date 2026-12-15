package app.tripledger.app;

import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.util.Map;

/** Test-only endpoints that exercise the central error handling. Not packaged into the application. */
@Path("/__test/problems")
public class ProblemTestResource {

    public record Body(@NotBlank String name, @Positive BigDecimal amount) {}

    @POST
    @Path("/validate")
    @Consumes(MediaType.APPLICATION_JSON)
    public String validate(@Valid Body body) {
        return "ok";
    }

    @GET
    @Path("/api-error")
    public String apiError() {
        throw new ApiException(ErrorCode.CONFLICT, "Expense already confirmed", Map.of("expenseId", "abc"));
    }

    @GET
    @Path("/boom")
    public String boom() {
        throw new IllegalStateException("secret internal detail");
    }
}
