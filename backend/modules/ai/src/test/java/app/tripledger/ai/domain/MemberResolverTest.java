package app.tripledger.ai.domain;

import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.ai.domain.MemberResolver.Resolution;
import java.util.List;
import org.junit.jupiter.api.Test;

class MemberResolverTest {

    static final List<RosterEntry> ROSTER = List.of(
            new RosterEntry("yash", "Yash", List.of(), true),
            new RosterEntry("ankit", "Ankit Patel", List.of("AP"), true),
            new RosterEntry("ravi", "Ravi bhai", List.of(), true),
            new RosterEntry("kedar", "Kedar", List.of("Kedu"), true),
            new RosterEntry("harsh", "Harsh", List.of(), true),
            new RosterEntry("harshil", "Harshil", List.of(), true),
            new RosterEntry("dhruv", "Dhruv", List.of(), true),
            new RosterEntry("dhaval", "Dhaval", List.of(), true));

    final MemberResolver r = new MemberResolver(ROSTER, "yash");

    @Test
    void speakerWords() {
        assertThat(r.resolve("me")).isEqualTo(new Resolution.Found("yash"));
        assertThat(r.resolve("Maine")).isEqualTo(new Resolution.Found("yash"));
        assertThat(r.resolve("I")).isEqualTo(new Resolution.Found("yash"));
    }

    @Test
    void namesAliasesAndHonorifics() {
        assertThat(r.resolve("kedar")).isEqualTo(new Resolution.Found("kedar"));
        assertThat(r.resolve("Kedu")).isEqualTo(new Resolution.Found("kedar"));
        assertThat(r.resolve("Ankit")).isEqualTo(new Resolution.Found("ankit"));
        assertThat(r.resolve("ap")).isEqualTo(new Resolution.Found("ankit"));
        assertThat(r.resolve("Ravi")).isEqualTo(new Resolution.Found("ravi"));
        assertThat(r.resolve("ravibhai")).isEqualTo(new Resolution.Found("ravi"));
        assertThat(r.resolve("Ankitbhai")).isEqualTo(new Resolution.Found("ankit"));
        assertThat(r.resolve("Kédar")).isEqualTo(new Resolution.Found("kedar"));
    }

    @Test
    void spellingVariantsNeedAClearWinner() {
        assertThat(r.resolve("Kedaar")).isEqualTo(new Resolution.Found("kedar"));
        assertThat(r.resolve("Dhrv")).isEqualTo(new Resolution.Found("dhruv"));
        assertThat(r.resolve("Manav")).isInstanceOf(Resolution.Unknown.class);
        // "Harsh" is exact; "Harshi" is close to both Harsh and Harshil: ask.
        assertThat(r.resolve("Harsh")).isEqualTo(new Resolution.Found("harsh"));
        assertThat(r.resolve("Harshi")).isInstanceOf(Resolution.Ambiguous.class);
    }

    @Test
    void neverInventsMembers() {
        assertThat(r.resolve("Pruthvi")).isEqualTo(new Resolution.Unknown("Pruthvi"));
        assertThat(r.resolve("")).isInstanceOf(Resolution.Unknown.class);
    }
}
