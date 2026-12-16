package app.tripledger.file.application;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.time.Duration;

@ConfigMapping(prefix = "tripledger.files")
public interface ReceiptConfig {

    /** Largest receipt accepted, in bytes. */
    @WithDefault("10485760")
    long maxBytes();

    @WithDefault("PT5M")
    Duration uploadUrlTtl();

    @WithDefault("PT5M")
    Duration downloadUrlTtl();

    /** Upload URLs one member may ask for per hour. */
    @WithDefault("60")
    int uploadsPerMemberPerHour();
}
