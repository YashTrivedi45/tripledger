package app.tripledger.payment.application;

import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberRepository;
import app.tripledger.identity.application.AccountDeletionParticipant;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * Account deletion: the UPI IDs saved for the person in their groups are contact details (they often contain a phone
 * number) and are removed. Payments and their UTRs are financial records and stay.
 */
@ApplicationScoped
class PaymentAccountDeletion implements AccountDeletionParticipant {

    private final MemberRepository members;
    private final UpiIdRepository upiIds;

    PaymentAccountDeletion(MemberRepository members, UpiIdRepository upiIds) {
        this.members = members;
        this.upiIds = upiIds;
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<String> blockers(ObjectId userId) {
        return List.of();
    }

    @Override
    public void deleteAccount(ObjectId userId) {
        for (Member m : members.findAllByUser(userId)) {
            upiIds.set(m.groupId(), m.id(), null, null);
        }
    }
}
