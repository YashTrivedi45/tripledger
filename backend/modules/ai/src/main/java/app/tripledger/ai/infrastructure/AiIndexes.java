package app.tripledger.ai.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class AiIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        // One extraction per transaction of a message, so a redelivered event cannot read it twice.
        MongoIndexes.ensure(
                db,
                "ai_extractions",
                Indexes.ascending("groupId", "messageId", "index"),
                new IndexOptions().unique(true).name("ux_group_message_index"));
        MongoIndexes.ensure(
                db,
                "ai_extractions",
                Indexes.ascending("groupId", "status", "createdAt"),
                new IndexOptions().name("ix_group_status_created"));
        MongoIndexes.ensure(
                db,
                "ai_extractions",
                Indexes.ascending("nextAttemptAt"),
                new IndexOptions()
                        .partialFilterExpression(Filters.eq("status", "PENDING"))
                        .name("ix_pending_due"));
    }
}
