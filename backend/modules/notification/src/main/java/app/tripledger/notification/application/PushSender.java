package app.tripledger.notification.application;

import java.util.List;
import java.util.Map;

/** Sends push messages to phones (Expo push service). */
public interface PushSender {

    record Message(String token, String title, String body, Map<String, String> data) {}

    /** {@code unregistered}: the token is dead and should be forgotten. */
    record Result(boolean ok, boolean unregistered, String error) {}

    boolean enabled();

    /** One result per message, in order. Throws if the service could not be reached at all. */
    List<Result> send(List<Message> messages);
}
