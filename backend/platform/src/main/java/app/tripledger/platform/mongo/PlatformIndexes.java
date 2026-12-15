package app.tripledger.platform.mongo;

import com.mongodb.client.MongoClient;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Indexes for platform-owned collections. */
@ApplicationScoped
public class PlatformIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "idempotency_keys",
                Indexes.ascending("userId", "key"),
                new IndexOptions().unique(true).name("ux_user_key"));
        MongoIndexes.ensure(
                db,
                "idempotency_keys",
                Indexes.ascending("createdAt"),
                new IndexOptions().expireAfter(48L, TimeUnit.HOURS).name("ttl_createdAt"));
        MongoIndexes.ensure(
                db, "audit_logs", Indexes.descending("groupId", "createdAt"), new IndexOptions().name("ix_group_time"));
        MongoIndexes.ensure(
                db, "audit_logs", Indexes.ascending("entityType", "entityId"), new IndexOptions().name("ix_entity"));
        MongoIndexes.ensure(
                db,
                "outbox_events",
                Indexes.ascending("status", "availableAt"),
                new IndexOptions().name("ix_status_available"));
        MongoIndexes.ensure(
                db,
                "outbox_events",
                Indexes.ascending("processedAt"),
                new IndexOptions().expireAfter(7L, TimeUnit.DAYS).name("ttl_processed"));
    }
}
