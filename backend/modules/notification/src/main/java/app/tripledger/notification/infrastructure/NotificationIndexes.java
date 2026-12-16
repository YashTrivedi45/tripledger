package app.tripledger.notification.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class NotificationIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "notifications",
                Indexes.compoundIndex(Indexes.ascending("userId"), Indexes.descending("_id")),
                new IndexOptions().name("ix_user"));
        MongoIndexes.ensure(
                db,
                "notifications",
                Indexes.ascending("userId", "dedupeKey"),
                new IndexOptions().unique(true).name("ux_user_dedupe"));
        MongoIndexes.ensure(
                db, "notifications", Indexes.ascending("pushStatus", "_id"), new IndexOptions().name("ix_push_status"));
        // The feed is a convenience, not a record: the audit log and the ledger are.
        MongoIndexes.ensure(
                db,
                "notifications",
                Indexes.ascending("createdAt"),
                new IndexOptions().name("ttl_created").expireAfter(180L, TimeUnit.DAYS));
        MongoIndexes.ensure(
                db,
                "devices",
                Indexes.ascending("userId", "deviceId"),
                new IndexOptions().unique(true).name("ux_user_device"));
        MongoIndexes.ensure(db, "devices", Indexes.ascending("expoPushToken"), new IndexOptions().name("ix_token"));
    }
}
