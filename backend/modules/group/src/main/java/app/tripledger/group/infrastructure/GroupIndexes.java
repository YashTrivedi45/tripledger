package app.tripledger.group.infrastructure;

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
class GroupIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        // Display names are unique among a group's current members (nameKey is null once a member is removed).
        MongoIndexes.ensure(
                db,
                "group_members",
                Indexes.ascending("groupId", "nameKey"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(Filters.type("nameKey", "string"))
                        .name("ux_group_name"));
        // A user has at most one membership record per group (rejoining reuses it).
        MongoIndexes.ensure(
                db,
                "group_members",
                Indexes.ascending("groupId", "userId"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(Filters.type("userId", "objectId"))
                        .name("ux_group_user"));
        MongoIndexes.ensure(
                db, "group_members", Indexes.ascending("userId", "status"), new IndexOptions().name("ix_user_status"));
        MongoIndexes.ensure(
                db,
                "group_members",
                Indexes.ascending("groupId", "status", "joinOrder"),
                new IndexOptions().name("ix_group_status"));
        MongoIndexes.ensure(
                db,
                "invitations",
                Indexes.ascending("code"),
                new IndexOptions().unique(true).name("ux_code"));
        MongoIndexes.ensure(
                db, "invitations", Indexes.ascending("groupId", "createdAt"), new IndexOptions().name("ix_group"));
    }
}
