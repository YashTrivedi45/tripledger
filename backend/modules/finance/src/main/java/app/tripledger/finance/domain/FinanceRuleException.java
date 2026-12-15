package app.tripledger.finance.domain;

/** A business rule was violated by the input. {@code code} is stable and machine-readable. */
public class FinanceRuleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String code;
    private final String field;

    public FinanceRuleException(String code, String field, String message) {
        super(message);
        this.code = code;
        this.field = field;
    }

    public String code() {
        return code;
    }

    /** The request field at fault, if any. */
    public String field() {
        return field;
    }
}
