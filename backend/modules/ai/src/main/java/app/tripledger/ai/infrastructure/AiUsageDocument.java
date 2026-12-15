package app.tripledger.ai.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** Model calls and tokens of one group on one UTC day; {@code id} is {@code <groupId>:<yyyy-mm-dd>}. */
@MongoEntity(collection = "ai_usage")
public class AiUsageDocument {

    @BsonId
    public String id;

    public ObjectId groupId;
    public String day;
    public long calls;
    public long inputTokens;
    public long outputTokens;
}
