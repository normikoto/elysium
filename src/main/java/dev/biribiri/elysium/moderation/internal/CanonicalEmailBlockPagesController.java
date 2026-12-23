package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.CanonicalEmailBlock;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import dev.biribiri.elysium.moderation.InvalidEmailBlockException;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The admin page for blocks on email addresses. Everything under {@code /admin} is limited to admins and needs a CSRF token,
 * through the security configuration.
 */
@Controller
class CanonicalEmailBlockPagesController {

    private static final String PATH = "/admin/email-blocks";
    private static final int PAGE_SIZE = 200;

    private final CanonicalEmailBlocks blocks;
    private final ActorService actors;

    CanonicalEmailBlockPagesController(CanonicalEmailBlocks blocks, ActorService actors) {
        this.blocks = blocks;
        this.actors = actors;
    }

    @GetMapping(PATH)
    String list(@RequestParam(name = "max_id", required = false) @Nullable String maxId, Model model) {
        return page(Ids.parse(maxId).orElse(null), model);
    }

    @PostMapping(PATH)
    String add(@RequestParam(required = false) @Nullable String email, Model model, HttpServletResponse response) {
        try {
            blocks.create(email);
            return "redirect:" + PATH;
        } catch (InvalidEmailBlockException e) {
            return refused(e, email, model, response);
        }
    }

    /**
     * Shows only the block on an address, since the list can't say which is whose. It's a form post so that the address
     * stays out of logs and the browser's history.
     */
    @PostMapping(PATH + "/find")
    String find(@RequestParam(required = false) @Nullable String email, Model model, HttpServletResponse response) {
        try {
            var found = blocks.matching(email);
            model.addAttribute("searched", email);
            model.addAttribute("email", email);
            return show(found.stream().toList(), null, model);
        } catch (InvalidEmailBlockException e) {
            return refused(e, email, model, response);
        }
    }

    /**
     * Someone else may have removed it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String remove(@PathVariable String id) {
        Ids.parse(id).ifPresent(blocks::delete);
        return "redirect:" + PATH;
    }

    private String refused(
            InvalidEmailBlockException e, @Nullable String email, Model model, HttpServletResponse response) {
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", e.getMessage());
        model.addAttribute("email", email);
        return page(null, model);
    }

    private String page(@Nullable UUID maxId, Model model) {
        var page = new IdPage(PAGE_SIZE, maxId, null, null);
        var found = blocks.list(page);
        return show(found, found.size() == page.limit() ? found.getLast().id() : null, model);
    }

    private String show(List<CanonicalEmailBlock> found, @Nullable UUID older, Model model) {
        var ids = found.stream().map(CanonicalEmailBlock::accountId).filter(Objects::nonNull).toList();
        var names = actors.findByIds(ids).stream().collect(Collectors.toMap(Actor::id, Actor::username));
        model.addAttribute("blocks", found.stream()
                .map(block -> new Row(block.id(), block.emailHash(),
                        block.accountId() == null ? null : names.get(block.accountId()),
                        block.createdAt().truncatedTo(ChronoUnit.SECONDS).toString()))
                .toList());
        model.addAttribute("older", older);
        return "admin-email-blocks";
    }

    /**
     * @param username the suspended account the address is from, or null if an admin added the block
     */
    record Row(UUID id, String hash, @Nullable String username, String createdAt) {
    }
}
