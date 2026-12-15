package app.tripledger.ai.application;

import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.Plan;
import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * One transaction read from a chat message ({@code index} counts transactions within the message), with the questions
 * asked, the answers given and the current proposal. It is a draft: it never changes balances itself.
 *
 * @param step the number of cards posted so far; each card has its own chat message
 * @param reasonCode why it was skipped, failed, cancelled, unsupported or rejected
 * @param note the text shown for an unsupported transaction, or the rejection reason
 */
public record Extraction(
        ObjectId id,
        ObjectId groupId,
        ObjectId messageId,
        int index,
        ObjectId speakerMemberId,
        String text,
        ExtractionStatus status,
        Intent intent,
        Map<String, String> answers,
        Plan.Question question,
        Plan.Draft draft,
        boolean checkNeeded,
        String reasonCode,
        String note,
        ObjectId cardMessageId,
        int step,
        String resultType,
        ObjectId resultId,
        String model,
        int attempts,
        Instant nextAttemptAt,
        ObjectId closedByMemberId,
        Instant closedAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String RESULT_EXPENSE = "EXPENSE";
    public static final String RESULT_CONTRIBUTION = "CONTRIBUTION";

    public Extraction {
        answers = answers == null ? Map.of() : Map.copyOf(answers);
    }

    public static Extraction pending(
            ObjectId groupId, ObjectId messageId, int index, ObjectId speaker, String text, Instant now) {
        return new Extraction(
                new ObjectId(),
                groupId,
                messageId,
                index,
                speaker,
                text,
                ExtractionStatus.PENDING,
                null,
                Map.of(),
                null,
                null,
                false,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                0,
                now,
                null,
                null,
                now,
                now,
                1);
    }

    /** A copy for the next stored version. */
    Builder next(Instant now) {
        return new Builder(this, now);
    }

    static final class Builder {
        private final Extraction base;
        private final Instant now;
        ExtractionStatus status;
        Intent intent;
        Map<String, String> answers;
        Plan.Question question;
        Plan.Draft draft;
        boolean checkNeeded;
        String reasonCode;
        String note;
        ObjectId cardMessageId;
        int step;
        String resultType;
        ObjectId resultId;
        String model;
        int attempts;
        Instant nextAttemptAt;
        ObjectId closedByMemberId;
        Instant closedAt;

        private Builder(Extraction e, Instant now) {
            this.base = e;
            this.now = now;
            status = e.status;
            intent = e.intent;
            answers = e.answers;
            question = e.question;
            draft = e.draft;
            checkNeeded = e.checkNeeded;
            reasonCode = e.reasonCode;
            note = e.note;
            cardMessageId = e.cardMessageId;
            step = e.step;
            resultType = e.resultType;
            resultId = e.resultId;
            model = e.model;
            attempts = e.attempts;
            nextAttemptAt = e.nextAttemptAt;
            closedByMemberId = e.closedByMemberId;
            closedAt = e.closedAt;
        }

        Extraction base() {
            return base;
        }

        Extraction build() {
            return new Extraction(
                    base.id,
                    base.groupId,
                    base.messageId,
                    base.index,
                    base.speakerMemberId,
                    base.text,
                    status,
                    intent,
                    answers,
                    question,
                    draft,
                    checkNeeded,
                    reasonCode,
                    note,
                    cardMessageId,
                    step,
                    resultType,
                    resultId,
                    model,
                    attempts,
                    nextAttemptAt,
                    closedByMemberId,
                    closedAt,
                    base.createdAt,
                    now,
                    base.version + 1);
        }
    }
}
