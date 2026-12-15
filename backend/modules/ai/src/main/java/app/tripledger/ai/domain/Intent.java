package app.tripledger.ai.domain;

import java.util.List;
import java.util.Set;

/**
 * One transaction as the model read it, before anything is trusted. Names are as written ({@code payerMention}); the
 * model's member ids are only hints. Amounts are strings, checked against the text by {@link AmountParser}.
 */
public record Intent(
        TxType type,
        String amount,
        String payerMention,
        String payerMemberId,
        boolean payerIsSpeaker,
        ParticipantsMode participantsMode,
        List<String> participantMentions,
        String splitType,
        List<SplitValue> splitValues,
        String category,
        String description,
        Funding funding,
        String paymentMethod,
        String expenseDate,
        String reference,
        Set<Ambiguity> ambiguities,
        double confidence) {

    public enum ParticipantsMode {
        ALL_ACTIVE,
        LISTED,
        ALL_EXCEPT,
        UNSPECIFIED
    }

    public enum Funding {
        PERSONAL,
        FUND,
        UNSPECIFIED
    }

    /** Points the model was unsure about; each one makes the planner ask instead of guessing. */
    public enum Ambiguity {
        TYPE_UNCLEAR,
        AMOUNT_UNCLEAR,
        PAYER_UNCLEAR,
        PARTICIPANTS_UNCLEAR,
        FUNDING_UNCLEAR
    }

    /** An EXACT amount, percentage or share weight for the person written as {@code mention}. */
    public record SplitValue(String mention, String value) {}

    public Intent {
        participantMentions = participantMentions == null ? List.of() : List.copyOf(participantMentions);
        splitValues = splitValues == null ? List.of() : List.copyOf(splitValues);
        ambiguities = ambiguities == null ? Set.of() : Set.copyOf(ambiguities);
        participantsMode = participantsMode == null ? ParticipantsMode.UNSPECIFIED : participantsMode;
        funding = funding == null ? Funding.UNSPECIFIED : funding;
        type = type == null ? TxType.NOT_FINANCIAL : type;
    }
}
