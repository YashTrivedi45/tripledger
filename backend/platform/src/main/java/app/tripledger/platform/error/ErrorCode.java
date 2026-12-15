package app.tripledger.platform.error;

/**
 * Stable, client-facing error codes. The {@code slug} becomes the RFC 9457 {@code type} URI, so never rename an
 * existing slug once released; add a new code instead.
 */
public enum ErrorCode {
    VALIDATION_FAILED(400, "validation-failed", "Request validation failed"),
    MALFORMED_REQUEST(400, "malformed-request", "Malformed request"),
    UNAUTHORIZED(401, "unauthorized", "Authentication required"),
    FORBIDDEN(403, "forbidden", "Not allowed"),
    NOT_FOUND(404, "not-found", "Resource not found"),
    CONFLICT(409, "conflict", "Conflicting state"),
    IDEMPOTENCY_KEY_REUSED(409, "idempotency-key-reused", "Idempotency key reused with a different request"),
    PRECONDITION_FAILED(412, "precondition-failed", "Resource version does not match"),
    UNPROCESSABLE(422, "unprocessable", "Request cannot be processed"),
    RATE_LIMITED(429, "rate-limited", "Too many requests"),
    INTERNAL(500, "internal-error", "Unexpected server error"),
    SERVICE_UNAVAILABLE(503, "service-unavailable", "Service temporarily unavailable");

    public static final String TYPE_PREFIX = "https://tripledger.app/errors/";

    private final int status;
    private final String slug;
    private final String title;

    ErrorCode(int status, String slug, String title) {
        this.status = status;
        this.slug = slug;
        this.title = title;
    }

    public int status() {
        return status;
    }

    public String slug() {
        return slug;
    }

    public String title() {
        return title;
    }

    public String typeUri() {
        return TYPE_PREFIX + slug;
    }

    /** Best-effort mapping from an HTTP status raised by the framework (e.g. 404 for an unknown route). */
    public static ErrorCode fromStatus(int status) {
        return switch (status) {
            case 400 -> MALFORMED_REQUEST;
            case 401 -> UNAUTHORIZED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 409 -> CONFLICT;
            case 412 -> PRECONDITION_FAILED;
            case 422 -> UNPROCESSABLE;
            case 429 -> RATE_LIMITED;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> status >= 500 ? INTERNAL : MALFORMED_REQUEST;
        };
    }
}
