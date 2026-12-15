package app.tripledger.platform.error;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

/**
 * RFC 9457 problem details body ({@code application/problem+json}).
 *
 * @param code stable machine-readable code (same as the last segment of {@code type})
 * @param errorId correlation id for 5xx errors so support can find the server log entry
 * @param violations per-field validation problems, if any
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record Problem(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        String errorId,
        List<Violation> violations,
        @com.fasterxml.jackson.annotation.JsonIgnore Map<String, Object> extensions) {

    public static final String MEDIA_TYPE = "application/problem+json";

    public record Violation(String field, String message) {}

    public static Problem of(ErrorCode code, String detail, String instance) {
        return new Problem(
                code.typeUri(), code.title(), code.status(), detail, instance, code.slug(), null, List.of(), Map.of());
    }

    public Problem withErrorId(String id) {
        return new Problem(type, title, status, detail, instance, code, id, violations, extensions);
    }

    public Problem withViolations(List<Violation> v) {
        return new Problem(type, title, status, detail, instance, code, errorId, List.copyOf(v), extensions);
    }

    public Problem withExtensions(Map<String, Object> ext) {
        return new Problem(type, title, status, detail, instance, code, errorId, violations, Map.copyOf(ext));
    }

    /** Extension members are serialized at the top level, as RFC 9457 specifies. */
    @JsonAnyGetter
    public Map<String, Object> extensionMembers() {
        return extensions == null ? Map.of() : extensions;
    }
}
