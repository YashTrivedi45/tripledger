package app.tripledger.platform.error;

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * Central translation of exceptions into RFC 9457 problem responses. Internal details (stack traces, exception
 * messages of unexpected errors) are logged with an {@code errorId} and never returned to clients.
 */
public class ProblemExceptionMappers {

    private static final Logger LOG = Logger.getLogger(ProblemExceptionMappers.class);

    @ServerExceptionMapper
    public Response mapApiException(ApiException e, UriInfo uri) {
        Problem problem = Problem.of(e.code(), e.getMessage(), path(uri)).withExtensions(e.extensions());
        Response.ResponseBuilder response = builder(problem);
        if (e.code() == ErrorCode.UNAUTHORIZED) {
            response.header("WWW-Authenticate", "Bearer");
        }
        Object retryAfter = e.extensions().get("retryAfterSeconds");
        if (retryAfter != null) {
            response.header("Retry-After", retryAfter.toString());
        }
        return response.build();
    }

    /** Missing, expired or invalid access token (requires quarkus.http.auth.proactive=false). */
    @ServerExceptionMapper({
        io.quarkus.security.UnauthorizedException.class,
        io.quarkus.security.AuthenticationFailedException.class
    })
    public Response mapUnauthenticated(RuntimeException e, UriInfo uri) {
        return builder(Problem.of(ErrorCode.UNAUTHORIZED, "Sign in to continue", path(uri)))
                .header("WWW-Authenticate", "Bearer")
                .build();
    }

    @ServerExceptionMapper
    public Response mapForbidden(io.quarkus.security.ForbiddenException e, UriInfo uri) {
        return build(Problem.of(ErrorCode.FORBIDDEN, "You are not allowed to do this", path(uri)));
    }

    @ServerExceptionMapper
    public Response mapConstraintViolation(ConstraintViolationException e, UriInfo uri) {
        List<Problem.Violation> violations = e.getConstraintViolations().stream()
                .map(v -> new Problem.Violation(fieldName(v), v.getMessage()))
                .sorted(Comparator.comparing(Problem.Violation::field))
                .toList();
        Problem problem = Problem.of(ErrorCode.VALIDATION_FAILED, "One or more fields are invalid", path(uri))
                .withViolations(violations);
        return build(problem);
    }

    @ServerExceptionMapper
    public Response mapJsonProcessing(JsonProcessingException e, UriInfo uri) {
        return build(Problem.of(ErrorCode.MALFORMED_REQUEST, "Request body is not valid JSON", path(uri)));
    }

    @ServerExceptionMapper
    public Response mapWebApplication(WebApplicationException e, UriInfo uri) {
        int status = e.getResponse().getStatus();
        ErrorCode code = ErrorCode.fromStatus(status);
        if (status >= 500) {
            return internal(e, uri);
        }
        Problem base = Problem.of(code, code.title(), path(uri));
        // keep the framework's real status (e.g. 405, 415) even when no dedicated ErrorCode exists
        Problem problem = new Problem(
                base.type(), base.title(), status, base.detail(), base.instance(), base.code(), null, List.of(), null);
        return build(problem);
    }

    @ServerExceptionMapper
    public Response mapUnexpected(Throwable e, UriInfo uri) {
        return internal(e, uri);
    }

    private Response internal(Throwable e, UriInfo uri) {
        String errorId = UUID.randomUUID().toString();
        LOG.errorf(e, "Unhandled error [errorId=%s] on %s", errorId, path(uri));
        Problem problem = Problem.of(ErrorCode.INTERNAL, "An unexpected error occurred", path(uri))
                .withErrorId(errorId);
        return build(problem);
    }

    private static Response build(Problem problem) {
        return builder(problem).build();
    }

    private static Response.ResponseBuilder builder(Problem problem) {
        return Response.status(problem.status()).type(Problem.MEDIA_TYPE).entity(problem);
    }

    private static String path(UriInfo uri) {
        return uri == null ? null : uri.getRequestUri().getRawPath();
    }

    /** Turns {@code create.arg0.email} into {@code email}. */
    private static String fieldName(ConstraintViolation<?> v) {
        String p = v.getPropertyPath().toString();
        String[] parts = p.split("\\.");
        if (parts.length >= 3) {
            return String.join(".", java.util.Arrays.copyOfRange(parts, 2, parts.length));
        }
        return parts[parts.length - 1];
    }
}
