package app.tripledger.notification.application;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.time.Duration;

@ConfigMapping(prefix = "tripledger.notifications")
public interface NotificationConfig {

    /** Shared plan still has payments open this long after it was shared: remind the payers (once a day). */
    @WithDefault("P1D")
    Duration remindPayersAfter();

    /** A claimed payment waiting this long: remind the receiver to confirm (once a day). */
    @WithDefault("PT24H")
    Duration remindReceiversAfter();

    /** Manual reminders an admin can send per group per hour. */
    @WithDefault("2")
    int manualRemindersPerHour();

    /** How often the reminder job looks (read by its {@code @Scheduled}; listed here so the setting is known). */
    @WithDefault("1h")
    String reminderEvery();

    /** Wait after start-up before the first reminder run. */
    @WithDefault("5m")
    String reminderDelay();
}
