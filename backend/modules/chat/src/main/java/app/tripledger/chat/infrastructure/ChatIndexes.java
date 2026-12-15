package app.tripledger.chat.infrastructure;

import app.tripledger.platform.mongo.MongoIndexes;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Creating the indexes also creates the collections, so the first message never creates one mid-transaction. */
@ApplicationScoped
class ChatIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "chat_messages",
                Indexes.ascending("groupId", "seq"),
                new IndexOptions().unique(true).name("ux_group_seq"));
        MongoIndexes.ensure(
                db,
                "chat_messages",
                Indexes.ascending("groupId", "rev"),
                new IndexOptions().unique(true).name("ux_group_rev"));
        MongoIndexes.ensure(
                db,
                "chat_messages",
                Indexes.ascending("groupId", "clientMessageId"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(Filters.type("clientMessageId", "string"))
                        .name("ux_group_client"));
        MongoIndexes.ensure(
                db,
                "chat_read_states",
                Indexes.ascending("groupId", "memberId"),
                new IndexOptions().unique(true).name("ux_group_member"));
        MongoIndexes.ensure(db, "chat_streams", Indexes.ascending("updatedAt"), new IndexOptions().name("ix_updated"));
    }
}
