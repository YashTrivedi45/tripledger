package app.tripledger.ai.infrastructure;

import app.tripledger.ai.application.Extraction;
import app.tripledger.ai.application.ExtractionRepository;
import app.tripledger.ai.application.ExtractionStatus;
import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.Plan;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoExtractionRepository implements ExtractionRepository {

    static final ObjectMapper JSON = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private static final String EXPENSE = "EXPENSE";
    private static final String CONTRIBUTION = "CONTRIBUTION";

    private final MongoCollection<ExtractionDocument> extractions;

    MongoExtractionRepository(Collections collections) {
        this.extractions = collections.of(ExtractionDocument.class);
    }

    @Override
    public Extraction insert(Extraction e) {
        try {
            MongoTx.insert(extractions, toDocument(e));
        } catch (RuntimeException ex) {
            if (MongoErrors.duplicateKey(ex).isPresent()) {
                throw new DuplicateException();
            }
            throw ex;
        }
        return e;
    }

    @Override
    public Optional<Extraction> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(MongoTx.findOne(
                        extractions, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoExtractionRepository::toExtraction);
    }

    @Override
    public Optional<Extraction> findById(ObjectId id) {
        return Optional.ofNullable(MongoTx.findOne(extractions, Filters.eq("_id", id)))
                .map(MongoExtractionRepository::toExtraction);
    }

    @Override
    public Optional<Extraction> updateIfVersion(Extraction e) {
        ExtractionDocument saved = MongoTx.findOneAndReplace(
                extractions,
                Filters.and(
                        Filters.eq("_id", e.id()),
                        Filters.eq("groupId", e.groupId()),
                        Filters.eq("version", e.version() - 1)),
                toDocument(e));
        return saved == null ? Optional.empty() : Optional.of(e);
    }

    @Override
    public List<Extraction> list(ObjectId groupId, List<ExtractionStatus> statuses, int limit) {
        Bson filter = statuses == null || statuses.isEmpty()
                ? Filters.eq("groupId", groupId)
                : Filters.and(
                        Filters.eq("groupId", groupId),
                        Filters.in("status", statuses.stream().map(Enum::name).toList()));
        return MongoTx.find(extractions, filter)
                .sort(Sorts.descending("_id"))
                .limit(limit)
                .map(MongoExtractionRepository::toExtraction)
                .into(new ArrayList<>());
    }

    @Override
    public List<Extraction> proposedSince(ObjectId groupId, Instant since) {
        return MongoTx.find(
                        extractions,
                        Filters.and(
                                Filters.eq("groupId", groupId),
                                Filters.eq("status", ExtractionStatus.PROPOSED.name()),
                                Filters.gte("createdAt", since)))
                .limit(200)
                .map(MongoExtractionRepository::toExtraction)
                .into(new ArrayList<>());
    }

    @Override
    public List<Extraction> due(Instant now, int limit) {
        return MongoTx.find(
                        extractions,
                        Filters.and(
                                Filters.eq("status", ExtractionStatus.PENDING.name()),
                                Filters.lte("nextAttemptAt", now)))
                .sort(Sorts.ascending("nextAttemptAt"))
                .limit(limit)
                .map(MongoExtractionRepository::toExtraction)
                .into(new ArrayList<>());
    }

    // ---- mapping -------------------------------------------------------------------------------------------------

    static ExtractionDocument toDocument(Extraction e) {
        ExtractionDocument d = new ExtractionDocument();
        d.id = e.id();
        d.groupId = e.groupId();
        d.messageId = e.messageId();
        d.index = e.index();
        d.speakerMemberId = e.speakerMemberId();
        d.text = e.text();
        d.status = e.status().name();
        d.type = e.intent() == null ? null : e.intent().type().name();
        d.amount = amountOf(e);
        d.intentJson = write(e.intent());
        d.answers = e.answers().isEmpty() ? null : e.answers();
        d.questionJson = write(e.question());
        if (e.draft() instanceof Plan.ExpenseDraft x) {
            d.draftKind = EXPENSE;
            d.draftJson = write(x);
        } else if (e.draft() instanceof Plan.ContributionDraft x) {
            d.draftKind = CONTRIBUTION;
            d.draftJson = write(x);
        }
        d.checkNeeded = e.checkNeeded();
        d.reasonCode = e.reasonCode();
        d.note = e.note();
        d.cardMessageId = e.cardMessageId();
        d.step = e.step();
        d.resultType = e.resultType();
        d.resultId = e.resultId();
        d.model = e.model();
        d.attempts = e.attempts();
        d.nextAttemptAt = e.nextAttemptAt();
        d.closedByMemberId = e.closedByMemberId();
        d.closedAt = e.closedAt();
        d.createdAt = e.createdAt();
        d.updatedAt = e.updatedAt();
        d.version = e.version();
        return d;
    }

    static Extraction toExtraction(ExtractionDocument d) {
        Plan.Draft draft = null;
        if (EXPENSE.equals(d.draftKind)) {
            draft = read(d.draftJson, Plan.ExpenseDraft.class);
        } else if (CONTRIBUTION.equals(d.draftKind)) {
            draft = read(d.draftJson, Plan.ContributionDraft.class);
        }
        return new Extraction(
                d.id,
                d.groupId,
                d.messageId,
                d.index,
                d.speakerMemberId,
                d.text,
                ExtractionStatus.valueOf(d.status),
                read(d.intentJson, Intent.class),
                d.answers,
                read(d.questionJson, Plan.Question.class),
                draft,
                d.checkNeeded,
                d.reasonCode,
                d.note,
                d.cardMessageId,
                d.step,
                d.resultType,
                d.resultId,
                d.model,
                d.attempts,
                d.nextAttemptAt,
                d.closedByMemberId,
                d.closedAt,
                d.createdAt,
                d.updatedAt,
                d.version);
    }

    private static BigDecimal amountOf(Extraction e) {
        if (e.draft() instanceof Plan.ExpenseDraft x) {
            return x.amount();
        }
        if (e.draft() instanceof Plan.ContributionDraft x) {
            return x.amount();
        }
        return null;
    }

    private static String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot store " + value.getClass().getSimpleName(), e);
        }
    }

    private static <T> T read(String json, Class<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return JSON.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read stored " + type.getSimpleName(), e);
        }
    }
}
