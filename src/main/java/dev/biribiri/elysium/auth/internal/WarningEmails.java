package dev.biribiri.elysium.auth.internal;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.internal.WarningEmailJob.Kind;
import dev.biribiri.elysium.jobs.Jobs;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.mail.Mailer;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.AppealDecided;
import dev.biribiri.elysium.moderation.AppealFiled;
import dev.biribiri.elysium.moderation.WarningIssued;
import dev.biribiri.elysium.moderation.Warnings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Emails accounts about their warnings and what became of their appeals, and staff about new appeals. Someone without a
 * confirmed address gets none. Each email is a job of its own, so that one that fails doesn't send the others again.
 */
@Service
class WarningEmails {

    private static final TaskDescriptor<WarningEmailJob> TASK = TaskDescriptor.of("warning-email", WarningEmailJob.class);

    private final Warnings warnings;
    private final WarningLinks links;
    private final LocalAccounts accounts;
    private final ActorService actors;
    private final Mailer mailer;
    private final InstanceProperties instance;
    private final SchedulerClient scheduler;

    /**
     * @param scheduler lazy like everywhere else it's used, so that this doesn't affect when the scheduler is created
     */
    WarningEmails(Warnings warnings, WarningLinks links, LocalAccounts accounts, ActorService actors, Mailer mailer,
                  InstanceProperties instance, @Lazy SchedulerClient scheduler) {
        this.warnings = warnings;
        this.links = links;
        this.accounts = accounts;
        this.actors = actors;
        this.mailer = mailer;
        this.instance = instance;
        this.scheduler = scheduler;
    }

    @Bean
    static Task<WarningEmailJob> sendWarningEmail(ObjectProvider<WarningEmails> emails) {
        return Jobs.task(TASK, job -> emails.getObject().run(job));
    }

    @ApplicationModuleListener
    void on(WarningIssued event) {
        queue(Kind.WARNING, event.warningId(), event.targetId());
    }

    @ApplicationModuleListener
    void on(AppealFiled event) {
        for (var staff : accounts.activeWith(Permission.MANAGE_USERS)) {
            queue(Kind.APPEAL_FILED, event.warningId(), staff);
        }
    }

    @ApplicationModuleListener
    void on(AppealDecided event) {
        queue(Kind.APPEAL_DECIDED, event.warningId(), event.targetId());
    }

    private void queue(Kind kind, UUID warningId, UUID recipientId) {
        if (mailer.isConfigured() && accounts.emailsOf(List.of(recipientId)).containsKey(recipientId)) {
            Jobs.schedule(scheduler, TASK, new WarningEmailJob(kind, warningId, recipientId, Instant.now()),
                    kind.name(), warningId.toString(), recipientId.toString());
        }
    }

    CompletionHandler<WarningEmailJob> run(WarningEmailJob job) {
        // Any of these can have gone since it was queued.
        var warning = warnings.find(job.warningId());
        var email = accounts.emailsOf(List.of(job.recipientId())).get(job.recipientId());
        var target = warning.flatMap(found -> actors.findAnyLocalById(found.targetId()))
                .filter(account -> !account.isDeleted());
        if (email == null || target.isEmpty() || !mailer.isConfigured()) {
            return Jobs.done();
        }
        try {
            switch (job.kind()) {
                case WARNING -> sendWarning(email, warning.get(), target.get());
                case APPEAL_FILED -> sendAppeal(email, job.recipientId(), warning.get(), target.get());
                case APPEAL_DECIDED -> sendDecision(email, warning.get(), target.get());
            }
        } catch (MailNotSentException e) {
            throw new TemporaryJobFailure(e.getMessage(), e);
        }
        return Jobs.done();
    }

    private void sendWarning(String email, AccountWarning warning, Actor account) {
        var domain = instance.accountDomain();
        mailer.send(email, "A warning about your account on " + domain, """
                This is about your account @%s on %s.

                %s
                %s
                If you think this is a mistake, you can appeal until %s, by opening this link:
                %s

                Anyone with the link can appeal for you, so don't share it.
                """.formatted(account.username(), domain, WarningWording.describe(warning),
                warning.text().isEmpty() ? "" : "\nThe staff wrote:\n\n" + warning.text() + "\n",
                WarningWording.format(warning.appealableUntil()), links.create(warning.id())));
    }

    private void sendAppeal(String email, UUID staffId, AccountWarning warning, Actor account) {
        var appeal = warning.appeal();
        if (appeal == null || !appeal.isPending()
                || !accounts.activeWith(Permission.MANAGE_USERS).contains(staffId)) {
            return;
        }
        // What they wrote is left out, since it's for whoever can handle it now, which an email can outlast.
        mailer.send(email, "An appeal on " + instance.accountDomain(), """
                @%s on %s has appealed a warning. To read the appeal and decide on it, open this page:
                %s%s
                """.formatted(account.username(), instance.accountDomain(), instance.baseUrl(),
                AppealPagesController.PATH));
    }

    private void sendDecision(String email, AccountWarning warning, Actor account) {
        var appeal = warning.appeal();
        if (appeal == null || appeal.isPending()) {
            return;
        }
        var approved = "approved".equals(appeal.state());
        mailer.send(email, "Your appeal on " + instance.accountDomain() + (approved ? " was approved" : " was rejected"), """
                This is about your account @%s on %s, and the warning you were given on %s.

                %s
                """.formatted(account.username(), instance.accountDomain(), WarningWording.format(warning.createdAt()),
                decision(warning, approved)));
    }

    private static String decision(AccountWarning warning, boolean approved) {
        if (!approved) {
            return "The staff read your appeal and rejected it, so nothing has changed.";
        }
        return switch (warning.action()) {
            case NONE -> "The staff approved your appeal.";
            case DELETE_STATUSES -> "The staff approved your appeal. The post they removed can't be brought back.";
            case DISABLE, SENSITIVE, SILENCE, SUSPEND ->
                    "The staff approved your appeal, and undid what they had done to your account.";
        };
    }
}
