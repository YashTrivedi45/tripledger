package app.tripledger.ai.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** What to do with an intent: propose a draft, ask a question, explain why it can't be recorded, or drop it. */
public sealed interface Plan {

    /** A proposal for a person to confirm. {@code checkNeeded}: low model confidence, the card says "please check". */
    record Propose(Draft draft, boolean checkNeeded) implements Plan {}

    record Ask(Question question) implements Plan {}

    /** Not recorded; {@code message} is shown in chat. */
    record Unsupported(String code, String message) implements Plan {}

    /** The member chose not to record it, or to use the form instead. */
    record Cancelled(boolean openForm) implements Plan {}

    /** {@code key} names the answer slot; {@code freeText}: the member may type the answer (amounts). */
    record Question(String key, String text, List<Option> options, boolean freeText) {}

    record Option(String label, String value) {}

    sealed interface Draft {}

    /** A payer: {@code memberId} null means the common fund. */
    record Source(String memberId, BigDecimal amount) {}

    record ExpenseDraft(
            List<Source> sources,
            BigDecimal amount,
            String category,
            String description,
            LocalDate expenseDate,
            String splitType,
            List<String> participantIds,
            Map<String, BigDecimal> splitValues)
            implements Draft {}

    record ContributionDraft(String memberId, BigDecimal amount, String method, String reference) implements Draft {}
}
