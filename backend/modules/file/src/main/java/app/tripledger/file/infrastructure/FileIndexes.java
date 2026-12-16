package app.tripledger.file.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class FileIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "receipts",
                Indexes.compoundIndex(Indexes.ascending("groupId"), Indexes.descending("createdAt")),
                new IndexOptions().name("ix_group_created"));
        MongoIndexes.ensure(
                db, "receipts", Indexes.ascending("groupId", "sha256"), new IndexOptions().name("ix_group_sha256"));
        MongoIndexes.ensure(
                db,
                "receipts",
                Indexes.ascending("groupId", "linked.type", "linked.targetId"),
                new IndexOptions().name("ix_group_linked"));
    }
}
