package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Refuses every request from an address that an admin has blocked from the server, whether it's a person's or another
 * server's. The answer is plain text, as Mastodon's is, rather than the error page, so that refusing one costs nothing more.
 */
class IpBlockFilter extends OncePerRequestFilter {

    private final IpBlocks blocks;

    IpBlockFilter(IpBlocks blocks) {
        this.blocks = blocks;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (blocks.severityFor(request.getRemoteAddr()).filter(IpBlock.Severity.NO_ACCESS::equals).isPresent()) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.TEXT_PLAIN_VALUE);
            response.getWriter().println("Forbidden");
            return;
        }
        chain.doFilter(request, response);
    }
}
