package app.tripledger.export.domain;

/** An export job: waiting, being built, ready to download, refused or failed, or past its download window. */
public enum ExportStatus {
    PENDING,
    RUNNING,
    READY,
    FAILED,
    EXPIRED;

    public boolean isActive() {
        return this == PENDING || this == RUNNING;
    }
}
