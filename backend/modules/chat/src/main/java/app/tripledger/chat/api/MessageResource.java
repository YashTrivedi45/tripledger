package app.tripledger.chat.api;

import app.tripledger.chat.application.ChatMessage;
import app.tripledger.chat.application.ChatService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/messages")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Chat")
public class MessageResource {

    private final ChatService chat;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    MessageResource(ChatService chat, GroupAccessService access, CurrentUser currentUser) {
        this.chat = chat;
        this.access = access;
        this.currentUser = currentUser;
    }

    public record SendRequest(
            @NotNull @Size(max = 64) String clientMessageId,
            @NotNull @Size(max = 20_000) String text,
            String replyToMessageId) {}

    public record EditRequest(@NotNull @Size(max = 20_000) String text) {}

    public record ReadRequest(@NotNull Long seq) {}

    public record ReadResponse(long lastReadSeq) {}

    /** {@code rev} is the group's change counter at the time of the response: subscribe from it. */
    public record PageResponse(List<MessageResponse> messages, boolean hasMore, long rev) {

        static PageResponse from(ChatService.Page p) {
            return new PageResponse(
                    p.messages().stream().map(MessageResponse::from).toList(), p.hasMore(), p.rev());
        }
    }

    public record EditEntry(String text, Instant editedAt) {}

    @GET
    @Operation(summary = "History (beforeSeq, newest page by default) or catch-up (afterRev: everything changed since)")
    public PageResponse list(
            @PathParam("groupId") String groupId,
            @QueryParam("beforeSeq") Long beforeSeq,
            @QueryParam("afterRev") Long afterRev,
            @QueryParam("limit") Integer limit) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        if (beforeSeq != null && afterRev != null) {
            throw ApiException.invalid("afterRev", "Use either beforeSeq or afterRev");
        }
        return PageResponse.from(
                afterRev != null ? chat.changes(ctx, afterRev, limit) : chat.history(ctx, beforeSeq, limit));
    }

    @POST
    @Operation(summary = "Send a message. Retrying with the same clientMessageId returns the original (200).")
    public Response send(@PathParam("groupId") String groupId, @Valid @NotNull SendRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var result =
                chat.send(ctx, new ChatService.SendCommand(req.clientMessageId(), req.text(), req.replyToMessageId()));
        return Response.status(result.replayed() ? 200 : 201)
                .entity(MessageResponse.from(result.message()))
                .build();
    }

    @PATCH
    @Path("/{messageId}")
    @Operation(summary = "Edit your own message; earlier versions are kept")
    public MessageResponse edit(
            @PathParam("groupId") String groupId,
            @PathParam("messageId") String messageId,
            @Valid @NotNull EditRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return MessageResponse.from(chat.edit(ctx, messageId, req.text()));
    }

    @DELETE
    @Path("/{messageId}")
    @Operation(summary = "Delete your own message (admins: any member message). Leaves a 'deleted' marker.")
    public MessageResponse delete(@PathParam("groupId") String groupId, @PathParam("messageId") String messageId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return MessageResponse.from(chat.delete(ctx, messageId));
    }

    @GET
    @Path("/{messageId}/history")
    @Operation(summary = "Earlier versions of an edited message")
    public List<EditEntry> history(@PathParam("groupId") String groupId, @PathParam("messageId") String messageId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        ChatMessage m = chat.get(ctx, messageId);
        return m.editHistory().stream()
                .map(e -> new EditEntry(e.text(), e.editedAt()))
                .toList();
    }

    @POST
    @Path("/read")
    @Operation(summary = "Mark messages up to seq as read")
    public ReadResponse markRead(@PathParam("groupId") String groupId, @Valid @NotNull ReadRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return new ReadResponse(chat.markRead(ctx, req.seq()));
    }
}
