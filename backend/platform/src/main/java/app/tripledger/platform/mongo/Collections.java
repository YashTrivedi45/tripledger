package app.tripledger.platform.mongo;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import io.quarkus.mongodb.panache.common.MongoEntity;
import jakarta.enterprise.context.ApplicationScoped;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Typed collections for document classes annotated with {@link MongoEntity}. Documents are plain POJOs with public
 * fields; all operations go through {@link MongoTx}.
 */
@ApplicationScoped
public class Collections {

    private final MongoClient client;
    private final String database;
    private final CodecRegistry codecs;

    Collections(MongoClient client, @ConfigProperty(name = "quarkus.mongodb.database") String database) {
        this.client = client;
        this.database = database;
        this.codecs = CodecRegistries.fromRegistries(
                client.getDatabase(database).getCodecRegistry(),
                CodecRegistries.fromProviders(
                        PojoCodecProvider.builder().automatic(true).build()));
    }

    public <T> MongoCollection<T> of(Class<T> documentClass) {
        MongoEntity entity = documentClass.getAnnotation(MongoEntity.class);
        if (entity == null || entity.collection().isEmpty()) {
            throw new IllegalArgumentException(documentClass + " needs @MongoEntity(collection = ...)");
        }
        return client.getDatabase(database).withCodecRegistry(codecs).getCollection(entity.collection(), documentClass);
    }
}
