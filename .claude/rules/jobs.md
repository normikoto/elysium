---
paths:
  - "src/main/java/dev/biribiri/elysium/federation/**"
  - "src/main/java/dev/biribiri/elysium/jobs/**"
  - "src/main/java/dev/biribiri/elysium/**/*Task.java"
  - "src/main/java/dev/biribiri/elysium/**/*Job.java"
  - "src/main/java/dev/biribiri/elysium/actor/AccountCleanups.java"
  - "src/main/java/dev/biribiri/elysium/graph/RelationshipFiles.java"
  - "src/main/java/dev/biribiri/elysium/moderation/DomainBlockCleanup.java"
  - "src/main/java/dev/biribiri/elysium/push/internal/PushDeliveries.java"
  - "src/main/java/dev/biribiri/elysium/graph/FollowService.java"
---

# Background jobs

Background work runs on db-scheduler, stored in PostgreSQL, with tasks built through `jobs.Jobs`, so that they all
share the same retry and parking behavior. Recurring tasks use db-scheduler's `Tasks.recurring` directly.

- A class that queues its own jobs declares their task as a static `@Bean`, as `Jobs.task` explains.
- Handlers run with no transaction open and can run again after succeeding, so they have to be safe to repeat.
- `ActivityDeliveries.enqueue` requires an existing transaction, so that a change and its activity are saved together.
- Jobs have no order, so a handler can run before the job for an earlier activity. `FollowService` shows how to cope.
- Job data only holds IDs. The admin UI at `/admin/db-scheduler` shows it, and failures are logged with it.
- Throw `jobs.TemporaryJobFailure` for an expected failure worth retrying, such as a server that can't be reached, and
  `jobs.PermanentJobFailure` for one that isn't. Both are logged as one line, as an `IOException` is, while anything
  else is logged with its stack trace as a possible bug.
- Being too busy isn't a failure. Throw `jobs.BusyException`, or return `Jobs.waitForHost` if the job has to keep a turn
  it was given, and the job soon runs again without moving closer to being given up on.
- Rerun `./gradlew loadTest` after changing how jobs wait, such as `HostGate` or `federation.http.HostRequests`.
