package app.tripledger.ai.application;

import app.tripledger.ai.domain.Intent;
import java.time.LocalDate;
import java.util.List;

/**
 * Reads the money transactions in one chat message. The result is only a reading: amounts, names and types are
 * checked against the text and the group's records before anything is shown, and nothing reaches the ledger until a
 * person confirms it.
 */
public interface TransactionExtractor {

    /** False when no model is configured (for example, no API key); messages are then left alone. */
    boolean available();

    Result extract(Request request) throws ExtractorException;

    /** A member as the model may see them: a name and nicknames, never an id. */
    record Person(String displayName, List<String> aliases) {}

    record Request(
            String text,
            String speakerName,
            List<Person> members,
            String custodianName,
            boolean fundEnabled,
            String currency,
            LocalDate today) {}

    /** {@code refused}: the model declined to read the message; treated like a message with no transaction. */
    record Result(List<Intent> intents, String model, long inputTokens, long outputTokens, boolean refused) {}

    /** {@code retryable}: a timeout, overload or rate limit, worth trying again later. */
    class ExtractorException extends Exception {
        private static final long serialVersionUID = 1L;
        private final boolean retryable;

        public ExtractorException(String message, boolean retryable, Throwable cause) {
            super(message, cause);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
