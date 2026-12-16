package app.tripledger.export.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class ExportIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "export_jobs",
                Indexes.compoundIndex(Indexes.ascending("groupId"), Indexes.descending("_id")),
                new IndexOptions().name("ix_group"));
        MongoIndexes.ensure(
                db,
                "export_jobs",
                Indexes.ascending("status", "availableAt"),
                new IndexOptions().name("ix_status_available"));
        MongoIndexes.ensure(
                db,
                "export_jobs",
                Indexes.ascending("status", "expiresAt"),
                new IndexOptions().name("ix_status_expires"));
    }
}
