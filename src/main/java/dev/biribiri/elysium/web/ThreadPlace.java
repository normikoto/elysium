package dev.biribiri.elysium.web;

import org.jspecify.annotations.Nullable;

/**
 * Where a status sits in the thread on a status's page, which decides how its card joins the cards around it.
 *
 * @param main            whether it's the status the page is about
 * @param repliesElsewhere whether it's a reply to something other than the card drawn above it, such as a sibling of
 *                        the reply above, or a reply to a status the viewer can't see, so that it doesn't look like a
 *                        reply to that card
 * @param parentAuthor    the address of the author of what it replies to, when {@code repliesElsewhere}, or null if
 *                        that account can't be shown
 * @param parentAuthorUrl that author's profile, or null with {@code parentAuthor}
 * @param continues       whether the card drawn below it replies to it, so that a line leads from one to the other
 */
record ThreadPlace(boolean main, boolean repliesElsewhere, @Nullable String parentAuthor,
                   @Nullable String parentAuthorUrl, boolean continues) {
}
