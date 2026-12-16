package app.tripledger.export.application;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.time.Duration;

@ConfigMapping(prefix = "tripledger.exports")
public interface ExportConfig {

    /** Time zone for dates and times in the workbook. */
    @WithDefault("Asia/Kolkata")
    String zone();

    /** How long a finished workbook can be downloaded before it is deleted from storage. */
    @WithDefault("P7D")
    Duration keepFor();

    /** How long one download link works. */
    @WithDefault("PT5M")
    Duration downloadUrlTtl();

    /** Exports an admin can start per group per hour. */
    @WithDefault("6")
    int perGroupPerHour();

    /** How often the worker looks for jobs (read by its {@code @Scheduled}). */
    @WithDefault("2s")
    String workerEvery();
}
