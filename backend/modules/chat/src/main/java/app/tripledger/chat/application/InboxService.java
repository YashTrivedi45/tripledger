package app.tripledger.chat.application;

import app.tripledger.group.application.Group;
import app.tripledger.group.application.GroupService;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.bson.types.ObjectId;

/** The chat list: every group the user is in, with its latest message and the user's unread count. */
@ApplicationScoped
public class InboxService {

    private final GroupService groups;
    private final ChatRepository repo;

    InboxService(GroupService groups, ChatRepository repo) {
        this.groups = groups;
        this.repo = repo;
    }

    public record Entry(Group group, ObjectId myMemberId, ChatMessage lastMessage, long unread, Instant activityAt) {}

    public List<Entry> inbox(ObjectId userId) {
        return groups.listMine(userId).stream()
                .map(view -> {
                    ObjectId groupId = view.group().id();
                    ObjectId me = view.me().id();
                    ChatMessage last = repo.latest(groupId).orElse(null);
                    long unread = repo.countUnread(groupId, me, repo.readSeq(groupId, me));
                    Instant activity =
                            last != null ? last.createdAt() : view.group().createdAt();
                    return new Entry(view.group(), me, last, unread, activity);
                })
                .sorted(Comparator.comparing(Entry::activityAt).reversed())
                .toList();
    }
}
