package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.group.application.MemberRemovalGuard;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.Optional;
import org.bson.types.ObjectId;

/**
 * A member with money owed to or by them cannot leave or be removed (docs/ARCHITECTURE.md §2, Q6): their balance
 * would disappear from everyone's view. Settle up first.
 */
@ApplicationScoped
class FinanceRemovalGuard implements MemberRemovalGuard {

    private final LedgerRepository ledger;

    FinanceRemovalGuard(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    @Override
    public Optional<String> vetoRemoval(ObjectId groupId, ObjectId memberId) {
        BigDecimal net = ledger.projection(groupId)
                .map(p -> p.members().getOrDefault(memberId.toHexString(), Amounts.ZERO))
                .orElse(Amounts.ZERO);
        if (net.signum() == 0) {
            return Optional.empty();
        }
        String direction = net.signum() > 0 ? "is owed " : "owes ";
        return Optional.of("This member still " + direction + net.abs().toPlainString()
                + ". Settle up before they leave the group.");
    }
}
