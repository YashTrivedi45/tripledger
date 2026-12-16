package app.tripledger.payment.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "member_upi_ids")
public class MemberUpiIdDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId memberId;
    public String upiVpa;
    public ObjectId setByMemberId;
    public Instant updatedAt;
}
