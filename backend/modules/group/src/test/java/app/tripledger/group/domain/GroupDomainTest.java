package app.tripledger.group.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GroupDomainTest {

    @Test
    void inviteCodesAreWellFormedAndUnique() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String code = InviteCodes.generate();
            assertThat(code).hasSize(10).matches("[0-9A-HJKMNP-TV-Z]{10}");
            codes.add(code);
        }
        assertThat(codes).hasSize(10_000);
    }

    @Test
    void inviteCodeInputIsForgiving() {
        assertThat(InviteCodes.normalize(" ab3de-fgh2k ")).isEqualTo("AB3DEFGH2K");
        assertThat(InviteCodes.normalize("oiL00-11111")).isEqualTo("01100" + "11111");
        assertThat(InviteCodes.normalize("ABC")).isNull();
        assertThat(InviteCodes.normalize("ABCDEFGHU1")).isNull(); // U is not in the alphabet
        assertThat(InviteCodes.display("AB3DEFGH2K")).isEqualTo("AB3DE-FGH2K");
    }

    @Test
    void nameKeysIgnoreCaseAccentsAndSpacing() {
        assertThat(MemberNames.key("  Ravi   Bhai ")).isEqualTo("ravi bhai");
        assertThat(MemberNames.key("Ravi bhai")).isEqualTo(MemberNames.key("RAVI BHAI"));
        assertThat(MemberNames.key("Dhrúv")).isEqualTo("dhruv");
        assertThat(MemberNames.clean("x".repeat(41))).isNull();
    }

    @Test
    void aliasesAreCleanedAndDeduplicated() {
        assertThat(MemberNames.cleanAliases(Arrays.asList("Ravi", " ravi ", "", null, "RB", "Ravi bhai"), "Ravi bhai"))
                .containsExactly("Ravi", "RB");
        assertThat(MemberNames.cleanAliases(List.of("x".repeat(41)), "A")).isNull();
    }

    @Test
    void lastAdminAndCustodianAreProtected() {
        var soleAdmin = new MembershipRules.MemberFacts(true, false, true, 1);
        var custodian = new MembershipRules.MemberFacts(true, true, true, 3);
        var oneOfTwoAdmins = new MembershipRules.MemberFacts(true, false, true, 2);
        var member = new MembershipRules.MemberFacts(false, false, true, 1);
        var placeholder = new MembershipRules.MemberFacts(false, false, false, 1);

        assertThat(MembershipRules.cannotRemove(soleAdmin)).isPresent();
        assertThat(MembershipRules.cannotRemove(custodian)).isPresent();
        assertThat(MembershipRules.cannotRemove(oneOfTwoAdmins)).isEmpty();
        assertThat(MembershipRules.cannotRemove(member)).isEmpty();

        assertThat(MembershipRules.cannotChangeRole(soleAdmin, GroupRole.MEMBER))
                .isPresent();
        assertThat(MembershipRules.cannotChangeRole(custodian, GroupRole.MEMBER))
                .isPresent();
        assertThat(MembershipRules.cannotChangeRole(oneOfTwoAdmins, GroupRole.MEMBER))
                .isEmpty();
        assertThat(MembershipRules.cannotChangeRole(member, GroupRole.ADMIN)).isEmpty();
        assertThat(MembershipRules.cannotChangeRole(placeholder, GroupRole.ADMIN))
                .isPresent();
    }
}
