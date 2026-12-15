package app.tripledger.app.meta;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.time.Clock;
import java.time.Instant;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/** Unauthenticated API metadata, used by the mobile app to check connectivity and compatibility. */
@Path("/meta")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Meta")
public class MetaResource {

    /** Bumped on breaking API changes; the mobile app refuses to run against an incompatible major. */
    static final int API_VERSION = 1;

    private final String name;
    private final String version;
    private final Clock clock;

    MetaResource(
            @ConfigProperty(name = "quarkus.application.name") String name,
            @ConfigProperty(name = "quarkus.application.version") String version,
            Clock clock) {
        this.name = name;
        this.version = version;
        this.clock = clock;
    }

    @GET
    @Operation(summary = "API name, build version, API version and server time")
    public MetaResponse meta() {
        return new MetaResponse(name, version, API_VERSION, Instant.now(clock));
    }

    public record MetaResponse(String name, String version, int apiVersion, Instant serverTime) {}
}
