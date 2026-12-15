package app.tripledger.platform.mongo;

import com.mongodb.client.MongoClient;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.bson.Document;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Fails fast at startup when MongoDB is not a replica set (or sharded cluster). Financial postings rely on
 * multi-document transactions, which a standalone mongod does not support. See docs/ARCHITECTURE.md §1.2.
 */
@ApplicationScoped
public class ReplicaSetGuard {

    private static final Logger LOG = Logger.getLogger(ReplicaSetGuard.class);

    private final MongoClient client;
    private final boolean required;

    ReplicaSetGuard(
            MongoClient client,
            @ConfigProperty(name = "tripledger.mongo.require-replica-set", defaultValue = "true") boolean required) {
        this.client = client;
        this.required = required;
    }

    void onStart(@Observes StartupEvent event) {
        if (!required) {
            LOG.warn("MongoDB replica-set check disabled; financial transactions will fail on a standalone server");
            return;
        }
        Document hello = client.getDatabase("admin").runCommand(new Document("hello", 1));
        boolean replicaSet = hello.containsKey("setName");
        boolean mongos = "isdbgrid".equals(hello.getString("msg"));
        if (!replicaSet && !mongos) {
            throw new IllegalStateException("MongoDB must run as a replica set (multi-document transactions are"
                    + " required). Start it with --replSet, or set tripledger.mongo.require-replica-set=false"
                    + " only for throwaway experiments.");
        }
        LOG.infof(
                "MongoDB transactions available (%s)",
                replicaSet ? "replica set " + hello.getString("setName") : "mongos");
    }
}
