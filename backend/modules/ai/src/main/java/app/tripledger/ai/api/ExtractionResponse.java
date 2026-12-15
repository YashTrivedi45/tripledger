package app.tripledger.ai.api;

import app.tripledger.ai.application.Extraction;
import app.tripledger.ai.application.ExtractionService;
import app.tripledger.ai.domain.Plan;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** An assistant card's state: the question or proposal and what the caller may do with it. Money is a string. */
public record ExtractionResponse(
        String id,
        String messageId,
        String cardMessageId,
        int index,
        String status,
        Person speaker,
        Question question,
        Proposal proposal,
        boolean checkNeeded,
        String reasonCode,
        String note,
        Result result,
        Actions actions,
        Instant createdAt,
        Instant updatedAt) {

    public record Person(String id, String displayName) {}

    public record Option(String label, String value) {}

    public record Question(String key, String text, List<Option> options, boolean freeText) {}

    /** {@code memberId} null: the common fund. */
    public record Payer(String memberId, String displayName, String amount) {}

    /**
     * {@code kind} EXPENSE or CONTRIBUTION. For an expense, {@code participants} empty means everyone active (or the
     * people in {@code splitValues}).
     */
    public record Proposal(
            String kind,
            String amount,
            String currency,
            String description,
            String category,
            LocalDate expenseDate,
            String splitType,
            List<Payer> payers,
            List<Person> participants,
            Map<String, String> splitValues,
            Person contributor,
            String method,
            String reference) {}

    public record Result(String type, String id, Boolean recorded) {}

    public record Actions(boolean answer, boolean confirm, boolean reject) {}

    static ExtractionResponse from(ExtractionService.View v, String currency) {
        return from(v, currency, null);
    }

    static ExtractionResponse from(ExtractionService.View v, String currency, Boolean recorded) {
        Extraction x = v.extraction();
        Map<String, String> names = v.names();
        Question q = x.question() == null
                ? null
                : new Question(
                        x.question().key(),
                        x.question().text(),
                        x.question().options().stream()
                                .map(o -> new Option(o.label(), o.value()))
                                .toList(),
                        x.question().freeText());
        return new ExtractionResponse(
                x.id().toHexString(),
                x.messageId().toHexString(),
                x.cardMessageId() == null ? null : x.cardMessageId().toHexString(),
                x.index(),
                x.status().name(),
                person(names, x.speakerMemberId().toHexString()),
                q,
                proposal(x.draft(), names, currency),
                x.checkNeeded(),
                x.reasonCode(),
                x.note(),
                x.resultId() == null
                        ? null
                        : new Result(x.resultType(), x.resultId().toHexString(), recorded),
                new Actions(
                        v.actions().answer(), v.actions().confirm(), v.actions().reject()),
                x.createdAt(),
                x.updatedAt());
    }

    private static Proposal proposal(Plan.Draft draft, Map<String, String> names, String currency) {
        return switch (draft) {
            case null -> null;
            case Plan.ExpenseDraft d ->
                new Proposal(
                        "EXPENSE",
                        money(d.amount()),
                        currency,
                        d.description(),
                        d.category(),
                        d.expenseDate(),
                        d.splitType(),
                        d.sources().stream()
                                .map(s -> new Payer(
                                        s.memberId(),
                                        s.memberId() == null
                                                ? "Common fund"
                                                : names.getOrDefault(s.memberId(), "someone"),
                                        money(s.amount())))
                                .toList(),
                        d.participantIds() == null
                                ? List.of()
                                : d.participantIds().stream()
                                        .map(id -> person(names, id))
                                        .toList(),
                        d.splitValues() == null
                                ? Map.of()
                                : d.splitValues().entrySet().stream()
                                        .collect(java.util.stream.Collectors.toMap(
                                                Map.Entry::getKey,
                                                e -> e.getValue().toPlainString())),
                        null,
                        null,
                        null);
            case Plan.ContributionDraft d ->
                new Proposal(
                        "CONTRIBUTION",
                        money(d.amount()),
                        currency,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        Map.of(),
                        person(names, d.memberId()),
                        d.method(),
                        d.reference());
        };
    }

    private static Person person(Map<String, String> names, String id) {
        return new Person(id, names.getOrDefault(id, "someone"));
    }

    private static String money(BigDecimal amount) {
        return amount == null
                ? null
                : amount.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }
}
