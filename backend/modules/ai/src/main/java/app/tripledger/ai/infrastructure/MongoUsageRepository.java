package app.tripledger.ai.infrastructure;

import app.tripledger.ai.application.UsageRepository;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;
import org.bson.types.ObjectId;

/** Counters outside any transaction: a call that happened is counted even if later work rolls back. */
@ApplicationScoped
class MongoUsageRepository implements UsageRepository {

    private final MongoCollection<AiUsageDocument> usage;

    MongoUsageRepository(Collections collections) {
        this.usage = collections.of(AiUsageDocument.class);
    }

    @Override
    public boolean tryConsume(ObjectId groupId, LocalDate day, int limit) {
        String id = key(groupId, day);
        try {
            // Creates the day's counter at 1, or adds one while it is under the limit. At the limit the filter does
            // not match, the upsert tries to insert the same _id and fails: the budget is spent.
            usage.updateOne(
                    Filters.and(Filters.eq("_id", id), Filters.lt("calls", (long) limit)),
                    Updates.combine(
                            Updates.inc("calls", 1L),
                            Updates.setOnInsert("groupId", groupId),
                            Updates.setOnInsert("day", day.toString())),
                    new UpdateOptions().upsert(true));
            return true;
        } catch (RuntimeException e) {
            if (MongoErrors.duplicateKey(e).isPresent()) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public void addTokens(ObjectId groupId, LocalDate day, long input, long output) {
        usage.updateOne(
                Filters.eq("_id", key(groupId, day)),
                Updates.combine(Updates.inc("inputTokens", input), Updates.inc("outputTokens", output)));
    }

    private static String key(ObjectId groupId, LocalDate day) {
        return groupId.toHexString() + ":" + day;
    }
}
