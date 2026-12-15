package app.tripledger.platform.outbox;

import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Records a domain event in the same MongoDB transaction as the change that caused it, so the event exists if and
 * only if the change committed. Side effects (real-time delivery, AI extraction, push notifications) happen later in
 * {@link OutboxHandler}s, never inside the transaction.
 */
@ApplicationScoped
public class OutboxPublisher {

    private final MongoCollection<OutboxEventDocument> events;
    private final OutboxDispatcher dispatcher;
    private final Clock clock;

    OutboxPublisher(Collections collections, OutboxDispatcher dispatcher, Clock clock) {
        this.events = collections.of(OutboxEventDocument.class);
        this.dispatcher = dispatcher;
        this.clock = clock;
    }

    public ObjectId publish(ObjectId groupId, String type, Map<String, Object> payload) {
        Instant now = Instant.now(clock);
        OutboxEventDocument d = new OutboxEventDocument();
        d.id = new ObjectId();
        d.groupId = groupId;
        d.type = type;
        d.payload = payload == null ? Map.of() : payload;
        d.status = OutboxEventDocument.PENDING;
        d.attempts = 0;
        d.availableAt = now;
        d.createdAt = now;
        MongoTx.insert(events, d);
        // Deliver promptly once committed; the periodic poll is only the safety net.
        MongoTx.afterCommit(dispatcher::wakeUp);
        return d.id;
    }
}
