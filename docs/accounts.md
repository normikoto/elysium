# Accounts and sign-ups

Sign-ups are off by default. Use `create-user` to create the first account, which becomes [an admin](#admins).
```shell
java -jar elysium.jar create-user alice
```

The command prompts for a password of 8 to 128 characters. When run without a terminal, it reads one line from stdin,
so scripts can pipe in the password. Run `java -jar elysium.jar help` to list the commands.

Run commands with the server’s [configuration](configuration.md). You can run them while the server is up. They apply
pending database migrations, so use the server’s JAR version unless you are upgrading. Put Spring options such as
`--spring.profiles.active=prod` before the command.

Use the same command form for each CLI task, depending on [how you run the server](installation.md).
```shell
# Docker Compose
docker compose run --rm app create-user alice

# Running as a service, as root. This loads the service's settings, without
# putting secrets on the command line. To pipe in a password, use --pipe
# instead of --pty.
systemd-run --pty --wait --collect --uid=elysium --gid=elysium \
    -p EnvironmentFile=-/etc/elysium/elysium.env \
    -p Environment=SPRING_CONFIG_ADDITIONAL_LOCATION=/etc/elysium/application.properties \
    -p Environment=SPRING_PROFILES_ACTIVE=prod \
    /usr/bin/java -jar /opt/elysium/elysium.jar create-user alice

# Local development. The password is shown as you type it.
./gradlew bootRun --args='create-user alice'
```

Docker Compose may print JVM startup messages before or after the command output.

## Passwords

### Changing a password

People can change their password at `/settings/password` by entering their current password. This signs out every
other browser and revokes app access until they authorize the apps again. Admins can run `reset-password alice` to
replace the password, revoke app access, and sign out every browser.

Changing a password from a Pleroma app signs out every browser and revokes access for every app, including that one.
Changing or resetting a password also cancels any pending email confirmation.

### Changing an email address

With SMTP configured, people can add or change their email address from a Pleroma app by entering their password.
They have a day to confirm the new address. Until then the old address still receives password resets. Confirmation
invalidates any reset link sent to the old address.

### Resetting a forgotten password

If the server can send [email](configuration.md#email), people who forget their password can follow "Forgot your
password?" on the login page, or the same form in pleroma-fe, and enter their account's email address.

They're emailed a link to choose a new password. It works once, for an hour. The new password signs out every browser
and revokes app access in the same way. Asking again replaces the earlier link, and changing the password any other way
stops it working.

- Only an account's confirmed address gets a link. Accounts made with `create-user`, and invited accounts that gave no
  address or never confirmed it, have none, so an admin has to run `reset-password` for them.
- Suspended accounts, and accounts whose login is disabled, aren't sent a link.
- The page answers the same whether or not an account has the address. One address can ask 5 times an hour, and an
  account is sent at most 3 links an hour.
- Two-factor login stays on, so a new password alone doesn't log in to an account that has it.

## Sign-ups
Once the first account exists, people can create their own at `/signup`, or in apps that offer sign-up, which follow
the same rules. Who can depends on
[`elysium.registration.mode`](configuration.md#sign-up-and-email-settings):

| Mode               | Who can sign up                                                                     |
|--------------------|-------------------------------------------------------------------------------------|
| `closed` (default) | Only people with an [invite](#invites)                                              |
| `open`             | Anyone, once they've confirmed their email address                                  |
| `approval`         | Anyone who confirms their email address, but they also have to wait for an admin   |

`open` and `approval` need an SMTP server to send the confirmation links, set with
[`spring.mail.host` and `elysium.mail.from`](configuration.md#email). The server won't start in those modes without one.

People who sign up without an invite receive a confirmation link valid for one day. Until they confirm, they cannot
log in and their account is hidden, but the sign-up reserves the username and email address. If the message never
arrives, they can sign up again after the link expires. Someone who signed up from an app can have the app send a new
link, to the same address or a corrected one. It expires when the first link would have.

After sign-up, Elysium keeps confirmed addresses until the account is deleted. Admins can see them in the [admin
API](api.md). Elysium sends only confirmation and [approval](#approving-sign-ups) emails.

An address can only be used by one account or sign-up at a time. The server only checks that an address looks like one,
then relies on the confirmation link, so it can't stop someone with many addresses from making many accounts. The
`approval` mode can.

[IP address blocks](#ip-address-blocks) can stop sign-ups from some addresses, or make them wait for approval in any mode.
[Email blocks](#email-blocks) do the same for email providers, and can stop sign-ups with a single email address.

Changing to `closed` stops links that haven't been opened yet from working, but sign-ups that are waiting for approval stay
in the list.

### Invites
Invites let someone sign up in any mode, without having to give an email address, or waiting for approval. So with
`closed`, the server doesn't need an SMTP server at all. Only admins can make them, at `/admin/invites` or with a command:
```shell
# Works for any number of accounts, forever
java -jar elysium.jar create-invite

# One account, within a week
java -jar elysium.jar create-invite --max-uses 1 --expires-in 7d

# Lists invites, and revokes one by the ID shown there
java -jar elysium.jar list-invites
java -jar elysium.jar revoke-invite 5f0c6c1e-...
```

Copy the `/signup` link from the page or `create-invite` when you create it. The server only shows it once. Anyone
with the link can use it, so share it only with the intended recipients.

Revoking an invite leaves existing accounts in place.

An [IP address block](#ip-address-blocks) can stop someone from signing up even with an invite, or make them wait for
approval. If they wait, the invite counts as used, even if you reject them or they never confirm their email address.
[Email blocks](#email-blocks) don't apply to people with an invite.

If the server has an SMTP server, people signing up with an invite can also give an email address. Their account is
ready straight away, and the address is kept once they open the link emailed to it, within a day. Until then, it can't
be used for another sign-up. Without an SMTP server, the sign-up form doesn't ask for one.

### Approving sign-ups
In `approval` mode, the sign-up form asks why the person wants to join. After email confirmation, the request and
their reason appear at `/admin/sign-ups`. Approval creates the account and rejection frees the username and email
address. Elysium emails the person either way.

In any mode, an [IP address block](#ip-address-blocks) or [email domain block](#email-blocks) can make a sign-up wait
here too. Someone who used an invite may not have given an email address. The page says so, and they aren't told what you
decide, so they have to try logging in.

```shell
java -jar elysium.jar list-sign-ups
java -jar elysium.jar approve-sign-up alice
java -jar elysium.jar reject-sign-up alice
```

Sign-ups waiting for approval never expire. They aren't accounts yet, so they don't appear at `/admin/accounts`. Apps
that use Mastodon's admin API can list, approve, and reject them, as described in [Using the API](api.md#admin-accounts).

## Admins
The first account is an admin and later accounts start as regular users. To prevent a visitor from claiming the admin
role, `/signup` requires the first account to exist even if the visitor has an invite.

A moderator can handle reports and act on accounts without running the server. You can change what moderators can do,
and add [roles of your own](#custom-roles). By default:

| Role      | Can use                                                                                                    |
|-----------|------------------------------------------------------------------------------------------------------------|
| Admin     | Everything                                                                                                 |
| Moderator | `/admin/reports`, `/admin/statuses`, `/admin/accounts` except deleting, `/admin/appeals`, `/admin/sign-ups`, `/admin/trends` |

Anyone whose role has permissions can open `/admin` from the front page or the bottom of their settings page. It links to
the admin pages their role can use.

Give or remove a role at `/admin/accounts`, or from the command line:
```shell
java -jar elysium.jar set-role alice admin
java -jar elysium.jar set-role alice moderator
java -jar elysium.jar set-role alice "Event helper"
java -jar elysium.jar set-role alice user
```

At `/admin/accounts`, nobody can change their own role, and the server's last admin can't lose theirs. The command allows
both, and warns when no admins are left.

Role changes apply immediately, including to active sessions. Removing the role keeps sessions signed in, and
restoring it grants those sessions its access again. If an account with a role may be compromised, remove the
role and run `reset-password`.

People can only suspend, limit, disable, mark sensitive, or delete accounts whose role ranks below theirs, so moderators
can't act on admins or each other. Admins can act on each other's accounts.

Only accounts whose role has permissions can authorize an application's admin scopes, and each part of the admin API still
needs their role to allow it. Changing an account's role revokes all of its access for its applications that have admin scopes, so
they'll need to be authorized again.

### Custom roles

Create, change, and delete roles at `/admin/roles`. Each account has one role at most. A role has:

- **Name:** up to 30 characters.
- **Color:** optional, and shown next to the name.
- **Rank:** from 1 to 99. Regular users rank 0, moderators 10 unless you change it, and admins 100.
- **Badge:** whether people with the role can choose to [show it on their profile](#bots-cats-and-role-badges).
- **Permissions:** which admin pages and parts of the admin API it can use. A role without any is only a label, such as
  "Supporter".

Giving roles and deleting accounts are both done at `/admin/accounts`, so a role needs the permission to suspend accounts
as well as the one for either of those.

A role can have the permission to manage roles. To keep people from giving themselves more access than you gave them, they:

- Can only change, delete, and give roles that rank below their own.
- Can't add or remove permissions their own role doesn't have, or give a role that has one.

You can change everything about the Moderator role, but can't delete it. Admins can always do everything, so you can only
change the Admin role's color.

Changes to a role apply immediately to everyone who has it. Adding a permission also revokes access for their applications
that have admin scopes, which they'll need to authorize again.

Deleting a role can't be undone, and makes its accounts regular users.

## Suspending and deleting accounts
Admins can suspend or reinstate accounts at `/admin/accounts`, through the [API](api.md), or from the command line.
CLI commands also work when the web server is unavailable.

**Warning:** Deleting a local account is permanent.

```shell
java -jar elysium.jar suspend-account alice
java -jar elysium.jar unsuspend-account alice

# An account on another server, by its URI
java -jar elysium.jar suspend-account https://other.example/users/bob

# Asks you to type the username, unless given --yes
java -jar elysium.jar delete-account alice
```

The changes take effect immediately. When you run a CLI command, other servers may be notified up to about 10 minutes
later.

Nobody can suspend or delete the server's last admin, so [choose another](#admins) first. Admins also can't suspend or
delete themselves from the admin page or the API.

### Suspending a local account

A suspension keeps the account's data for as long as it lasts. While an account is suspended:

- It can't log in, and its applications can't use it. If the account may be compromised, also run `reset-password`,
  because its applications' access comes back when the suspension ends.
- Its posts and profile are hidden.
- Its email address is [blocked](#email-blocks), so the person can't sign up again with a variant of it.
- Other servers [are told](../FEDERATION.md#suspended-and-deleted-accounts), and it keeps its followers. New posts that
  were still being sent are dropped.

### Suspending a remote account

Suspending a remote account permanently removes its follows. During suspension, Elysium hides its stored posts and stops
exchanging activities with it. Ending the suspension restores the posts.

People here who lose follows to the suspension get a notification in their app, which names the account.

To suspend a whole server, use a [domain block](#domain-blocks).

### Rejecting a remote account's media

Rejecting media at `/admin/accounts` removes cached attachments for a remote account and displays links to the
originals. If you allow its media again, Elysium displays and downloads attachments on demand, except those it could
not cache before.

### Deleting a local account

Deleting an account permanently removes its posts and follows. Elysium asks other servers to delete the account, but
they may keep copies. The username stays reserved because other servers may still know it. For remote accounts, use
suspension.

People can permanently delete their own account by entering their password at `/settings/delete-account` or in a Pleroma
app.

## Limiting accounts
Admins can limit a local or remote account at `/admin/accounts`, through the [API](api.md), or from the command line, as
Mastodon does. It's for an account that people can still choose to follow, but that shouldn't reach everyone else. A
limit takes effect immediately, and removes nothing, so it can be undone. While an account is limited:

- Its posts are left out of the local, federated, hashtag, and link timelines, even for its followers, and out of trends.
  Its likes and boosts don't count toward trends.
- It isn't listed in the profile directory.
- Its posts reach followed hashtags in home timelines only for people who follow it.
- Its mentions and other notifications are filtered for people who don't follow it. People can change this in their apps,
  with the notification policy for limited accounts.
- Its new follows wait for approval, unless the account it follows already follows it back.
- Mastodon's apps show its profile behind a warning.

Its profile, its posts and their links, and search still work as before, as do its existing follows. Other servers
aren't told about the limit.

```shell
java -jar elysium.jar limit-account alice
java -jar elysium.jar unlimit-account https://other.example/users/bob
```

To limit every account on a server, [limit the server](#domain-blocks). Unlimiting an account doesn't affect a limit on
its server.

## Disabling logins
Admins can stop a local account logging in at `/admin/accounts`, through the [API](api.md#admin-accounts), or from the
command line, as Mastodon does. It's for an account whose owner shouldn't use it for now, but whose posts should stay.
While an account's logins are disabled:

- It can't log in. Its browser sessions end straight away.
- Its apps' requests are refused until it's enabled again. Their tokens then work again, so nobody has to log in
  again.
- Its profile and posts stay public, and other servers can still follow it.

An admin can't disable their own login, or the last admin who can log in.

```shell
java -jar elysium.jar disable-account alice
java -jar elysium.jar enable-account alice
```

To hide the account as well, [suspend it](#suspending-and-deleting-accounts).

## Marking media sensitive
Admins can have a local or remote account's media marked sensitive at `/admin/accounts`, through the
[API](api.md#admin-accounts), or from the command line, as Mastodon does. It's for an account whose pictures and videos
shouldn't show without a click. While an account is marked:

- Its new and edited posts with media are marked sensitive, whatever its app asks for. Apps hide their media behind a
  warning.
- A local account's posts are sent to other servers as sensitive too. A remote account's posts are only marked here.
- Its posts without media aren't changed.

Its earlier posts stay as they are, both when it's marked and when it's unmarked. Nothing is removed, and the account
isn't told unless you [warn it](#warnings-and-appeals).

```shell
java -jar elysium.jar sensitize-account alice
java -jar elysium.jar unsensitize-account https://other.example/users/bob
```

People can also choose this for their own posts, with their app's setting to always mark media as sensitive. Unmarking
an account doesn't change that setting.

## Moving accounts

**Warning:** Moving followers to another account cannot be undone.

A move transfers followers to another account on the same server or on a different server. People can manage aliases
and start a move in a Pleroma app or on the settings pages.

- **Moving here:** they add their old account as an alias at `/settings/aliases`, then move it from its own server.
- **Moving away:** they add this account as an alias on the new one, then enter its address and their password at
  `/settings/move`. An account can only move once every 30 days.

When an account moves, wherever it is:

- People here who follow it follow the new account instead, and are notified. A follower blocked by the new account keeps following
  the old one. Following an account that approves followers by hand waits for its approval.
- The new account is put in the lists that had the old one.
- People here who block or mute the old account block or mute the new one too, unless they follow it.
- A moved account here keeps its posts, and the accounts it follows aren't moved. It keeps working, but shows as moved,
  and other servers may treat it as closed. Its owner can clear the moved label at `/settings/move`. Transferred
  followers stay on the new account.

Other servers only move their people's follows if the new account lists the old one as an alias first. Only one move from
an account on another server is acted on each week.

## Profiles
People can change their profile at `/settings`, or from an app. A profile has:

- a display name of up to 30 characters
- a bio of up to 500 characters
- an avatar, a header, and a background
- up to 4 fields, each a name and a value

You can change how many fields there can be with
[`elysium.profiles.max-fields`](configuration.md#post-and-profile-settings). Lowering it doesn't remove anyone's fields,
but they can't save their fields again until they've removed enough.

Other servers that follow the account are told about each change.

### Posting settings

People can also choose how their posts are made, at `/settings` or in an app. Changing these leaves their earlier posts
as they are.

- **Who can see their posts:** public, unlisted, or followers only. It's used for their posts and boosts whenever their
  app doesn't say, whichever app they post from.
- **Language of their posts:** used for their posts whenever their app doesn't say, so that people who follow them only
  in some languages see them. With none, those posts have no language.
- **Always mark media as sensitive:** every post with media they make or edit is marked sensitive, whatever the app
  asks for.
- **Who can quote their posts,** and whether quotes from anyone else are refused or wait for their approval. These are
  used for new posts whenever their app doesn't say.

### Viewing settings

People can choose how other people's posts are shown, too, but only at `/settings`, as on Mastodon. Apps that support
these settings follow them, and so do this server's pages while they're logged in.

- **Media:** hide only media marked sensitive, which is the default, always show media, or always hide it.
- **Always expand posts marked with content warnings:** posts with a warning start open, rather than showing only the
  warning.

### Follow requests and hidden lists

People can turn on manual follow approval at `/settings` or in an app and handle requests in an app. Pending requests
give no access to followers-only posts.

- Turning approval on keeps existing followers. Turning it off accepts all pending requests, apart from those of
  [limited accounts](#limiting-accounts).
- At `/settings`, people can also turn on automatic approval for people they follow, including their pending requests.

At `/settings`, people can hide their follower and following lists from other people and servers while leaving the
counts visible.

### Finding posts in search

At `/settings` or in an app, people can let anyone find their public posts in search. This is off by default. People
on this server can always find posts they wrote, favourited, bookmarked, or are mentioned in.

Elysium shares the choice with other servers, which decide how to apply it. General search includes remote public
posts only if their authors opted in.

### Profile images

Profile images can be PNG, JPEG, GIF, or WebP, up to
[`elysium.profiles.max-image-size`](configuration.md#post-and-profile-settings). Elysium converts them to WebP, strips
metadata such as location, and preserves animation. It crops avatars and headers and scales down backgrounds as needed.

- **Descriptions:** each image can have a description of up to 1,500 characters, for people who can't see it. A replaced
  image keeps its description, and a removed one loses it. Descriptions are sent to other servers with the images, and
  descriptions from other servers show in apps and on profile pages.
- **Backgrounds** appear on local profile pages and in apps that support Pleroma backgrounds. They're also sent to other
  servers, and Sharkey and Akkoma show them. Backgrounds from those servers show in apps too.
- **Deletion:** Elysium deletes replaced images and images from deleted accounts. Images from suspended accounts remain
  accessible by their URLs even though the profile is hidden.

### Verified links

A field whose value is only a link starting with `https://` is marked as verified if the page there links back to the
profile with `rel="me"`. The server fetches each of these pages when the profile is saved, which means anyone who can
save a profile can make your server fetch a page. It only fetches public addresses.

### Bots, cats, and role badges

At `/settings` or in an app, people can choose these. All are off by default.

- **Bot:** for an account that posts automatically. Their profile page, apps, and other servers show it as a bot.
- **Cat:** their profile page shows it, and Misskey and the servers based on it show it as cat ears.
- **Role badge:** only for people with a [role](#custom-roles) that allows it, as Admin and Moderator do by default. Their
  profile page and apps show it, but other servers aren't told.

Other servers are told when someone changes whether they're a bot or a cat.

### Directory

People can choose to be listed in the directory, at `/settings` or from an app. It's off by default. Anyone can browse
this server's listed accounts at `/directory`, and apps can list them along with the accounts on other servers that have
chosen the same. Other servers are told about the choice, and Mastodon lists the account in its own directory.

You can turn the directory off with [`elysium.profiles.directory`](configuration.md#post-and-profile-settings), which
keeps everyone's choice, and other servers still see it.

### Feeds

Each account has a feed of its 20 newest posts, which anyone can read without logging in:

| Format                                 | Address                  |
|----------------------------------------|--------------------------|
| RSS                                    | `/users/alice.rss`       |
| Atom                                   | `/users/alice.atom`      |
| [JSON Feed](https://www.jsonfeed.org/) | `/users/alice.feed.json` |

- Feeds list only public and unlisted posts, without boosts or replies to other people.
- Readers list a post with a content warning by its warning, and show the post once it's opened. In Atom, other posts
  are listed by the start of their text.
- In Atom and JSON Feed, an edited post shows when it was edited.
- Profile pages link to all three feeds, so feed readers find them from a profile's address.
- A suspended or deleted account's feeds are gone.

### Following from profile pages

Signed-in users can follow an account from its profile page.

A visitor from another server can enter their address, such as `@alice@mastodon.social`, to follow from their own server
if it supports remote follow, as Mastodon, Akkoma, and Misskey do. Otherwise, Elysium directs them to search for the
profile in their app. Local users who enter their address on another server’s remote-follow form return to Elysium to
follow the account.

### Looking up accounts on other servers

When someone looks up an account on another server, this server asks that server about it. Each person can make 30 of
these lookups a minute, so that nobody can use this server to flood another one with requests.

## Blocks and mutes
People can block, mute, endorse, or write notes about other accounts, and block whole servers, from an app. These are their own
choices, separate from an admin's [domain blocks](#domain-blocks), and other people can't see them, apart from
endorsements, which are public by default.

- **Blocking** someone ends the follows between them both ways, removes the notifications between them, and stops either
  from following the other or seeing the other's posts here. Anyone can still read public posts without signing in.
  - Someone on another server is told about the block, so that their server can do the same. You can turn that off with
    [`elysium.federation.send-blocks`](configuration.md#federation-settings). Then their server is only told that the
    follows ended, and can keep showing them public posts.
  - A block can be set to end after a while, from apps that support it, such as pleroma-fe. The other server is then told
    that it ended, and the follows don't come back.
- **Muting** someone hides their posts and, unless the person chooses otherwise, their notifications, but leaves follows as
  they are, and the muted person isn't told. A mute can be set to end after a while.
- **Notes** are private notes people write about an account, which only they see. Nobody else is told, including the
  account's server.
- **Endorsing** an account someone follows features it on their profile in apps that support it. It ends when they
  stop following the account. The account isn't told, and neither are other servers. Anyone can see whom someone
  endorses, unless they hide who they follow. People can choose to always show or always hide it at `/settings`.
- **Blocking a server** hides its accounts and removes followers there, as blocking each of them would, but isn't sent to
  that server. Subdomains are blocked too.

What someone on another server posts can still reach this server through the people here who follow them, and blocks don't
stop it being stored, only shown.

### Importing and exporting follows, blocks, and mutes
People can download the accounts they follow, block, or mute as CSV files at `/settings/imports`, and import those files
there, as on Mastodon. Files exported here and from Mastodon both work, in either direction.

- An import only adds. Accounts already followed, blocked, or muted that aren't in the file stay as they are, and a block
  or mute that's already there keeps when it ends.
- A file can list up to 20,000 accounts. Accounts on other servers that this server hasn't seen are looked up about 30 a
  minute, so a large import can take hours. This limit is separate from the one on searches, so an import doesn't stop
  the person from looking up accounts in an app.
- Accounts that approve their followers get a follow request, as when following them from an app.
- The page shows how many accounts are left, and how many couldn't be added once the import is done, such as accounts
  that no longer exist or are on a blocked server.
- Each import sends the same follows and blocks to other servers as following or blocking each account would.
- An export of follows leaves out follow requests that haven't been approved yet.
- Exports of blocks and mutes include accounts that have been suspended, so that they stay blocked or muted after a move.
- If the person's account is suspended during an import, the import waits, and carries on if the suspension is lifted.
- Apps made for Pleroma, such as pleroma-fe and akkoma-fe, can start imports too, with lists of accounts separated by
  spaces or line breaks as well as these files. Their imports show on the same page, and the same limits apply.

## Backing up an account
People can make a backup of their account at `/settings/backups`, or from pleroma-fe, and download it as a zip file when
it's ready. It has the same layout as Mastodon's archive, plus lists of accounts, and holds:

- Their profile and its images.
- All their posts and boosts, including followers-only posts and direct messages, and the files attached to their posts.
- Links to the posts they've favourited and bookmarked, but not the posts themselves.
- The accounts they follow, block, and mute, as the CSV files that Elysium and Mastodon can
  [import](#importing-and-exporting-follows-blocks-and-mutes).

Posts can't be imported again, here or on Mastodon.

- Only the account's owner can download a backup, and has to be logged in to the website. An app can start one and link to
  it, but can't download it.
- Each person can make a backup every 7 days, not counting any that failed. It's deleted after 7 days, or when their next
  one is ready. Admins can [change both](configuration.md#backup-settings).
- If the person's account is suspended while a backup is being made, it waits until the suspension is lifted.
- Deleting an account deletes its backups.

Backups take up disk space in the `backups` folder of the media directory. Each can be as large as all the files its owner
has attached to posts.

## Deleting old posts automatically

**Warning:** Automatic post deletion permanently removes old posts.

People can enable it at `/settings/post-cleanup` and choose an age from one week to two years. As on Mastodon, they
can keep pinned posts, direct messages, posts with polls or media, posts they favourited or bookmarked themselves, and
posts with enough favourites or boosts. The server undoes older boosts regardless of those choices.

Elysium deletes attachments with each post and asks other servers to delete their copies, just as it does when the
author deletes a post. It removes posts in small batches, so a large backlog can take days. A post that stops
qualifying for an exception, such as one the author unpins, may also take time to be deleted. Cleanup pauses for
suspended accounts.

## Removing posts

**Warning:** Removing a post is permanent.

At `/admin/statuses`, find the post by its URL or ID.

- **A post from this server** is deleted as if its author had deleted it, attachments included, and other servers are
  asked to delete it too, which they may not do.
- **A post from another server** is only removed here, and its server isn't asked to delete it, though boosts of it by
  your users are undone. It isn't accepted again, even if its server sends it again.

The page only shows the content of public and unlisted posts, so admins don't get to read followers-only and direct posts
by looking them up.

## Trends

Admins decide what trends at `/admin/trends`. It lists the tags, links, and posts that rank right now, with how each was
reviewed, including those that aren't allowed to trend.

- Rejecting one keeps it out of the trends apps show. Approving it lets it trend again.
- Rejecting a link also stops apps from listing the posts that share it.
- A decision about a tag or link stays after it stops ranking, so it still applies if it comes back.
- Reviewing doesn't change the post, tag, or link anywhere else. It still shows in timelines and search.

Without a decision, everything that ranks trends. Set `elysium.trends.review-required` to `true` so that only what you
approve trends, as on Mastodon. See [Configuration](configuration.md#statistics-trends-and-public-lists).

## Announcements
Admins write announcements at `/admin/announcements`. Apps that support them, such as Mastodon's web interface, show
published ones to everyone with an account here, who can dismiss them and react to them with emoji. They're never sent to
other servers.

- An announcement is plain text, and links and hashtags in it work. Custom emoji show when written as `:blobcat:`.
- It can be kept as a draft, which nobody else sees, and published later. Unpublishing it hides it again, and keeps its
  reactions for when it's published again.
- An announcement about an event, such as maintenance, can have a start and an end, entered in UTC, which apps show with
  it. It's still listed before and after them, until you unpublish or remove it.
- People can react with Unicode emoji and this server's custom emoji, up to 8 different ones on each announcement.
- Removing an announcement can't be undone, and removes its reactions.

## Name, description, and icon
Admins set the server's name, description, icon, and thumbnail at `/admin/branding`.

- The name appears at the top of every page, on browser tabs, in apps, and to other servers. Without one, they show the
  domain. It can be up to 100 characters.
- The description appears on the front page and in apps. Use Markdown to format up to 5,000 characters. Leave it
  blank to clear it. Server listings and link previews show the start of the description as plain text, up to
  200 characters including the ellipsis. See [Using the API](api.md#instance).
- Browsers show the icon on tabs and bookmarks, and apps show it beside the name. It's cropped to a 512-pixel square.
- Apps show the thumbnail in server listings, and sites show it in previews of links to the front page. It's cropped to
  1200 × 630 pixels. You can add alt text when uploading the thumbnail or edit it later. Replacing the image clears
  the old alt text.
- Images can be PNG, GIF, WebP, or JPEG of up to [`elysium.profiles.max-image-size`](configuration.md#post-and-profile-settings), which defaults
  to 8 MB. They're stored as WebP, and an animated image shows only its first frame.
- Replacing or removing an image deletes the old one.

Other servers that already fetched the server's name and icon keep showing them until they fetch them again.

## Background
Admins set the server's background at `/admin/background`. Apps such as pleroma-fe and akkoma-fe show it behind
everything, in place of their own, unless the person using them chose a background of their own. Without one, apps show
their own.

- It can be a PNG, GIF, WebP, or JPEG of up to [`elysium.profiles.max-image-size`](configuration.md#post-and-profile-settings), which defaults to
  8 MB. It's stored as WebP and keeps its animation.
- Replacing or removing it deletes the old image.

## Custom emoji
Admins manage custom emoji at `/admin/custom-emojis`. People can type a shortcode such as `:blobcat:` in posts,
display names, bios, and profile fields. Images are stored as WebP and keep their animation. The 256 KB default limit
applies to local and remote emoji and can be changed with [`elysium.custom-emojis.max-image-size`](configuration.md#custom-emoji-settings).

Apps list custom emoji in their pickers. People can still type the shortcodes of emoji hidden from the picker.

An emoji can have a category, and apps show each category as its own section of their pickers, with the uncategorized
emoji together, usually as "Custom". The admin page lists the emoji by category, with the uncategorized ones last. There
you can:

- rename a category, which merges it with another if you give it that one's name
- make all of a category's emoji uncategorized
- move several emoji at once by selecting them

A category can't be called "Uncategorized", which is what the page calls the emoji with none.

Adding and removing emoji has these effects:

- Posts only show the emoji that existed when they were written or last edited, so adding an emoji doesn't change older
  posts that happened to use its shortcode.
- Removing an emoji shows its shortcode as text everywhere it was used. Other servers keep the copies they were sent.
- Emoji from other servers are downloaded and kept here, as their attachments are, and are removed when no post here uses
  them any more. A domain block that rejects a server's media stops its emoji being downloaded too.

### Importing and exporting packs
The admin page can import a pack of emoji at once. A pack can be:

- **A Misskey export**: a .zip with a `meta.json`. The emoji keep their categories, and those with none stay uncategorized.
- **A Pleroma or Akkoma pack**: a .zip with a `pack.json`, as Akkoma's pack archives are, or a pack's folder zipped up.
  The emoji are put in a category named after the pack's folder, or after the .zip if it has no folder.
- **A .zip, .tar.gz, or .tar of images**, as Mastodon's `tootctl emoji import` takes. Each emoji is named after its file,
  so `blobcat.png` becomes `:blobcat:`. The emoji are put in a category as Akkoma's are.

You can assign one category to the whole pack. The upload rules apply to every image. Elysium lists invalid or
oversized files and imports the rest.

Importing skips existing shortcodes unless you choose to replace them. A replacement uses the pack’s image and
category in existing posts and reactions. Other servers keep the original image.

The page accepts packs up to 50 MB with up to 1,000 files. Change these limits with
[`elysium.custom-emojis.max-pack-size` and `max-pack-files`](configuration.md#custom-emoji-settings). Use `import-emojis` for larger packs
or imports that outlast the proxy timeout. The command has neither limit.

```shell
# Skip emoji that already exist
java -jar elysium.jar import-emojis blobs.zip

# Replace emoji that already exist, and put the pack in one category
java -jar elysium.jar import-emojis blobs.zip --replace --category Blobs

# Docker Compose: the pack has to be mounted into the container
docker compose run --rm -v "$PWD/blobs.zip:/tmp/blobs.zip:ro" \
    app import-emojis /tmp/blobs.zip
```

**Exporting** downloads every emoji as one .zip, from the link on the admin page or with
`java -jar elysium.jar export-emojis emojis.zip`. Emoji hidden from pickers are included, but the export doesn't record
that they're hidden, and they're shown in pickers after an import. The export can be imported here, and:

- **On Misskey**, at *Control panel → Custom emoji → Import*, once the .zip is uploaded to the admin's drive. Categories
  are kept.
- **On Akkoma or Pleroma**, by unzipping it into a folder of its own in the server's `emoji` directory, such as
  `instance/static/emoji/myserver/`, and then reloading emoji, or restarting.
  - Pleroma 2.10 and later can also import the .zip through its admin API.
  - Akkoma doesn't support categories, so every emoji goes in the pack's category.
  - Don't upload the .zip as files to an existing Akkoma pack, which would make an emoji of each file in it, the
    manifests included.

Mastodon can't import it, since `tootctl emoji import` only takes PNG and GIF, and emoji are kept here as WebP.

## Warnings and appeals
Admins and moderators can warn a local account, and act on it at the same time, with **Warn** at `/admin/accounts` or the
link on a report's page. Choose whether to only warn it, or to limit, disable, suspend, or mark its media sensitive too,
and write a message of up to 2000 characters. Apps that use the [API](api.md#admin-accounts) can do the same.

When you remove a local account's post at `/admin/statuses`, you can warn its author from the confirmation page.

- The owner gets a notification in their app, and an email if they have a confirmed address and the server can [send
  email](configuration.md#email). Without either, someone who's suspended or disabled won't know why.
- They can read every warning at `/settings/warnings`, even one you chose not to tell them about. It doesn't say who sent it.
- The other buttons at `/admin/accounts` and the commands don't warn anyone.
- Accounts on other servers can't be warned.
- Warnings are removed when the account is deleted.

### Appeals

The owner can appeal each warning once, within 20 days, at `/settings/warnings`. The email also has a link for appealing
without logging in, for people who are suspended or disabled. Anyone with the link can use it.

Appeals wait at `/admin/appeals` for someone whose role can suspend accounts, and `/admin` shows how many there are. Those
people also get an email about each new one, if they have a confirmed address.

- Approving an appeal undoes what the warning was for, such as ending the suspension, even if it's been done again since. A
  removed post can't be brought back.
- Rejecting one changes nothing.
- Either way, the owner gets an email, and can't appeal that warning again.
- Nobody can decide on their own appeal, or that of an account whose role doesn't rank below theirs. Admins can decide on
  each other's.

## Reports
People can report an account, and some of its posts, from their app. Other servers can also send reports about accounts
here. Each admin gets a notification of a new report in their app, and reports are listed at `/admin/reports`, or
through the [API](api.md).

- A report shows every post it's about, even followers-only and direct ones, because whoever reported them chose to share
  them with you. A post that's deleted after it's reported goes from the report.
- A report from another server only says which server sent it, not who on that server reported it.
- When someone here reports an account on another server, they can choose to send the report there too. It's sent as this
  server, so it doesn't say who reported it.
- Resolving a report only marks it as handled. To act on it, use the links on the report's page to warn or act on the
  account, or to remove its posts. [Warning a local account](#warnings-and-appeals) from there resolves the report too.
- Reports by or about an account go when it's deleted, or when its server is suspended with a domain block. A server that
  you only limit can still send reports.

## Domain blocks
Admins can suspend or limit a server at `/admin/domain-blocks` or through the [API](api.md). A block takes effect
immediately and also covers subdomains.

The server that hosts an account can differ from the domain in its displayed address. A block on either domain covers
the account, as on Mastodon, and so do users' own server blocks. For such an account, `/admin/accounts` and
`/admin/reports` show the server that hosts it next to its address, as in "On social.example".

- **Suspending** a server permanently removes its follows and posts and stops deliveries in both directions. If you
  lift the suspension or ease it, users on that server have to follow again. The server can't fetch your users' profiles
  and posts as ActivityPub documents unless you turn off [authorized fetch](configuration.md#authorized-fetch). See the
  other effects in the [federation reference](../FEDERATION.md#suspended-servers).
  - People here who lose follows get a notification in their app, which names the domain and says how many they lost.
- **Limiting** a server [limits each of its accounts](#limiting-accounts), as limiting one account does. It federates as
  usual, and nothing is removed.
- **No action** lets a server federate as usual, apart from what you choose to reject.

Limited servers and those with no action can also have their media rejected. Rejecting a server's media shows its posts'
attachments as links to its server instead of downloading them, and removes the copies already kept, as rejecting an
account's media does.

Comments on a block are only shown to admins. By default the list of suspended and limited domains is hidden, though
anyone can test whether a particular domain is suspended. Admins can publish the list with `elysium.domain-blocks.publish=true`.
See [Configuration](configuration.md#statistics-trends-and-public-lists).

## IP address blocks
Admins can block an IP address, or a range such as `192.0.2.0/24`, at `/admin/ip-blocks` or through the
[API](api.md#admin-ip-blocks). If several blocks cover an address, the strictest applies.

- **Approve sign-ups first** makes new accounts wait for [approval](#approving-sign-ups), in any sign-up mode and even with
  an invite.
- **Block sign-ups** stops new accounts, even with an invite. People who already have one aren't affected.
- **Block all access** refuses every request with a `403`: web pages, apps, and other servers. Live updates that an app
  already has open continue until it reconnects.

**Warning:** Blocking all access also stops other fediverse servers at those addresses from delivering posts to you or
fetching yours, so check that a hosting provider's range has none your users follow. To block a server, use a [domain
block](#domain-blocks) instead, since its address can change.

Blocks need the real address of each visitor, so a reverse proxy has to be [set up
correctly](configuration.md#reverse-proxies). `/admin/ip-blocks` shows the address you're using. If it's your proxy's
address instead of your own, blocks on visitors' addresses do nothing.

Many people can share one IPv4 address, and addresses change hands, so consider letting blocks expire. Someone with an IPv6
address usually has a whole /64 network, so block that, such as `2001:db8:1:2::/64`, rather than one address. Blocks don't
stop someone who moves to another address or a VPN.

You can't block all access from the address you're using. If your address later falls in a block, remove it from the
command line:
```shell
java -jar elysium.jar list-ip-blocks
java -jar elysium.jar remove-ip-block 192.0.2.0/24
```

A running server follows a change made this way within a minute.

## Email blocks
Admins can block email providers at `/admin/email-domain-blocks`, and single addresses at `/admin/email-blocks`, or
through the [API](api.md#admin-email-domain-blocks).

Blocks apply to:

- new sign-ups
- people who have signed up but haven't confirmed their address yet
- changes to an account's address

They don't apply to:

- the address an existing account already has
- sign-ups that are already waiting for your approval, which stay in the list
- people with an [invite](#invites), who can sign up with any address

**Email domain blocks** cover a domain and its subdomains. They also cover every domain whose email is received by a server
under the blocked domain, which many throwaway providers' domains have in common.

- **Block sign-ups** refuses addresses from the provider.
- **Approve sign-ups first** makes new accounts wait for [approval](#approving-sign-ups), in any sign-up mode. It doesn't
  affect address changes.

Blocking a large email host also stops the organizations that use it for their own domains. For example, blocking
`google.com` stops everyone whose company uses Google for its email.

While you have any email domain blocks, sign-ups need working DNS on the server. If DNS doesn't answer, people are asked to
try again later.

**Address blocks** also cover variants of the address, with other dots or with a `+` and more text before the `@`, such as
`a.lice+2@mail.example` for `alice@mail.example`. The person is told that the address is already in use. The server only
keeps a hash of each address, so `/admin/email-blocks` can't list them, but you can enter an address there to find its
block.

[Suspending](#suspending-and-deleting-accounts) a local account blocks its address. Ending the suspension removes that
block, unless an admin had blocked the address already. If you delete the account while it's suspended, the block stays.

Blocks don't stop someone who gets an address from another provider.

## Allowlist mode
Allowlist mode makes this server federate only with the servers an admin allows, as Mastodon's limited federation
mode does. Turn it on or off at `/admin/domain-allows`, where you also list the allowed domains. Apps can manage the list
through the [API](api.md#admin-domain-allows), but can't turn the mode on or off.

An allow also covers subdomains, so allowing `example.com` allows `social.example.com`. You can list domains before
turning the mode on. While it's on:

- Every server that isn't allowed is treated as [suspended](#domain-blocks), with the same effects.
- Other servers have to sign their requests to fetch ActivityPub documents, even if you turned off
  [authorized fetch](configuration.md#authorized-fetch).
- Domain blocks still apply to allowed servers.
- Attachments and custom emoji from allowed servers are still downloaded when they're kept on another domain, and
  links in profiles are still verified, wherever they point.

**Warning:** Turning the mode on removes the follows, posts, and other data stored from every server that isn't
allowed. So does removing a domain from the list while the mode is on. Turning the mode off, or allowing the domain
again, doesn't bring that data back. People aren't notified of the follows they lose this way.

Allowlist mode doesn't hide this server's public web pages or its public API from anonymous visitors, including people
on servers that aren't allowed.

## Bubble timeline
The bubble timeline shows public posts from this server and from related servers that admins choose, as Akkoma's does.
It sits between the local timeline and the federated one, in apps that support it, such as akkoma-fe. Admins choose the
servers at `/admin/bubble`. While there are none, those apps don't show the timeline. This server is always included, so
its own domain can't be added.

- A domain doesn't include its subdomains, unlike in domain blocks and allowlist mode. Add each one you want, such as
  both `example.com` and `social.example.com`.
- A domain covers accounts on that server and accounts with that domain in their address. Adding `example.com` shows
  `@alice@example.com` even if their server runs at `social.example.com`.
- It only has posts that already reach this server, such as those from accounts people here follow. Adding a server
  doesn't fetch its posts or follow anyone.
- Like the federated timeline, it leaves out boosts, replies to other people, and posts from
  [limited accounts](#limiting-accounts) and limited servers, and anyone can read it without logging in.
- The list of servers is public. Apps can show it, and other servers can read it.

Removing a server only takes its posts out of this timeline.

## Job queue
Admins can inspect the job queue at `/admin/db-scheduler`. It shows when work such as federation deliveries or account
cleanup will run. **History** shows failures and skips runs that only waited, such as for a busy server. Job records
contain no post text.

- **Retries:** A job that fails for a temporary reason, like a server being down, is tried again with longer and longer gaps,
  for up to 3 days.
- **Giving up:** After that, or straight away if trying again can't help, a job stays in the list as failed for 30 days, so
  that you can retry or delete it. A retried job that fails again stays for another 30 days. Activities are kept for 34
  days, so retrying an older job can fail with "Its activity is gone".
- **Servers that keep failing:** After 3 failures in a row, sending to that server waits, for up to 6 hours. These jobs show
  as scheduled, not failed.
- **Limits:** Each copy of the server sends at most 3 activities at a time to another server. How fast a large backlog
  for one server drains depends on how fast that server answers. For each copy, it's about 180 a minute for a server that
  takes a second or more, up to about 900 a minute for one that takes a fifth of a second or less. A job that's waited
  3 days for its turn gives up, as for a server that keeps failing.

## Two-factor login
People can turn on two-factor login at `/settings/two-factor`. After they enter their password, they supply a
six-digit code from an authenticator app such as Aegis, 2FAS, or Google Authenticator. Apps that sign in through the
browser use the same login flow.

- **Turning it on** needs the password and a code from the app. It logs the account out of every other browser. Apps that
  were already authorized keep working.
- **Recovery codes:** Turning it on shows 10 single-use codes that work in place of a code from the app. People can get new
  ones, which replaces the old ones, with their password.
- **Lost phone and recovery codes:** Run `disable-two-factor alice`, after checking that the request really comes from that
  person. Their password is then enough to log in, and they can turn two-factor login on again. `reset-password` doesn't
  turn it off.
- **Turning it off** needs the password.
- **Apps made for Pleroma**, such as pleroma-fe, can do all of this too. They show the recovery codes first, and turning it
  on logs the account out of every browser. Any app that's allowed to change the account can replace its recovery codes
  without the password, which stops the old ones from working. Logging in with a recovery code still needs the password.

Keep the server clock synchronized with NTP. Codes can fail if the clock is off by about 30 seconds.

**Warning:** Anyone with a copy of the database can generate two-factor codes.

Protect the database and its backups as you would passwords.

## Authorized apps
People can review an app’s name, website, permissions, and authorization date at `/oauth/authorized_applications`.
Apps supply their own names and websites, which are unverified.

Revoking an app logs it out of that person's account straight away, and it has to ask for approval again. Other people's use
of the same app isn't affected.

Anyone can register an app, without logging in. An app that nobody has authorized a day after it was registered is
removed, and has to register again. Once someone authorizes an app, it's kept, even if they revoke it later.

## Rate limits
Logins, sign-ups, app registrations, API requests without a token, feeds, and translations are limited. Requests over a
limit get a `429` response.

| Attempts                                                    | Counted for each        | Limit             |
|-------------------------------------------------------------|-------------------------|-------------------|
| Failed logins                                               | IP address              | 20 per 15 minutes |
| Failed logins                                               | Username and IP address | 5 per 15 minutes  |
| Failed logins                                               | Username                | 50 per hour       |
| Wrong two-factor codes                                      | Account and IP address  | 5 per 15 minutes  |
| Wrong two-factor codes                                      | Account                 | 50 per hour       |
| Sign-ups                                                    | IP address              | 5 per hour        |
| Email address changes requested                             | Account                 | 5 per hour        |
| Password reset requests                                     | IP address              | 5 per hour        |
| Password reset emails                                       | Account                 | 3 per hour        |
| Apps registered                                             | IP address              | 30 per hour       |
| Follows from a profile page, by visitors from other servers | IP address              | 10 per minute     |
| Client API requests without a token                         | IP address              | 300 per 5 minutes |
| [Feeds](#feeds)                                             | IP address              | 60 per 5 minutes  |
| New [translations](configuration.md#translation)            | Account                 | 60 per 5 minutes  |

Wrong two-factor codes also count toward the limit for their address. After 5 wrong codes in a row, logging in starts again
from the password, and so does waiting more than 5 minutes after typing it.

API requests with a token still count toward password, email, and translation limits. They skip the general API request
limit.

IPv6 addresses are counted by their /64 network. Someone trying many passwords can stop a username from logging in until
the hour is up, including its owner. Counts are kept in memory, so restarting resets them, and each copy of the server
counts on its own.

### Rate limits behind a reverse proxy

If the server is behind a reverse proxy, it has to be [set up correctly](configuration.md#reverse-proxies). Otherwise all
clients can share one limit, or clients can get around the limits by making up their addresses.

A server that gets requests from its own host or private network seems to be behind a misconfigured proxy. It doesn't
limit API requests or feeds from those addresses, so that one client can't lock everyone else out.

### Turning the limits off

To turn the limits off, because you enforce your own elsewhere, set `elysium.rate-limit.enabled=false`. These limits stay
on:

- The [limit on inboxes](../FEDERATION.md#inbox-limits), which can't be replaced by one elsewhere.
- The limit on follows from profile pages, since each one makes this server send a request to a server the visitor
  chooses.
- The limit on [password reset emails](#resetting-a-forgotten-password) to one account, since a limit elsewhere can only
  count by address.

### Attacks from many addresses

These limits only slow down abuse from a small number of addresses. To stop people with many addresses, use
[`approval` or `closed`](#sign-ups). To refuse particular addresses, [block them](#ip-address-blocks).

## Login sessions
Login sessions survive restarts and work across instances that share the database. They expire after 30 minutes of
inactivity by default. Change that with `server.servlet.session.timeout`. Admins can end all of a person’s sessions
with `reset-password`, and users can end their other sessions by changing their password.

**Warning:** PostgreSQL logs can contain session IDs if you log statement parameters.

Keep those logs private. The database and its backups contain only hashes of session IDs.

Viewing the login or sign-up form creates no session. A session begins at login or after someone enters their password
and is prompted for a two-factor code. Before that, the browser keeps the form state in cookies.
