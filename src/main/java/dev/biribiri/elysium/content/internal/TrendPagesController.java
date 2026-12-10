package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.content.ModeratedStatus;
import dev.biribiri.elysium.content.ModeratedStatuses;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.TagDay;
import dev.biribiri.elysium.content.Trends;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The admin page for deciding what may trend. Everything under {@code /admin} is limited to admins and needs a CSRF
 * token, through the security configuration.
 */
@Controller
class TrendPagesController {

    private static final String PATH = "/admin/trends";
    private static final int SHOWN = 20;

    private final Trends trends;
    private final ModeratedStatuses rows;

    TrendPagesController(Trends trends, ModeratedStatuses rows) {
        this.trends = trends;
        this.rows = rows;
    }

    /**
     * Pages through the ranking, since what's been decided keeps ranking, and could otherwise hide what's waiting.
     */
    @GetMapping(PATH)
    String list(@RequestParam(defaultValue = "0") int page, Model model) {
        var shownPage = Math.max(0, page);
        var offset = Math.clamp((long) shownPage * SHOWN, 0, Integer.MAX_VALUE);
        var tags = trends.tagsToReview(SHOWN, offset);
        var links = trends.linksToReview(SHOWN, offset);
        var statuses = trends.statusesToReview(SHOWN, offset);
        model.addAttribute("enabled", trends.enabled());
        model.addAttribute("reviewRequired", trends.reviewRequired());
        model.addAttribute("page", shownPage);
        model.addAttribute("hasNext", tags.size() == SHOWN || links.size() == SHOWN || statuses.size() == SHOWN);
        model.addAttribute("tags", tags.stream()
                .map(tag -> new SharedRow(tag.item().value(), tag.item().value(), uses(tag.item()), state(tag)))
                .toList());
        model.addAttribute("links", links.stream()
                .map(link -> new SharedRow(Trends.linkId(link.item().value()), link.item().value(), uses(link.item()),
                        state(link)))
                .toList());
        model.addAttribute("statuses", statusRows(statuses));
        return "admin-trends";
    }

    /**
     * A name that isn't a tag's, like an ID that isn't a link's or a status that can't trend, is left as it is, since
     * nothing on the page could have sent it.
     */
    @PostMapping(PATH + "/tags/{name}/{decision:approve|reject}")
    String reviewTag(@PathVariable String name, @PathVariable String decision,
                     @RequestParam(defaultValue = "0") int page) {
        trends.reviewTag(name, approves(decision));
        return back(page);
    }

    @PostMapping(PATH + "/links/{id}/{decision:approve|reject}")
    String reviewLink(@PathVariable String id, @PathVariable String decision,
                      @RequestParam(defaultValue = "0") int page) {
        trends.reviewLink(id, approves(decision));
        return back(page);
    }

    @PostMapping(PATH + "/statuses/{id}/{decision:approve|reject}")
    String reviewStatus(@PathVariable String id, @PathVariable String decision,
                        @RequestParam(defaultValue = "0") int page) {
        Ids.parse(id).ifPresent(statusId -> trends.reviewStatus(statusId, approves(decision)));
        return back(page);
    }

    private static String back(int page) {
        return "redirect:" + PATH + (page > 0 ? "?page=" + page : "");
    }

    private static boolean approves(String decision) {
        return "approve".equals(decision);
    }

    /**
     * Admins see only what anyone could, as on the statuses page, which every trending status is anyway.
     */
    private List<StatusRow> statusRows(List<Trends.Reviewed<Status>> found) {
        Map<UUID, Trends.Reviewed<Status>> byId = found.stream()
                .collect(Collectors.toMap(reviewed -> reviewed.item().id(), Function.identity()));
        return rows.rows(found.stream().map(Trends.Reviewed::item).toList(), false).stream()
                .map(status -> new StatusRow(status, state(Objects.requireNonNull(byId.get(status.id())))))
                .toList();
    }

    private static long uses(Trends.Sharing shared) {
        return shared.history().stream().mapToLong(TagDay::uses).sum();
    }

    private State state(Trends.Reviewed<?> reviewed) {
        var decided = reviewed.trendable();
        if (decided != null) {
            return decided ? State.APPROVED : State.REJECTED;
        }
        return trends.requiresReview(reviewed) ? State.PENDING : State.NOT_REVIEWED;
    }

    enum State {
        APPROVED("Approved"),
        REJECTED("Rejected"),
        PENDING("Waiting for review"),
        NOT_REVIEWED("Not reviewed");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean canApprove() {
            return this != APPROVED;
        }

        public boolean canReject() {
            return this != REJECTED;
        }
    }

    /**
     * A tag or a link.
     *
     * @param id   what identifies it in the page's paths
     * @param uses how many eligible statuses shared it this week
     */
    record SharedRow(String id, String value, long uses, State state) {
    }

    record StatusRow(ModeratedStatus status, State state) {
    }
}
