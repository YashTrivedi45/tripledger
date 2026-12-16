package app.tripledger.notification.application;

import app.tripledger.identity.application.AccountDeletionParticipant;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import org.bson.types.ObjectId;

/** Account deletion: forget the person's phones (push tokens) and their notification feed. */
@ApplicationScoped
class NotificationAccountDeletion implements AccountDeletionParticipant {

    private final DeviceRepository devices;
    private final NotificationRepository notifications;

    NotificationAccountDeletion(DeviceRepository devices, NotificationRepository notifications) {
        this.devices = devices;
        this.notifications = notifications;
    }

    @Override
    public List<String> blockers(ObjectId userId) {
        return List.of();
    }

    @Override
    public void deleteAccount(ObjectId userId) {
        devices.deleteAllForUser(userId);
        notifications.deleteAllForUser(userId);
    }
}
