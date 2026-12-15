package app.tripledger.ai.application;

import java.time.LocalDate;
import org.bson.types.ObjectId;

/** Model calls and tokens per group per day, so one group cannot run up an unbounded bill. */
public interface UsageRepository {

    /** Counts one call if the group is still under {@code limit} calls on {@code day}; false when it is not. */
    boolean tryConsume(ObjectId groupId, LocalDate day, int limit);

    void addTokens(ObjectId groupId, LocalDate day, long input, long output);
}
