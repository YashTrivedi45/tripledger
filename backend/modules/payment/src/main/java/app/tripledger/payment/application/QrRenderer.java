package app.tripledger.payment.application;

/** Draws text as a QR code. */
public interface QrRenderer {

    /** A PNG image of {@code text} as a QR code. */
    byte[] png(String text, int sizePx);
}
