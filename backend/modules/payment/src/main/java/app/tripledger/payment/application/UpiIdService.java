package app.tripledger.payment.application;

import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.identity.application.UserDirectory;
import app.tripledger.payment.domain.Upi;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Where a member receives UPI payments: a UPI ID set for them in this group (by themselves, or by an admin for
 * someone not on the app), else the one in their profile. Only an ID is stored; never a PIN or bank details.
 */
@ApplicationScoped
public class UpiIdService {

    public enum Source {
        GROUP,
        PROFILE
    }

    public record UpiId(String upiVpa, Source source) {}

    private final UpiIdRepository ids;
    private final MemberService members;
    private final UserDirectory users;
    private final AuditWriter audit;

    UpiIdService(UpiIdRepository ids, MemberService members, UserDirectory users, AuditWriter audit) {
        this.ids = ids;
        this.members = members;
        this.users = users;
        this.audit = audit;
    }

    public Optional<UpiId> resolve(MemberContext ctx, Member m) {
        Optional<String> own = ids.find(ctx.groupId(), m.id());
        if (own.isPresent()) {
            return Optional.of(new UpiId(own.get(), Source.GROUP));
        }
        if (m.userId() == null) {
            return Optional.empty();
        }
        return users.find(m.userId())
                .map(UserDirectory.UserSummary::upiVpa)
                .filter(v -> v != null && !v.isBlank())
                .map(v -> new UpiId(v, Source.PROFILE));
    }

    public Optional<UpiId> get(MemberContext ctx, String rawMemberId) {
        return resolve(ctx, members.get(ctx, rawMemberId));
    }

    /** The member themselves or an admin. {@code raw} blank removes the group-level ID. */
    public Optional<UpiId> set(MemberContext ctx, String rawMemberId, String raw) {
        Member m = members.get(ctx, rawMemberId);
        if (!m.id().equals(ctx.memberId()) && !ctx.isAdmin()) {
            throw ApiException.forbidden("Only the member or an admin can set their UPI ID");
        }
        String vpa = null;
        if (raw != null && !raw.isBlank()) {
            vpa = Upi.normalizeVpa(raw);
            if (vpa == null) {
                throw ApiException.invalid("upiVpa", "Enter a UPI ID like name@bank");
            }
        }
        ids.set(ctx.groupId(), m.id(), vpa, ctx.memberId());
        Map<String, Object> details = new HashMap<>();
        details.put("memberId", m.id().toHexString());
        details.put("cleared", vpa == null);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), "UPI_ID_SET", "member", m.id(), details));
        return resolve(ctx, m);
    }
}
