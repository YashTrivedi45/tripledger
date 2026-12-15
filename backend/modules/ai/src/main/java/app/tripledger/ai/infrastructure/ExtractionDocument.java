package app.tripledger.ai.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/**
 * An assistant extraction. The model's reading, the open question and the draft are kept as JSON text: they are
 * drafts for a person to check, never balances. {@code type} and {@code amount} are copied out for queries and
 * support.
 */
@MongoEntity(collection = "ai_extractions")
public class ExtractionDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId messageId;
    public int index;
    public ObjectId speakerMemberId;
    public String text;
    public String status;
    public String type;
    public BigDecimal amount;
    public String intentJson;
    public Map<String, String> answers;
    public String questionJson;
    public String draftKind;
    public String draftJson;
    public boolean checkNeeded;
    public String reasonCode;
    public String note;
    public ObjectId cardMessageId;
    public int step;
    public String resultType;
    public ObjectId resultId;
    public String model;
    public int attempts;
    public Instant nextAttemptAt;
    public ObjectId closedByMemberId;
    public Instant closedAt;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;
}
