package app.tripledger.file.domain;

/** PENDING_UPLOAD until the uploader says it is done and the stored bytes check out; then READY or REJECTED. */
public enum ReceiptStatus {
    PENDING_UPLOAD,
    READY,
    REJECTED
}
