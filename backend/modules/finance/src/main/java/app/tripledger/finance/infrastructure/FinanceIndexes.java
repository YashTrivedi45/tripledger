package app.tripledger.finance.infrastructure;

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
class FinanceIndexes {

    void onStart(
            @Observes StartupEvent event,
            MongoClient client,
            @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        var db = client.getDatabase(database);
        var onlyStrings = Filters.type("clientRef", "string");

        // Ledger: gap-free sequence per group; one posting per source and one reversal per journal.
        MongoIndexes.ensure(
                db,
                "financial_ledger",
                Indexes.ascending("groupId", "seq"),
                new IndexOptions().unique(true).name("ux_group_seq"));
        MongoIndexes.ensure(
                db,
                "financial_ledger",
                Indexes.ascending("groupId", "postingKey"),
                new IndexOptions().unique(true).name("ux_group_posting"));
        MongoIndexes.ensure(
                db,
                "financial_ledger",
                Indexes.ascending("groupId", "lines.memberId"),
                new IndexOptions().name("ix_group_member"));

        MongoIndexes.ensure(
                db,
                "expenses",
                Indexes.compoundIndex(Indexes.ascending("groupId", "status"), Indexes.descending("expenseDate")),
                new IndexOptions().name("ix_group_status_date"));
        MongoIndexes.ensure(
                db,
                "expenses",
                Indexes.ascending("groupId", "clientRef"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(onlyStrings)
                        .name("ux_group_client_ref"));
        MongoIndexes.ensure(
                db,
                "expense_splits",
                Indexes.ascending("groupId", "expenseId", "memberId"),
                new IndexOptions().unique(true).name("ux_group_expense_member"));
        MongoIndexes.ensure(
                db,
                "expense_splits",
                Indexes.ascending("groupId", "memberId"),
                new IndexOptions().name("ix_group_member"));

        MongoIndexes.ensure(
                db,
                "contributions",
                Indexes.ascending("groupId", "memberId", "status"),
                new IndexOptions().name("ix_group_member_status"));
        MongoIndexes.ensure(
                db,
                "contributions",
                Indexes.ascending("groupId", "clientRef"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(onlyStrings)
                        .name("ux_group_client_ref"));
        // The same payment reference (UTR) cannot be claimed twice in a group.
        MongoIndexes.ensure(
                db,
                "contributions",
                Indexes.ascending("groupId", "reference"),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(Filters.type("reference", "string"))
                        .name("ux_group_reference"));

        // One stored plan per version; the latest version is the current plan.
        MongoIndexes.ensure(
                db,
                "settlements",
                Indexes.compoundIndex(Indexes.ascending("groupId"), Indexes.descending("planVersion")),
                new IndexOptions().unique(true).name("ux_group_version"));
        MongoIndexes.ensure(
                db, "settlements", Indexes.ascending("status", "groupId"), new IndexOptions().name("ix_status_group"));
        MongoIndexes.ensure(
                db,
                "common_fund_transactions",
                Indexes.ascending("groupId", "occurredAt", "_id"),
                new IndexOptions().name("ix_group_time"));
    }
}
