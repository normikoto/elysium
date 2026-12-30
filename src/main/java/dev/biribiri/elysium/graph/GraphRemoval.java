package dev.biribiri.elysium.graph;

import dev.biribiri.elysium.actor.ActorDataRemoval;
import dev.biribiri.elysium.graph.internal.RelationshipFileRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * List members and endorsements reference the follows they depend on, so removing a follow removes them too.
 */
@Component
class GraphRemoval implements ActorDataRemoval {

    private final FollowService follows;
    private final BlockService blocks;
    private final MuteService mutes;
    private final AccountMemos memos;
    private final AccountDomainBlockService domainBlocks;
    private final AccountLists lists;
    private final RelationshipFileRepository imports;
    private final TagFollows tagFollows;
    private final FollowSeverances severances;

    GraphRemoval(FollowService follows, BlockService blocks, MuteService mutes, AccountMemos memos,
                 AccountDomainBlockService domainBlocks, AccountLists lists, RelationshipFileRepository imports,
                 TagFollows tagFollows, FollowSeverances severances) {
        this.follows = follows;
        this.blocks = blocks;
        this.mutes = mutes;
        this.memos = memos;
        this.domainBlocks = domainBlocks;
        this.lists = lists;
        this.imports = imports;
        this.tagFollows = tagFollows;
        this.severances = severances;
    }

    @Override
    public void removeForDeleted(UUID actorId) {
        follows.removeForActor(actorId);
        blocks.removeForActor(actorId);
        mutes.removeForActor(actorId);
        memos.removeForActor(actorId);
        domainBlocks.removeForAccount(actorId);
        lists.removeForActor(actorId);
        imports.deleteForAccount(actorId);
        tagFollows.removeForAccount(actorId);
        severances.removeForAccount(actorId);
    }

    /**
     * A suspended remote actor loses its follows, both ways, and its server isn't told. The local accounts are.
     *
     * <p>Both commit together, since a retry finds nothing to do if the suspension has ended by then, and nobody would be
     * told of follows that were already removed.
     */
    @Override
    @Transactional
    public void removeForSuspendedRemote(UUID actorId) {
        follows.severForSuspended(actorId);
        severances.announce(FollowSeverance.Cause.ACCOUNT_SUSPENSION);
    }

    /**
     * Only the blocks that the server's actors made go. Local accounts' blocks, mutes, and memos of them are their own
     * choices.
     */
    @Override
    public void removeForDomain(String domain) {
        follows.removeForDomain(domain);
        blocks.removeForDomain(domain);
    }

    /**
     * A block can cover several domains, and each account is told once of what it lost on all of them.
     */
    @Override
    public void afterDomainsRemoved() {
        severances.announce(FollowSeverance.Cause.DOMAIN_BLOCK);
    }
}
