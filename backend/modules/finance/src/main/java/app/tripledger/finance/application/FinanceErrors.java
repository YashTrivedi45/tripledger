package app.tripledger.finance.application;

import app.tripledger.finance.domain.FinanceRuleException;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import java.util.List;
import java.util.Map;

/** Problem responses for finance rules, with a stable machine-readable {@code reason}. */
public final class FinanceErrors {

    private FinanceErrors() {}

    public static ApiException invalid(FinanceRuleException e) {
        String field = e.field() == null ? "body" : e.field();
        return new ApiException(
                ErrorCode.VALIDATION_FAILED,
                e.getMessage(),
                Map.of(
                        "reason", e.code(),
                        "violations", List.of(Map.of("field", field, "message", e.getMessage()))));
    }

    public static ApiException invalid(String field, String reason, String message) {
        return invalid(new FinanceRuleException(reason, field, message));
    }

    public static ApiException conflict(String reason, String message) {
        return new ApiException(ErrorCode.CONFLICT, message, Map.of("reason", reason));
    }

    public static ApiException fundInsufficient(java.math.BigDecimal available) {
        return new ApiException(
                ErrorCode.CONFLICT,
                "The common fund has only " + available.toPlainString() + ". Pay the rest personally (split the"
                        + " payment between the fund and a person).",
                Map.of("reason", "fund-insufficient", "fundBalance", available.toPlainString()));
    }

    public static ApiException stale() {
        return new ApiException(
                ErrorCode.CONFLICT,
                "Someone else changed this first. Reload and try again.",
                Map.of("reason", "stale"));
    }
}
