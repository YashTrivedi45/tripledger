package app.tripledger.identity.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class IdentityIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "users",
                Indexes.ascending("email"),
                new IndexOptions().unique(true).name("ux_email"));
        MongoIndexes.ensure(
                db,
                "users",
                Indexes.ascending("phone"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(Filters.type("phone", "string"))
                        .name("ux_phone"));
        MongoIndexes.ensure(
                db,
                "refresh_tokens",
                Indexes.ascending("tokenHash"),
                new IndexOptions().unique(true).name("ux_token_hash"));
        MongoIndexes.ensure(db, "refresh_tokens", Indexes.ascending("userId"), new IndexOptions().name("ix_user"));
        MongoIndexes.ensure(db, "refresh_tokens", Indexes.ascending("familyId"), new IndexOptions().name("ix_family"));
        MongoIndexes.ensure(
                db,
                "refresh_tokens",
                Indexes.ascending("expiresAt"),
                new IndexOptions().expireAfter(0L, TimeUnit.SECONDS).name("ttl_expires"));
    }
}
