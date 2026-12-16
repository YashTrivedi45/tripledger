package app.tripledger.payment.infrastructure;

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
class PaymentIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        MongoIndexes.ensure(
                db,
                "settlement_payments",
                Indexes.compoundIndex(Indexes.ascending("groupId", "status"), Indexes.descending("_id")),
                new IndexOptions().name("ix_group_status"));
        // Our UPI reference is unique; one bank reference (UTR) backs at most one payment per group.
        MongoIndexes.ensure(
                db,
                "settlement_payments",
                Indexes.ascending("upiTxnRef"),
                new IndexOptions()
                        .unique(true)
                        .name("ux_upi_txn_ref")
                        .partialFilterExpression(Filters.type("upiTxnRef", "string")));
        MongoIndexes.ensure(
                db,
                "settlement_payments",
                Indexes.ascending("groupId", "utr"),
                new IndexOptions()
                        .unique(true)
                        .name("ux_group_utr")
                        .partialFilterExpression(Filters.type("utr", "string")));
        MongoIndexes.ensure(
                db,
                "settlement_payments",
                Indexes.ascending("status", "expiresAt"),
                new IndexOptions().name("ix_status_expires"));
        MongoIndexes.ensure(
                db,
                "settlement_payments",
                Indexes.ascending("status", "updatedAt"),
                new IndexOptions().name("ix_status_updated"));
        MongoIndexes.ensure(
                db,
                "member_upi_ids",
                Indexes.ascending("groupId", "memberId"),
                new IndexOptions().unique(true).name("ux_group_member"));
    }
}
