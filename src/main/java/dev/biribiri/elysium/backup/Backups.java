package dev.biribiri.elysium.backup;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.backup.internal.BackupFiles;
import dev.biribiri.elysium.backup.internal.BackupRepository;
import dev.biribiri.elysium.graph.RelationshipFiles;
import dev.biribiri.elysium.graph.RelationshipKind;
import dev.biribiri.elysium.jobs.Jobs;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.media.MediaFiles;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * Makes archives of local accounts for their owners to download, in the background, since one can hold years of posts and
 * media. An account has one archive at a time: a new one replaces the last once it's finished.
 */
@Service
public class Backups {

    /**
     * The settings page for backups, and the start of each one's download.
     */
    public static final String PATH = "/settings/backups";

    private static final TaskDescriptor<BackupJob> TASK = TaskDescriptor.of("account-backup", BackupJob.class);

    /**
     * How long a backup is retried for. It's much shorter than other jobs', so that its owner can soon see that it failed
     * and start another.
     */
    private static final Duration RETRIED_FOR = Duration.ofHours(1);

    private static final Duration SUSPENDED_WAIT = Duration.ofHours(1);

    private static final Duration BUSY_WAIT = Duration.ofMinutes(1);

    /**
     * Each takes a job thread for as long as it reads and writes everything the account has, which could otherwise use up
     * the threads that deliver posts, and the disk's bandwidth.
     */
    private static final int MAX_RUNNING = 2;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private static final DateTimeFormatter SHOWN_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final Semaphore running = new Semaphore(MAX_RUNNING);
    private final BackupRepository backups;
    private final BackupFiles files;
    private final BackupProperties properties;
    private final ActivityArchive activities;
    private final RelationshipFiles relationships;
    private final MediaFiles media;
    private final ActorService actors;
    private final InstanceProperties instance;
    private final SchedulerClient scheduler;
    private volatile boolean stopping;

    /**
     * @param scheduler lazy like everywhere else it's used, so that this doesn't affect when the scheduler is created
     */
    Backups(BackupRepository backups, BackupFiles files, BackupProperties properties, ActivityArchive activities,
            RelationshipFiles relationships, MediaFiles media, ActorService actors, InstanceProperties instance,
            @Lazy SchedulerClient scheduler) {
        this.backups = backups;
        this.files = files;
        this.properties = properties;
        this.activities = activities;
        this.relationships = relationships;
        this.media = media;
        this.actors = actors;
        this.instance = instance;
        this.scheduler = scheduler;
    }

    @Bean
    static Task<BackupJob> backUpAccount(ObjectProvider<Backups> backups) {
        return Jobs.task(TASK, job -> backups.getObject().run(job));
    }

    /**
     * An archive to download.
     *
     * @param fileName what to call it
     */
    public record Download(Path file, String fileName) {
    }

    /**
     * Starts a backup, which replaces any that failed.
     *
     * @throws BackupNotAllowedException if the account has one being made, or made its last one too recently
     */
    @Transactional
    public void start(UUID accountId) {
        var id = UUID.randomUUID();
        if (!backups.insert(id, accountId, Instant.now().minus(properties.interval()))) {
            throw new BackupNotAllowedException(nextAllowedAt(accountId)
                    .filter(_ -> !isUnfinished(accountId))
                    .map(next -> "You can make your next backup after " + SHOWN_TIME.format(next))
                    .orElse("Your last backup is still being made"));
        }
        backups.deleteFailed(accountId);
        Jobs.schedule(scheduler, TASK, new BackupJob(id, Instant.now()), id.toString());
    }

    /**
     * @return the account's backups that haven't expired, newest first
     */
    public List<Backup> list(UUID accountId) {
        return backups.list(accountId);
    }

    /**
     * Whether a backup of the account is waiting or being made, so that it can't start another whenever its last one was.
     */
    public boolean isUnfinished(UUID accountId) {
        return backups.list(accountId).stream()
                .anyMatch(backup -> backup.state() == BackupState.PENDING || backup.state() == BackupState.RUNNING);
    }

    /**
     * @return when the account can start another, or empty if its last one is long enough ago
     */
    public Optional<Instant> nextAllowedAt(UUID accountId) {
        return backups.lastStarted(accountId)
                .map(last -> last.plus(properties.interval()))
                .filter(next -> next.isAfter(Instant.now()));
    }

    /**
     * @return a finished backup's archive, or empty if this account has none with that ID
     */
    public Optional<Download> findFile(UUID accountId, UUID backupId) {
        return actors.findLocalById(accountId).flatMap(account -> backups.list(accountId).stream()
                .filter(backup -> backup.id().equals(backupId) && backup.isComplete())
                .findFirst()
                .map(backup -> new Download(files.of(backupId),
                        "archive-" + account.username() + "-" + DATE.format(backup.createdAt()) + ".zip"))
                .filter(download -> Files.isRegularFile(download.file())));
    }

    /**
     * Cuts off the backups being made here, to be made again after a restart. The scheduler waits up to half an hour for
     * running jobs before it lets the server stop, and a large backup can take that long.
     */
    @EventListener(ContextClosedEvent.class)
    void stop() {
        stopping = true;
    }

    /**
     * Starts the archive again each time it runs, so that one from a run that was cut off is never kept.
     */
    CompletionHandler<BackupJob> run(BackupJob job) {
        var id = job.backupId();
        var accountId = backups.findIncomplete(id);
        if (accountId.isEmpty()) {
            return Jobs.done();
        }
        var account = actors.findAnyLocalById(accountId.get()).filter(found -> !found.isDeleted());
        if (account.isEmpty()) {
            removeFor(accountId.get());
            return Jobs.done();
        }
        if (account.get().isSuspended()) {
            return waitForSuspension(job);
        }
        if (stopping) {
            return waitForTurn(job);
        }
        if (!running.tryAcquire()) {
            // Not a BusyException, which keeps the job's data. Large backups can hold the others up for more than an hour,
            // and the first failure after that would be the last.
            return waitForTurn(job);
        }
        try {
            backups.run(id);
            write(id, account.get());
            // Queries leave out a suspended account's posts, so an archive that was being written then could lack some.
            if (actors.findLocalById(accountId.get()).isEmpty()) {
                files.delete(id);
                return waitForSuspension(job);
            }
            files.finish(id);
            backups.complete(id, accountId.get(), Files.size(files.of(id)))
                    .ifPresentOrElse(replaced -> replaced.forEach(files::delete), () -> files.delete(id));
            return Jobs.done();
        } catch (IOException | RuntimeException e) {
            files.delete(id);
            if (stopping) {
                return waitForTurn(job);
            }
            if (job.queuedAt().plus(RETRIED_FOR).isBefore(Instant.now())) {
                backups.fail(id);
                throw new PermanentJobFailure("The backup couldn't be made", e);
            }
            throw e instanceof IOException io ? new UncheckedIOException(io) : (RuntimeException) e;
        } finally {
            running.release();
        }
    }

    /**
     * Kept for if the suspension is lifted. A deleted account's next run removes it instead.
     */
    private static CompletionHandler<BackupJob> waitForSuspension(BackupJob job) {
        return Jobs.waitUntil(Instant.now().plus(SUSPENDED_WAIT), job.requeued());
    }

    private static CompletionHandler<BackupJob> waitForTurn(BackupJob job) {
        return Jobs.waitUntil(Instant.now().plus(BUSY_WAIT), job.requeued());
    }

    /**
     * Fails writes once the server is stopping, which also ends the copying of a large file partway.
     */
    private OutputStream untilStopping(OutputStream file) {
        return new FilterOutputStream(file) {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                if (stopping) {
                    throw new IOException("The server is stopping");
                }
                out.write(bytes, offset, length);
            }
        };
    }

    private void write(UUID id, Actor account) throws IOException {
        try (var out = new BufferedOutputStream(untilStopping(Files.newOutputStream(files.temporary(id))));
             var zip = new BackupZip(out, media, instance.baseUrl())) {
            activities.write(account, zip, processed -> backups.setProcessed(id, processed));
            for (var kind : RelationshipKind.values()) {
                zip.add(kind.fileName(), entry -> relationships.export(account.id(), kind, entry));
            }
        }
    }

    /**
     * Removes the account's backups and their archives.
     */
    public void removeFor(UUID accountId) {
        backups.deleteFor(accountId).forEach(files::delete);
    }

    /**
     * Expires the backups that have been kept long enough, removes archives that no backup has, and fails backups that have
     * lost theirs.
     */
    public void cleanUp() throws IOException {
        var now = Instant.now();
        backups.expire(now.minus(properties.retention()));
        backups.deleteExpired(now.minus(properties.interval()));
        // An admin can delete a job, which would otherwise leave its backup unfinished, and refusing any other, for good.
        for (var id : backups.findUnfinished(now.minus(RETRIED_FOR))) {
            if (!Jobs.isQueued(scheduler, TASK, id.toString())) {
                backups.fail(id);
            }
        }
        // Files first, since a backup is stored before its file is written, so one that's started since is never removed.
        var found = files.all();
        var kept = backups.findWithFiles();
        found.stream().filter(id -> !kept.contains(id)).forEach(files::delete);
        // Admins can leave the archives out of the server's own backups. After restoring one, their owners would otherwise
        // have a download that doesn't work, and couldn't make another yet.
        backups.findComplete().stream().filter(files::isMissing).forEach(backups::failMissing);
    }
}
