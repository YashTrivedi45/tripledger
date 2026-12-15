package app.tripledger.ai.infrastructure;

import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.TxType;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;

/** The JSON the model must return (structured output). Unknown text fields are empty strings, never guesses. */
public record ExtractionOutput(
        @JsonPropertyDescription("Every money transaction stated in the message, in order. Empty if there is none.")
        List<Transaction> transactions) {

    public record Transaction(
            @JsonPropertyDescription("What kind of transaction this is.")
            TxType type,

            @JsonPropertyDescription(
                    "The total amount exactly as a plain number with up to 2 decimals (e.g. 1500 or 450.50),"
                            + " converting words like 1.5k, 2 lakh, dedh hazaar. Empty if no amount is stated.")
            String amount,

            @JsonPropertyDescription(
                    "Who paid or contributed, written as in the message (e.g. 'Ankit bhai'). Empty if not stated"
                            + " or if it is the sender.")
            String payerMention,

            @JsonPropertyDescription("True when the sender paid or contributed (I, me, maine, mera...).")
            boolean payerIsSpeaker,

            @JsonPropertyDescription(
                    "Who shares the expense: ALL_ACTIVE (everyone/sab), LISTED (only the people named),"
                            + " ALL_EXCEPT (everyone except the people named), UNSPECIFIED.")
            Intent.ParticipantsMode participantsMode,

            @JsonPropertyDescription("The people named for LISTED or ALL_EXCEPT, as written. May include 'me'.")
            List<String> participantMentions,

            @JsonPropertyDescription("EQUAL unless the message gives exact amounts, percentages or shares:"
                    + " EXACT, PERCENTAGE or SHARES.")
            String splitType,

            @JsonPropertyDescription("For EXACT, PERCENTAGE or SHARES only: the value for each person.")
            List<Intent.SplitValue> splitValues,

            @JsonPropertyDescription("One of ACCOMMODATION, FOOD, TRANSPORT, ACTIVITY, SHOPPING, FUEL, TICKETS, MISC.")
            String category,

            @JsonPropertyDescription("A short description in English, at most 60 characters, e.g. 'Dinner at Ambrai'.")
            String description,

            @JsonPropertyDescription("FUND when paid from the common fund/pool/kitty, PERSONAL when the payer's own"
                    + " money is stated, otherwise UNSPECIFIED.")
            Intent.Funding funding,

            @JsonPropertyDescription("UPI, CASH, BANK, CARD or empty.")
            String paymentMethod,

            @JsonPropertyDescription("Date as YYYY-MM-DD only if the message states one (kal = yesterday), else empty.")
            String expenseDate,

            @JsonPropertyDescription("A UPI/UTR/transaction reference number if one is written, else empty.")
            String reference,

            @JsonPropertyDescription("Each point you are unsure about. Never guess instead of listing it.")
            List<Intent.Ambiguity> ambiguities,

            @JsonPropertyDescription("How sure you are of this reading overall, from 0 to 1.")
            double confidence) {

        Intent toIntent() {
            return new Intent(
                    type,
                    amount,
                    blankToNull(payerMention),
                    null,
                    payerIsSpeaker,
                    participantsMode,
                    participantMentions,
                    blankToNull(splitType),
                    splitValues,
                    blankToNull(category),
                    blankToNull(description),
                    funding,
                    blankToNull(paymentMethod),
                    blankToNull(expenseDate),
                    blankToNull(reference),
                    ambiguities == null ? null : java.util.Set.copyOf(ambiguities),
                    Math.max(0, Math.min(1, confidence)));
        }

        private static String blankToNull(String s) {
            return s == null || s.isBlank() ? null : s.strip();
        }
    }
}
