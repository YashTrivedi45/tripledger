package app.tripledger.group.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** MongoDB representation of a group ({@code groups}). */
@MongoEntity(collection = "groups")
public class GroupDocument {

    @BsonId
    public ObjectId id;

    public String name;
    public String description;
    public LocalDate startDate;
    public LocalDate endDate;
    public String currency;
    public String status;
    public ObjectId createdByUserId;
    public Fund fund;
    public Settings settings;
    public long ledgerSeq;
    public int memberCount;
    /** Monotonic counter for members' joinOrder; never decreases. */
    public int memberSeq;

    public Instant createdAt;
    public Instant updatedAt;
    public Instant deletedAt;
    public long version;

    public static class Fund {
        public boolean enabled;
        public BigDecimal targetPerMember;
        public ObjectId custodianMemberId;
        public LocalDate dueDate;
    }

    public static class Settings {
        public boolean aiEnabled;
        public boolean membersSeeAllBalances;
    }
}
