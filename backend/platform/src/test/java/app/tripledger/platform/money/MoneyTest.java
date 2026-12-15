package app.tripledger.platform.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Currency;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

class MoneyTest {

    private static final Currency INR = Currency.getInstance("INR");
    private static final Currency USD = Currency.getInstance("USD");

    @Test
    void normalizesToTwoDecimalPlaces() {
        Money m = Money.of("5000", "INR");
        assertThat(m.amount()).isEqualByComparingTo("5000.00");
        assertThat(m.amount().scale()).isEqualTo(2);
        assertThat(m).hasToString("INR 5000.00");
    }

    @Test
    void rejectsMoreThanTwoDecimalPlaces() {
        assertThatThrownBy(() -> Money.of("357.142857", "INR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 2 decimal places");
    }

    @Test
    void acceptsTrailingZerosBeyondScale() {
        assertThat(Money.of("10.500", "INR")).isEqualTo(Money.of("10.50", "INR"));
    }

    @Test
    void equalityIgnoresInputScale() {
        assertThat(Money.of(new BigDecimal("1"), INR)).isEqualTo(Money.of(new BigDecimal("1.00"), INR));
        assertThat(Money.of(new BigDecimal("1"), INR).hashCode())
                .isEqualTo(Money.of(new BigDecimal("1.00"), INR).hashCode());
    }

    @Test
    void negativeZeroIsNormalized() {
        Money zero = Money.of("0.00", "INR").negate();
        assertThat(zero.isZero()).isTrue();
        assertThat(zero.amount().toPlainString()).isEqualTo("0.00");
        assertThat(zero).isEqualTo(Money.zero(INR));
    }

    @Test
    void arithmetic() {
        Money a = Money.of("1000.00", "INR");
        Money b = Money.of("414.28", "INR");
        assertThat(a.minus(b)).isEqualTo(Money.of("585.72", "INR"));
        assertThat(a.plus(b)).isEqualTo(Money.of("1414.28", "INR"));
        assertThat(b.minus(a).isNegative()).isTrue();
        assertThat(b.minus(a).abs()).isEqualTo(Money.of("585.72", "INR"));
        assertThat(a.min(b)).isEqualTo(b);
        assertThat(a.max(b)).isEqualTo(a);
    }

    @Test
    void refusesToMixCurrencies() {
        assertThatThrownBy(() -> Money.of("1", "INR").plus(Money.of("1", "USD")))
                .isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> Money.zero(INR).compareTo(Money.zero(USD)))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void minorUnitsRoundTrip() {
        assertThat(Money.ofMinor(35714, INR)).isEqualTo(Money.of("357.14", "INR"));
        assertThat(Money.of("357.14", "INR").toMinor()).isEqualTo(35714L);
    }

    @Property
    void plusThenMinusIsIdentity(
            @ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long a,
            @ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long b) {
        Money x = Money.ofMinor(a, INR);
        Money y = Money.ofMinor(b, INR);
        assertThat(x.plus(y).minus(y)).isEqualTo(x);
    }

    @Property
    void additionMatchesIntegerArithmeticInMinorUnits(
            @ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long a,
            @ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long b) {
        assertThat(Money.ofMinor(a, INR).plus(Money.ofMinor(b, INR)).toMinor()).isEqualTo(a + b);
    }
}
