package app.tripledger.payment.application;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.time.Duration;

@ConfigMapping(prefix = "tripledger.payments")
public interface PaymentConfig {

    /** How long a started UPI payment stays reserved without an "I've paid". */
    @WithDefault("PT30M")
    Duration initiatedTtl();

    /** UPI links one member may create per hour. */
    @WithDefault("30")
    int upiLinksPerMemberPerHour();

    /** How often lapsed UPI links are expired (read by {@code PaymentExpiry}'s {@code @Scheduled}). */
    @WithDefault("60s")
    String expirySweepEvery();
}
