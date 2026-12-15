package app.tripledger.identity.api;

import app.tripledger.identity.application.AuthService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import io.vertx.core.http.HttpServerRequest;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/auth")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Auth")
public class AuthResource {

    private final AuthService auth;
    private final CurrentUser currentUser;

    AuthResource(AuthService auth, CurrentUser currentUser) {
        this.auth = auth;
        this.currentUser = currentUser;
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 254) String email,
            @NotNull @Size(max = 128) String password,
            @NotBlank @Size(max = 60) String displayName,
            @Size(max = 16) String phone) {}

    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotNull @Size(max = 128) String password) {}

    public record RefreshRequest(@NotBlank @Size(max = 128) String refreshToken) {}

    public record LogoutRequest(@Size(max = 128) String refreshToken) {}

    public record SessionResponse(
            String accessToken, String tokenType, long expiresIn, String refreshToken, UserResponse user) {

        static SessionResponse from(AuthService.Session s) {
            return new SessionResponse(
                    s.accessToken(), "Bearer", s.expiresInSeconds(), s.refreshToken(), UserResponse.from(s.user()));
        }
    }

    @POST
    @Path("/register")
    @PermitAll
    @Operation(summary = "Create an account and sign in")
    public Response register(@Valid @NotNull RegisterRequest req, @Context HttpServerRequest http) {
        var session = auth.register(
                new AuthService.RegisterCommand(req.email(), req.password(), req.displayName(), req.phone()),
                clientIp(http));
        return Response.status(Response.Status.CREATED)
                .entity(SessionResponse.from(session))
                .build();
    }

    @POST
    @Path("/login")
    @PermitAll
    @Operation(summary = "Sign in with email and password")
    public SessionResponse login(@Valid @NotNull LoginRequest req, @Context HttpServerRequest http) {
        return SessionResponse.from(auth.login(req.email(), req.password(), clientIp(http)));
    }

    @POST
    @Path("/refresh")
    @PermitAll
    @Operation(summary = "Exchange a refresh token for a new access token and a new refresh token")
    public SessionResponse refresh(@Valid @NotNull RefreshRequest req) {
        return SessionResponse.from(auth.refresh(req.refreshToken()));
    }

    @POST
    @Path("/logout")
    @PermitAll
    @Operation(summary = "End the session of the given refresh token (idempotent)")
    public Response logout(@Valid LogoutRequest req) {
        auth.logout(req == null ? null : req.refreshToken());
        return Response.noContent().build();
    }

    @POST
    @Path("/logout-all")
    @Authenticated
    @Operation(summary = "End every session of the signed-in user on all devices")
    public Response logoutAll() {
        auth.logoutEverywhere(currentUser.userId());
        return Response.noContent().build();
    }

    /** Remote address as seen by the server; configure quarkus.http.proxy.* when running behind a proxy. */
    private static String clientIp(HttpServerRequest http) {
        return http == null || http.remoteAddress() == null
                ? "unknown"
                : http.remoteAddress().hostAddress();
    }
}
