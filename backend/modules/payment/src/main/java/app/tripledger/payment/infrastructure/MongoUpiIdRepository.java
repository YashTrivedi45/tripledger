package app.tripledger.payment.infrastructure;

import app.tripledger.payment.application.UpiIdRepository;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoUpiIdRepository implements UpiIdRepository {

    private final MongoCollection<MemberUpiIdDocument> ids;

    MongoUpiIdRepository(Collections collections) {
        this.ids = collections.of(MemberUpiIdDocument.class);
    }

    @Override
    public Optional<String> find(ObjectId groupId, ObjectId memberId) {
        return Optional.ofNullable(MongoTx.findOne(
                        ids, Filters.and(Filters.eq("groupId", groupId), Filters.eq("memberId", memberId))))
                .map(d -> d.upiVpa);
    }

    @Override
    public void set(ObjectId groupId, ObjectId memberId, String upiVpa, ObjectId byMemberId) {
        var filter = Filters.and(Filters.eq("groupId", groupId), Filters.eq("memberId", memberId));
        if (upiVpa == null) {
            MongoTx.deleteOne(ids, filter); // a contact detail, not a financial record
            return;
        }
        MongoTx.findOneAndUpdate(
                ids,
                filter,
                Updates.combine(
                        Updates.set("upiVpa", upiVpa),
                        Updates.set("setByMemberId", byMemberId),
                        Updates.set("updatedAt", Instant.now())),
                true);
    }
}
