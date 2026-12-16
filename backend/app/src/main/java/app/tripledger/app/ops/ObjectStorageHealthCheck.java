package app.tripledger.app.ops;

import app.tripledger.file.application.ObjectStore;
import io.smallrye.health.api.HealthGroup;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;

/**
 * Receipts and exports need the object store. Without one configured the features are off by design (503), so that
 * is reported UP with {@code configured=false}. A configured store that cannot be reached is DOWN.
 *
 * <p>It is in the {@code dependencies} health group ({@code /q/health/group/dependencies}), not in readiness: an
 * object-store outage breaks receipts and exports only, and taking the whole API out of the load balancer for it
 * would turn a partial outage into a full one. Monitoring polls the group and alerts on DOWN.
 */
@HealthGroup("dependencies")
@ApplicationScoped
public class ObjectStorageHealthCheck implements HealthCheck {

    private final ObjectStore store;

    ObjectStorageHealthCheck(ObjectStore store) {
        this.store = store;
    }

    @Override
    public HealthCheckResponse call() {
        var b = HealthCheckResponse.named("object-storage");
        if (!store.available()) {
            return b.up().withData("configured", false).build();
        }
        try {
            store.ping();
            return b.up().withData("configured", true).build();
        } catch (RuntimeException e) {
            // The error class only: messages can carry endpoints or request ids of the provider.
            return b.down()
                    .withData("configured", true)
                    .withData("error", e.getClass().getSimpleName())
                    .build();
        }
    }
}
