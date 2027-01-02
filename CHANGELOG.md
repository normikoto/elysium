# Changelog

This file records notable changes to Elysium.

Elysium follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic
Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Admins can add alt text to the server thumbnail at `/admin/branding`. Apps can read it in `thumbnail.description`
  from `GET /api/v2/instance`.
- People get a notification when a domain block, the suspension of an account on another server, or their own block of a
  server ends their follows, in apps that support Mastodon's `severed_relationships`. It says how many followers and
  follows they lost, and names the blocked domain or the suspended account. See [Domain
  blocks](docs/accounts.md#domain-blocks).
- People can back up their account at `/settings/backups` or from pleroma-fe, and download a zip of their profile, posts,
  media, favourites, bookmarks, follows, blocks, and mutes. See [Backing up an
  account](docs/accounts.md#backing-up-an-account).
  - Each person can make one a week, and it's kept for a week. Both can be
    [changed](docs/configuration.md#backup-settings).
  - A backup holds a copy of everything its owner has attached to posts, so make sure your media directory has room.
- Admins can create roles at `/admin/roles`, each with a name, color, rank, and permissions, or as only a label. See [Custom
  roles](docs/accounts.md#custom-roles).
  - Roles can be given at `/admin/accounts`, as well as with `set-role`.
  - What moderators can do can be changed, as can the colors of the Admin and Moderator badges.
  - People choose whether to show their role on their profile, as admins and moderators already could. A role can also be
    kept from being shown.
  - Apps that support Mastodon's admin API show each account's role with its permissions, and can list accounts by role.

- People can open a trending link to see the public posts that share it, in apps that support Mastodon's link
  timelines. Only posts from accounts that chose to be discoverable are listed.
  - The first start after upgrading reads through stored posts once to find links, which can take a while on a large
    server.
  - If you use nginx, raise its [response header limit](docs/configuration.md#response-headers-in-nginx), or links with
    long URLs can fail to open.
- Apps that look for Mastodon's `id` on hashtags now find one, which is the hashtag's name.
- Apps can show what each version of an edited post quoted, with Mastodon's `quote` in `GET /api/v1/statuses/:id/history`.
  Versions that were replaced before you upgraded don't have it.
- Apps can feature a hashtag on someone's profile, or stop featuring it, by its name, with Mastodon's
  `POST /api/v1/tags/:id/feature` and `/unfeature`.
- Apps can show the accounts someone endorses on their profile, with Mastodon's `GET /api/v1/accounts/:id/endorsements`.
  - **Endorsements are now public, including those made before you upgraded.** Before, only the person who made them could
    see them. They stay hidden for people who hide who they follow.
  - People can choose at `/settings` to always show or always hide them. Tell your users before you upgrade if they may
    want to remove some first.
- Admins and moderators can warn a local account, and tell its owner why they suspended, limited, or disabled it, marked its
  media sensitive, or removed a post. See [Warnings and appeals](docs/accounts.md#warnings-and-appeals).
  - Warnings are sent from `/admin/accounts`, a report's page, or apps that support Mastodon's admin API. The buttons at
    `/admin/accounts` and the commands still tell nobody.
  - **Apps that support Mastodon's admin API now warn people by default.** Before, they acted on an account without telling
    its owner. Most have a setting for it next to the action.
  - People get a notification in apps that support Mastodon's `moderation_warning`, and an email if they have an address.
    Their warnings are listed at `/settings/warnings`.
  - People can appeal a warning for 20 days, including from a link in the email if they can't log in. Appeals are decided
    at `/admin/appeals` by anyone whose role can suspend accounts, and they get an email about new ones.
- People can choose which notifications to filter in apps that only support Mastodon's older notification policy.

### Changed

- `GET /api/v1/instance` and `GET /api/v2/instance` report Mastodon version 4.3.0 rather than 4.1.0, so apps that check
  the version may show more features.

### Fixed

- Using a frontend on the server's own domain, such as pleroma-fe, no longer logs people out of the website. Before, any
  API request sent with both an access token and the website's cookie did.

## [0.7.0] - 2026-12-29

### Added

- Admins and moderators can see sign-ups, active accounts, retention, reports, storage use, and figures for tags and other
  servers in apps that support Mastodon's admin dimensions, measures, and retention. See [Admin
  metrics](docs/api.md#admin-metrics).
  - Elysium now records which app someone signed up with. Accounts from before you upgraded count as the website's.
  - Elysium now keeps the last day each account was used, rather than removing it after 180 days. Accounts that were last
    used longer ago than that when you upgraded show as never used in retention figures.
- Admins can block email providers at `/admin/email-domain-blocks`, and single addresses at `/admin/email-blocks`, or from
  apps that support Mastodon's admin API. See [Email blocks](docs/accounts.md#email-blocks).
  - A block on a provider can refuse sign-ups or make them wait for approval, and covers domains that use its mail
    servers.
  - Suspending an account now blocks its address until the suspension ends. This doesn't cover accounts that were
    suspended before you upgraded, so block their addresses yourself if you want to stop variants of them.
- Admins can block IP addresses and ranges, at `/admin/ip-blocks` or from apps that support Mastodon's admin API. A block
  can refuse every request, stop sign-ups, or make sign-ups wait for approval, and can expire. The `list-ip-blocks` and
  `remove-ip-block` commands help an admin who's blocked themselves. Behind a reverse proxy, check that it's [set up
  correctly](docs/configuration.md#reverse-proxies) first. See [IP address blocks](docs/accounts.md#ip-address-blocks).
- People can block an account for a set time from apps made for Pleroma, such as pleroma-fe. The block ends by itself, and
  the account's server is told. See [Blocks and mutes](docs/accounts.md#blocks-and-mutes).
- People can sort their bookmarks into folders with pleroma-fe, up to 50 each. Deleting a folder keeps the bookmarks in
  it. See [Bookmark folders](docs/api.md#bookmark-folders).
- People can translate public and unlisted posts from apps that support it, once an admin sets up DeepL or LibreTranslate.
  It's off by default, and sends the posts' text to that service. See [Translation](docs/configuration.md#translation).
- People can turn two-factor login on and off and get new recovery codes from apps made for Pleroma, such as pleroma-fe.
  These apps can replace recovery codes without the password. See [Two-factor
  login](docs/accounts.md#two-factor-login).
- pleroma-fe's notification settings work. Blocking notifications from strangers is the same setting as the notification
  policy's for people you don't follow, and hiding notification contents leaves the sender and text out of push
  notifications. See [Notification policies and
  requests](docs/api.md#notification-policies-and-requests).
- pleroma-fe's live updates work with its streaming setting on. See [Streaming](docs/api.md#errors-and-limits).
- pleroma-fe can show which accounts are blocked or muted, who a post replies to, and whether a thread is muted.
  It can load more than one page of followers, following, blocks and mutes.
  Accounts now include their full address so pleroma-fe can mute a post's domain.
- Clicking a notification in pleroma-fe marks it as seen, without marking the older ones. See [Seen
  notifications](docs/api.md#seen-notifications).
- People can use apps made for Pleroma to change their password or email address, manage aliases, move followers,
  and delete their account. A new email address needs [SMTP](docs/configuration.md#email) and takes effect only
  after confirmation. See [Managing your account](docs/api.md#managing-your-account).
- A moderator role, given with `set-role alice moderator`. See [Admins](docs/accounts.md#admins).
  - Moderators can handle reports, remove posts, suspend, limit, disable, and mark sensitive accounts, answer sign-ups,
    and review trends, at `/admin` and through the admin API.
  - They can't delete accounts, change server settings or domain blocks, or act on admins and other moderators.
  - They get report notifications, and can show a Moderator badge on their profile.
- Admins can show an Admin badge on their profile, at `/settings` or from an app with Pleroma's `show_role`, which
  pleroma-fe offers. Their profile page and apps show it, and other servers don't see it. It's off by default. See
  [Profiles](docs/accounts.md#profiles).
- People can reset a forgotten password with a link emailed to their account's address. It needs an SMTP server, and an
  account with a confirmed address. See [Passwords](docs/accounts.md#passwords).
  - They can ask for it from "Forgot your password?" on the login page, or from apps made for Pleroma, such as
    pleroma-fe, through Pleroma's `POST /auth/password`.
  - NodeInfo's `metadata.mailerEnabled` says whether the server can send email, which pleroma-fe checks before it offers
    the form.
- Apps made for Pleroma, such as pleroma-fe, can quote posts, and list a post's quotes, with Pleroma's `quote_id` and
  `GET /api/v1/pleroma/statuses/:id/quotes`, and see how many times a post was quoted. NodeInfo now lists
  `quote_posting`, so they offer it. See
  [Quotes](docs/api.md#quotes).
- People signing up with an invite can give an email address, on `/signup` or from an app, if the server has an SMTP
  server. Their account is ready straight away, and the address is kept once they open the link emailed to it. See
  [Invites](docs/accounts.md#invites).
- Admins can choose related servers at `/admin/bubble` for a bubble timeline, as on Akkoma, which shows public posts from
  this server and the servers on the list. Apps that support it, such as akkoma-fe, show it once the list has a server.
  The list is public. See [Bubble timeline](docs/accounts.md#bubble-timeline).
- Apps can let someone authorize another account from a browser that's already logged in, with Mastodon's
  `force_login` on `/oauth/authorize`. They're asked to log in again, and stay logged in as before if they don't.
  Mastodon's `lang` is accepted too, but the pages stay in English. See [OAuth](docs/api.md#oauth).
- Apps that signed someone up can send the email that confirms their address again, to the same address or a corrected
  one, with Mastodon's `POST /api/v1/emails/confirmations`. The new link expires when the first one would have. See
  [Signing up](docs/api.md#signing-up).
- Apps that ask for accounts to follow, with Mastodon's suggestions API, get an empty list rather than an error. The
  server doesn't suggest accounts.
- Apps made for Pleroma, such as pleroma-fe and akkoma-fe, can import follows, blocks, and mutes with Pleroma's
  `follow_import`, `blocks_import`, and `mutes_import` APIs. They take Pleroma's lists, which can have several accounts
  on a line, as well as Mastodon's files. See [Importing and exporting follows, blocks, and
  mutes](docs/accounts.md#importing-and-exporting-follows-blocks-and-mutes).
- People can describe their avatar, header, and background for those who can't see them, at `/settings` or from an
  app with Mastodon's `avatar_description` and `header_description` and Akkoma's
  `pleroma_background_image_description`. Descriptions are sent to other servers, and those from other servers are
  shown too. See [Profiles](docs/accounts.md#profiles).
- Reports can cite the server's rules, which Mastodon's apps offer when someone reports an account for breaking them.
  The report's page at `/admin/reports` shows which rules it cites. A rule that's deleted is still shown on the reports
  that cite it.
- Apps made for Pleroma can filter notifications with `include_types[]` and `exclude_visibilities[]`, and dismiss
  several at once with `DELETE /api/v1/notifications/destroy_multiple`. See [Notifications](docs/api.md#notifications).
- Admins can set the server's name, icon, and thumbnail alongside its Markdown description at `/admin/branding`.
  Server listings and link previews show up to 200 characters from the description. See
  [Name, description, and icon](docs/accounts.md#name-description-and-icon).

  **Warning:** If you set both descriptions on an unreleased build, upgrading discards the short one. Copy any text
  you want to keep into the Markdown description first. If the Markdown description is blank, the short one becomes
  the description.
- Admins can turn on allowlist mode at `/admin/domain-allows`, so that this server federates only with the servers they
  allow, as with Mastodon's limited federation mode. The allowed servers can be managed there or with Mastodon's admin
  domain allows API. Turning the mode on removes what's stored from every server that isn't allowed, as a suspension
  does. See [Allowlist mode](docs/accounts.md#allowlist-mode).
- Admins can keep tags, links, and posts out of trends, and approve them again, at `/admin/trends` or with Mastodon's
  admin trends API. Set `elysium.trends.review-required` to `true` so that only what an admin approves trends. See
  [Trends](docs/accounts.md#trends).
- Admins can disable a local account's logins without suspending it, as Mastodon does. The account stays public and
  keeps federating, but can't log in, and its apps are refused until it's enabled again. Disable an account at
  `/admin/accounts`, with `disable-account` and `enable-account`, or with Mastodon's `disable` account action and
  `enable` endpoint. See [Disabling logins](docs/accounts.md#disabling-logins).
- Apps that use Mastodon's admin API can list, approve, and reject sign-ups that wait for approval, and use
  `GET /api/v2/admin/accounts`. Both admin account lists take more of Mastodon's filters, and accounts have `disabled`,
  `approved`, `confirmed`, and `invite_request`. See [Using the API](docs/api.md#admin-accounts).
- People can have all the media they post marked sensitive, whatever their app asks for, at `/settings` or with the
  "Always mark media as sensitive" setting in Mastodon's apps (`source[sensitive]`). See
  [Profiles](docs/accounts.md#profiles).
- People can choose the default visibility of their posts and boosts, public, unlisted, or followers only, at
  `/settings` or with their app's default post visibility setting (`source[privacy]`). It applies whenever an app
  doesn't say. See [Profiles](docs/accounts.md#profiles).
- People can choose the language of their posts, at `/settings` or with their app's posting language setting
  (`source[language]`). It applies whenever an app doesn't say. See [Profiles](docs/accounts.md#profiles).
- People can choose who can quote their new posts, and whether other quotes are refused or wait for their approval, at
  `/settings` as well as in their app.
- Admins can have a local or remote account's media marked sensitive, as Mastodon does. Its posts with media are marked
  from then on, and its earlier posts stay as they are. Mark an account at `/admin/accounts`, with `sensitize-account`
  and `unsensitize-account`, or with Mastodon's `sensitive` account action and `unsensitive` endpoint. See
  [Marking media sensitive](docs/accounts.md#marking-media-sensitive).
- People can choose which media is hidden, only media marked sensitive, none, or all, and whether posts with content
  warnings start expanded, at `/settings`. Apps that read Mastodon's preferences follow these, and so do the server's
  pages while people are logged in. See [Profiles](docs/accounts.md#profiles).
- Admins can set the address of the server's status page with `elysium.instance.status-page-url`, for apps to link to.
  `GET /api/v2/instance` has it in `configuration.urls.status`. See [Server
  settings](docs/configuration.md#server-settings).
- Apps can use `source[indexable]` to show and change whether anyone can find someone's public posts in search.
  See [Profile](docs/api.md#profile).
- Apps that look for Mastodon's `source[hide_collections]` can show whether someone hides their followers and follows.
  See [Profile](docs/api.md#profile).
- Apps can fetch several accounts or statuses at once with Mastodon's `GET /api/v1/accounts?id[]=` and
  `GET /api/v1/statuses?id[]=`.

### Changed

- `compose.yaml` runs PostgreSQL 19, which can't read a database made by PostgreSQL 18. If you use Docker Compose, move
  your database when upgrading, or it won't start. To stay on PostgreSQL 18 for now, change the image in the new
  `compose.yaml` back to `postgres:18-alpine`. Servers that use their own PostgreSQL don't need to do anything.

  Before replacing `compose.yaml`, stop Elysium and save the database to a file. Check that the last command didn't
  report an error before going on.
  ```shell
  docker compose stop app
  docker compose exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > elysium.dump
  ```

  Then stop PostgreSQL with `docker compose down`, without `-v`, which would delete your data. Replace `compose.yaml`
  with the release copy, set the old database aside, and restore the file into a new one.
  ```shell
  docker compose run --rm --no-deps postgres mv /var/lib/postgresql/18/docker /var/lib/postgresql/18/docker-old
  docker compose up -d --wait postgres
  docker compose exec -T postgres sh -c 'pg_restore --exit-on-error -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < elysium.dump
  docker compose pull
  docker compose up -d
  ```

  Once [the server works](docs/installation.md#checking-that-it-works), you can delete `elysium.dump`, which holds
  private data, and the old database. Deleting them can't be undone.
  ```shell
  docker compose exec postgres rm -r /var/lib/postgresql/18
  ```
- Authorized fetch is on by default, so other servers have to sign their requests to read your users' profiles, posts,
  and follower lists. Blocked servers and suspended accounts on other servers can't read them, and neither can servers
  that never sign their requests. Web pages stay public. When upgrading, set
  `elysium.federation.authorized-fetch=false` to keep the previous behavior. See [Authorized
  fetch](docs/configuration.md#authorized-fetch).
- The server's languages are set with `elysium.instance.languages`, and default to `en`. `GET /api/v1/instance` and
  `GET /api/v2/instance` list them in `languages`, which was empty. See [Configuration](docs/configuration.md).
- The server's pages show the text of a post that's marked sensitive but has no content warning, and hide only its
  media, as Mastodon does. Before, they hid the whole post.
- Notifications and bookmarks have whole-number IDs, as on Mastodon and Pleroma, so that pleroma-fe shows every
  notification, loads older notifications and bookmarks, and marks notifications as read and dismisses them. Upgrading
  renumbers existing notifications and bookmarks, and keeps each user's place in their notifications. Apps may load
  notifications again from the newest once, since the old IDs they saved are refused.
- `GET /api/v1/instance` and `GET /api/v2/instance` report Mastodon version 4.1.0 rather than 4.0.0, so apps that check
  the version may show more features.

### Fixed

- Numbered lists in new posts from other servers start at the number their author gave, rather than always at 1.
- Mutes made in pleroma-fe with a time limit end when they should. Before, they were permanent. Existing ones stay
  permanent until they're lifted or made again. See [Blocks and mutes](docs/api.md#blocks-and-mutes).
- pleroma-fe can save the profile, and its profile settings, rather than getting an error for the Pleroma settings it
  sends. `hide_follows` and `hide_followers` both hide the two lists, as `hide_collections` does, and `actor_type`
  sets whether the account is a bot. The settings for what Elysium always does, such as `hide_favorites`, are accepted
  with that value only. See [Profile](docs/api.md#profile).
- Sengi can log in. Apps that send a token request's fields in both the URL and a JSON body got `invalid_client`.
- pleroma-fe and akkoma-fe can log in. Their login button opens the server's login and authorization pages, since
  the server doesn't take passwords from apps. They ask for Pleroma's `admin` scope, which only works for admins, and
  which the server refused before.
- Commands run with `./gradlew bootRun --args='...'`, such as `create-user`, run again. They started the server
  instead.
- akkoma-fe can start. NodeInfo is now also at Pleroma's `/nodeinfo/2.0.json` and `/nodeinfo/2.1.json`, and has the
  Pleroma metadata that akkoma-fe reads at startup. NodeInfo's `metadata.features` also lists `polls` and `editing`. See
  [NodeInfo](FEDERATION.md#nodeinfo).
- pleroma-fe shows the federated and bubble timelines in its menus, and asks for an email address when signing up
  without an invite. NodeInfo now has Pleroma's `metadata.federation` and `metadata.accountActivationRequired`, without
  which pleroma-fe skipped the rest of NodeInfo and treated the server as not federating. See
  [NodeInfo](FEDERATION.md#nodeinfo).
- pleroma-fe and akkoma-fe read the server's settings at startup, including its post length limit and its Web Push
  key, so they can turn on push notifications. `GET /api/v1/instance` now has Pleroma's `pleroma` object, without which
  they stopped reading it. See [Instance](docs/api.md#instance).
- Previewing a post in pleroma-fe or akkoma-fe no longer publishes it. Each pause in typing could publish the draft
  again. See [Posting](docs/api.md#posting).
- akkoma-fe can load timelines, profiles, and other lists that have less than a page of posts to show. It showed "Error
  fetching timeline" instead.
- pleroma-fe shows a post and its replies when someone opens it. The page was blank, since posts didn't have Pleroma's
  `conversation_id`. See [Context](docs/api.md#context).
- pleroma-fe keeps its settings, such as muted words and highlighted accounts, with the account, so they're the same in
  every browser. Saving them failed before. They're deleted with the account. See [Profile](docs/api.md#profile).

## [0.6.0] - 2026-12-09

### Added

- Each account has an RSS, an Atom, and a JSON Feed of its public and unlisted posts, such as `/users/alice.rss`,
  `/users/alice.atom`, and `/users/alice.feed.json`, without boosts or replies to other people, as on Mastodon. Readers
  list a post with a content warning by its warning. Profile pages link to all three feeds, so feed readers find them
  from a profile's address. Feeds
  are limited to 60 every 5 minutes from one address, and `elysium.rate-limit.enabled=false` turns this off with the
  other limits. See [Profiles](docs/accounts.md#profiles) and [Rate limits](docs/accounts.md#rate-limits).
- Apps that retry posting with the same `Idempotency-Key` no longer post twice. A retry within an hour gets the post
  that the first request made, as on Mastodon.
- The web interface has a Search page for posts, users, and hashtags. Searching posts requires logging in.
- Posts can be written in several languages, as ActivityPub's `contentMap` allows. Apps can post them with
  `translations`, and their Translate buttons show the other languages. Posts from other servers keep all their
  languages, and posts from here send all of theirs. See [Using the API](docs/api.md#languages) and
  [Federation](FEDERATION.md#receiving-statuses).
- Pleroma and Akkoma frontends show the server's custom emoji in their pickers, through Pleroma's
  `GET /api/v1/pleroma/emoji`. Emoji are grouped by category. See [Using the API](docs/api.md#emoji-and-hashtags).
- Client API requests without a token are limited to 300 every 5 minutes from one address, as on Mastodon. Requests over
  the limit get 429. `elysium.rate-limit.enabled=false` turns this off with the other limits. See [Rate
  limits](docs/accounts.md#rate-limits).
- Admins can limit a server or an account, as Mastodon does. A limited account's posts stay out of public timelines,
  trends, and the directory, its notifications are filtered for people who don't follow it, and its follows wait for
  approval. Limit a server at `/admin/domain-blocks`, and an account at `/admin/accounts` or with `limit-account`.
  Apps can use Mastodon's `silence` severity and account action, and accounts have `limited`. See [Limiting
  accounts](docs/accounts.md#limiting-accounts).
- The notification policy for limited accounts now takes effect. By default it filters their notifications.
- Failed deliveries to other servers are logged with the activity, the inbox, and the reason, such as a refused
  connection or an error status, and say when they'll be tried again. Setting
  `logging.level.dev.biribiri.elysium.federation=DEBUG` also logs why activities from other servers were refused or
  ignored. See [Federation logs](docs/configuration.md#federation-logs).
- Elysium accepts forwarded activities with an integrity proof made with the experimental, post-quantum
  `mldsa44-jcs-2024` cryptosuite. Every account and the instance actor now have an ML-DSA-44 key, and
  `elysium.federation.ml-dsa-proofs=true` publishes it and adds such a proof to outbound activities, though that breaks
  federation with Fedify servers. The first startup after upgrading may take a few seconds longer on servers with many
  accounts, because Elysium generates keys for existing accounts.
  See [ML-DSA proofs](docs/configuration.md#ml-dsa-proofs) and [Integrity proofs](FEDERATION.md#integrity-proofs).
- Elysium accepts RFC 9421 HTTP signatures from other servers made with Ed25519 or post-quantum ML-DSA-44 keys, which
  those servers list in their actors' `assertionMethod`. Elysium still signs its own requests with RSA. See
  [HTTP Signatures](FEDERATION.md#http-signatures).

### Changed

- Domain blocks that don't suspend or limit a server are now labeled "No action", as on Mastodon, rather than "Limited".
  Through the API, a new block's `severity` defaults to `silence`, as on Mastodon, rather than being required.
- The published list of domain blocks includes limited servers, with `severity` set to `silence`.
- A hashtag search through the API always lists the tag searched for first, even when public posts use it. Before,
  `offset` skipped one hashtag on the second page when the tag wasn't used, and a used tag could show up twice.
- A background job that fails because another server couldn't be reached is logged as one line, without a stack trace,
  at `INFO` until it's given up on.
- The container image and `elysium.service` turn on Java's compact object headers, which lowers memory use. If you run
  Elysium as a service, install the new `elysium.service` and run `systemctl daemon-reload`, then restart it.

### Fixed

- Votes in a followers-only poll count from anyone on a server it was sent to. Before, only the author's followers
  could vote, so people who saw it on their server another way, such as through a boost, couldn't. See
  [Federation](FEDERATION.md#voting-in-a-local-poll).
- When an account on another server moves to an account here that approves followers by hand, people here who followed
  the old account follow the new one straight away, as on Mastodon. Before, each of them had to be approved again. See
  [Federation](FEDERATION.md#moving-accounts).

## [0.5.0] - 2026-11-30

### Added

- Admins can publish suspended domains at `GET /api/v1/instance/domain_blocks` by setting
  `elysium.domain-blocks.publish=true`. The endpoint returns 404 by default. See [Configuration](docs/configuration.md).
- Admins can write an instance description in Markdown at `/admin/description`. It appears on the server's front page.
  Apps can read the full HTML or show a short plain-text excerpt.
  See [Instance description](docs/accounts.md#name-description-and-icon).
- Elysium publishes its accounts' WebFinger addresses in their ActivityPub actor documents (FEP-2c59). It also uses
  verified addresses from other servers, so accounts can be found and shown with an address on a different domain
  from their actor URL. Admin domain blocks cover either domain, as on Mastodon, and the admin account and report pages
  show the hosting server when it differs. See [Federation](FEDERATION.md#webfinger) and [Domain
  blocks](docs/accounts.md#domain-blocks).
- Apps can list the server's known federation peers through `GET /api/v1/instance/peers`. The count appears in
  `stats.domain_count` in `GET /api/v1/instance`. Admins can hide the list with `elysium.peers.publish=false`. See
  [Using the API](docs/api.md#instance) and [Configuration](docs/configuration.md).
- Apps and other servers can show blurred previews of sensitive media using BlurHash. New image uploads and supplied
  thumbnails include a BlurHash. Elysium’s web pages show these previews inside the content warning until it’s opened.
- Admins can give the server a background on `/admin/background`, which pleroma-fe and akkoma-fe show behind
  everything in place of their own. It's an image of up to `elysium.profiles.max-image-size`, kept as profile
  backgrounds are. See [Accounts](docs/accounts.md#background) and [Using the API](docs/api.md#instance).
- Articles, Lemmy posts, PeerTube videos, events, and other kinds of posts from other servers now show up as posts with
  their title, their text, and a link to the original, instead of being left out. Replies to them now show as
  replies too. See [Federation](FEDERATION.md#other-object-types).
- People can keep unwanted notifications out of sight with Mastodon's notification policies, from apps that support
  them, such as Mastodon's. Notifications from kinds of accounts a person chooses, such as ones they don't follow, new
  accounts, or bots, can be filtered into requests to look at later, or dropped. Filtered direct messages also stay out
  of their conversations until the request is accepted. See [Using the
  API](docs/api.md#notification-policies-and-requests).
- Featured hashtags now federate, as on Mastodon. Other servers are told which hashtags people here feature on their
  profiles, and accounts on other servers show the hashtags they feature, in apps that show featured tags. See
  [Federation](FEDERATION.md#featured-tags).
- Apps can show trending hashtags, posts, and links through the Mastodon API. Trends update automatically from recent
  public activity. Set `elysium.trends.enabled=false` to hide them. See [Trends](docs/api.md#trends). The first
  startup after upgrading may take longer on servers with many posts.
- Admins can have other servers' old posts removed, as Mastodon's content cache retention does, by setting
  `elysium.statuses.remote-retention`, such as to `90d`. Posts that people here interacted with are kept. It's off
  unless set. See [Posts from other servers](docs/configuration.md#posts-from-other-servers).
- Profile backgrounds now federate, as on Sharkey and Akkoma. Other servers that support them show the backgrounds
  people set here. Backgrounds of accounts on those servers show in apps that support Pleroma's backgrounds, such as
  Akkoma-FE, and are downloaded and kept like their avatars and headers. Changing only a background now tells
  followers' servers that the profile changed. See [Federation](FEDERATION.md#actors).

### Changed

- On desktop, the pages under settings, such as changing your password, are now as wide as the main settings page.
  The admin pages that were narrower than the rest, such as the admin front page, are now as wide as the others.
- A path that doesn't exist now gets 404 instead of 403, or 401 under `/api`, as on Mastodon. A path that exists still
  gets 403 or 401 when the request isn't allowed.
- `compose.yaml` passes every setting in `.env` to the server, so any setting from [Configuration](docs/configuration.md)
  can go there, not only those in `.env.example`. A variable in `.env` that the server reads as a setting now takes
  effect, where before it was ignored. To upgrade, download the release's `compose.yaml` over yours.
- The settings page and the server's other pages now match the look of profiles: each sits on a card like a
  profile's, with its sections divided, and the settings page lists the pages for your account together at the bottom.
- Profile fields on the settings page now show each name beside its value, with a button to remove a field and one to
  add another, as Iceshrimp.NET does. Without scripts, the page still offers blank rows up to the limit.
- A post's page now shows its whole thread, as Nitter does: the posts it replies to above it, joined by a line, and
  its replies below, each conversation on a panel of its own. It also shows its author's profile background, as their
  profile does. Posts that quote another now show the quoted post in a box beneath their text, on every page, once its
  author has approved the quote.
- Private mentions from accounts someone doesn't follow are now filtered into requests by default, as on Mastodon,
  for existing accounts too. They aren't pushed, and don't appear in notifications or conversations until the person
  accepts the request. Each person can turn this off in their app.
- Project relicensed to GNU Affero General Public License 3.0 (or later).
- Elysium now runs on Spring Boot 4.2, which renames the setting that trusts a reverse proxy's forwarded headers.
  `server.forward-headers-strategy=native` is now `server.request.header.forwarded.strategy=web-server`. The old name
  still works for now, but setting both stops the server from starting. To upgrade, replace the old setting with the
  new one wherever you set it. With Docker Compose, download the release's `compose.yaml` over yours, which sets the
  new one, and remove `SERVER_FORWARD_HEADERS_STRATEGY` from `.env` if it's there. See [Reverse
  proxies](docs/configuration.md#reverse-proxies).
- A large backlog of deliveries to one server drains faster when that server answers quickly, up to about 900 a minute
  for each copy of Elysium instead of about 180. See [Job queue](docs/accounts.md#job-queue).
- The limit on fetches that other servers' activities cause from one server is now shared by every copy of Elysium,
  and survives restarts. Each sending server also gets only a quarter of it, so that one server sending many such
  activities can no longer make others' wait for an hour, or be dropped. See
  [Federation](FEDERATION.md#forwarded-activities).
- Federation's logs now come from `dev.biribiri.elysium.federation` instead of `dev.biribiri.elysium.activitypub`. If
  you set a log level for federation, such as with `LOGGING_LEVEL_DEV_BIRIBIRI_ELYSIUM_ACTIVITYPUB`, rename it to
  `LOGGING_LEVEL_DEV_BIRIBIRI_ELYSIUM_FEDERATION`.

### Fixed

- A public reply to someone followed here is no longer lost when it arrives before the post it replies to, such as
  when another server forwards it. It waits for that post, or fetches it, and both are kept. See
  [Federation](FEDERATION.md#receiving-statuses).
- When several copies of Elysium share a database and one stops in the middle of delivering a post, deleting that post
  no longer holds up the deletion's delivery to that server for half an hour.
- Once a followers-only or direct post is deleted, or removed from another server, replies to it from other people no
  longer show who wrote it to people who couldn't see it.

## [0.4.0] - 2026-11-26

### Added

- Elysium can serve metrics for Prometheus on a separate port, set with `management.server.port`, including deliveries
  to and from other servers and the background job queue. They're off by default. See
  [Metrics](docs/configuration.md#metrics).
- Elysium now serves each public conversation that starts here as a FEP-f228 collection of posts, named by the
  `context` of its posts, so forums such as NodeBB and Discourse, and other servers that read it, can show the whole
  conversation. See [Federation](FEDERATION.md#threads).
- When someone opens a conversation from another server whose posts name a FEP-f228 `context`, as NodeBB, Discourse,
  Lemmy, PieFed, and Mastodon's do, Elysium fills it in from that list of the conversation's posts, rather than only
  from replies. See [Federation](FEDERATION.md#fetching-threads).
- When a reply from another server arrives before the post it answers, Elysium now fetches that post and the ones
  above it in the background, so the conversation shows without anyone opening it first. See
  [Federation](FEDERATION.md#fetching-threads).
- People can choose to be listed in the directory, at `/settings` or from an app, as on Mastodon. Anyone can browse
  this server's listed accounts at `/directory`, linked from the front page, and apps can list them with Mastodon's
  `GET /api/v1/directory`, along with the accounts on other servers that chose the same. Other servers are told about
  the choice, as `discoverable`. It's off for everyone until they choose it, and you can turn the directory off with
  `elysium.profiles.directory`. See [Profiles](docs/accounts.md#profiles) and [Using the API](docs/api.md#directory).
- People can sign up from apps that offer it, such as Mastodon's, through `POST /api/v1/accounts`. The same sign-up
  mode, invites, email confirmation, approval, and limits apply as at `/signup`. The app gets a token for the new
  account, which starts working once the account is ready. See [Sign-ups](docs/accounts.md#sign-ups) and [Using the
  API](docs/api.md#signing-up).
- Apps that still read the direct timeline, `GET /api/v1/timelines/direct`, such as pleroma-fe, can show direct
  messages. Mastodon removed it, but Pleroma still has it. See [Using the API](docs/api.md#timelines).
- People can feature up to 10 hashtags on their profile from an app, as on Mastodon, and apps can list an account's
  featured hashtags and its posts with one of them. Featured hashtags aren't sent to other servers. See [Using the
  API](docs/api.md#tags).
- People can follow hashtags from an app, as on Mastodon. Public posts with a followed hashtag appear in their home
  timeline, including posts from accounts they don't follow, unless the author is blocked or muted. Only posts that
  reach this server appear, because other servers aren't told about tag follows. See [Using the
  API](docs/api.md#tags).
- Notifications include Pleroma's `pleroma.is_seen`, so apps that use it can show which are new, and apps can mark
  them as seen with Pleroma's `POST /api/v1/pleroma/notifications/read`. A notification is seen once the notifications
  marker reaches it, as with unread counts. See [Using the API](docs/api.md#seen-notifications).
- Apps can send push notifications to phones and browsers through `/api/v1/push/subscription`, as on Mastodon,
  including Pleroma's `pleroma:emoji_reaction` for emoji reactions. The server creates its push key the first time
  it's needed, and nothing has to be configured. Elysium only sends to push services on public addresses. See [Using
  the API](docs/api.md#push-notifications).
- People can mark their account as a bot, or say they're a cat as Misskey has it, at `/settings` or in an app. Bots are
  sent to other servers as `Service` actors, and cats with Misskey's `isCat`, which Elysium now reads from other servers
  too. Profile pages show both. Apps get `bot`, and Elysium's own `is_cat`, through `update_credentials` and on
  accounts. See [Profiles](docs/accounts.md#profiles), [Using the API](docs/api.md#profile), and
  [Federation](FEDERATION.md#actors).
- NodeInfo and the instance API now publish active account counts for server lists and apps. NodeInfo includes
  `activeMonth` and `activeHalfyear`, and `GET /api/v2/instance` reports accounts active in the past 30 days in
  `usage.users.active_month`. `GET /api/v1/instance/activity` reports 12 weeks of posts, logins, and sign-ups.

  Elysium records the days each account is active starting with this upgrade, so the initial counts will be low. Set
  `elysium.usage.publish=false` to hide the counts. See [Using the API](docs/api.md#instance) and
  [Federation](FEDERATION.md#nodeinfo).
- People can import and export the accounts they follow, block, and mute as CSV files at `/settings/imports`, in the
  same format as Mastodon, so they can bring them along when moving between servers. An import only adds to what they
  already follow, block, or mute. See [Importing and exporting follows, blocks, and
  mutes](docs/accounts.md#importing-and-exporting-follows-blocks-and-mutes).
- People can enable automatic post deletion at `/settings/post-cleanup`, as on Mastodon. They choose how old posts
  must be and which ones to keep, such as pinned posts, direct messages, or posts with enough favourites. Cleanup also
  undoes old boosts and deletes posts in small batches so other servers receive fewer deletions at once. See [Deleting
  old posts automatically](docs/accounts.md#deleting-old-posts-automatically).
- Set `elysium.instance.account-domain` to give users addresses such as `@alice@social.example` when Elysium runs at
  `https://elysium.social.example`. Set up the WebFinger redirect on the account domain. Existing users’ addresses
  change on restart, and other servers learn the new ones when they refresh the accounts. See [Account
  domain](docs/configuration.md#account-domain).
- Apps can search for accounts through the Mastodon API's `GET /api/v1/accounts/search`, which they use to suggest
  people while someone writes a mention. Both searches can now find only the accounts the user follows, as Mastodon's
  web app does when adding people to a list. See `docs/api.md`.
- Apps can show which of the people someone follows also follow an account, through the Mastodon API's
  `GET /api/v1/accounts/familiar_followers`. An account that hides its followers doesn't have them shown.
- Every account and the instance actor now publish an Ed25519 key in their actor documents (FEP-521a). Outbound
  activities use that key to carry an integrity proof (FEP-8b32), so peers can verify activities they receive through
  a relay. The first startup after upgrading may take a few seconds longer on servers with many accounts because
  Elysium generates keys for existing accounts. See [Integrity proofs](FEDERATION.md#integrity-proofs).
- Elysium now accepts forwarded activities with a valid integrity proof from the author’s server (FEP-8b32). This
  includes replies that Mastodon forwards when the author’s server signs them, as Mitra, Elysium, and Fedify-based
  servers do. These deliveries now work even if the origin is down or refuses a fetch. See [Forwarded
  activities](FEDERATION.md#forwarded-activities).
- People can remove someone from their followers without blocking them, from apps that support it, through the
  Mastodon API's `POST /api/v1/accounts/:id/remove_from_followers`. A follower on another server is told, and can follow
  again later.
- Announcements, as on Mastodon. Admins write them at `/admin/announcements`, and apps show them through the Mastodon
  API's `GET /api/v1/announcements`, where people can dismiss them and react to them with emoji. See `docs/accounts.md`
  and `docs/api.md`.
- People get an `update` notification when a post they boosted is edited, as on Mastodon. See `docs/api.md`.
- When following someone from an app, people can choose to hide that account's boosts, to see only its posts in some
  languages, and to be notified of its new posts, as on Mastodon. Following again changes these choices. Apps could
  send them before, but they were ignored, so existing follows show boosts and every language, and don't notify.
- Apps can list a user's favourites, and who favourited or boosted a post, through the Mastodon API's
  `GET /api/v1/favourites`, `GET /api/v1/statuses/:id/favourited_by`, and `GET /api/v1/statuses/:id/reblogged_by`.
- Admins can write the server's rules on the admin page. The sign-up page lists them, and apps show them through the
  Mastodon API's `GET /api/v1/instance/rules` and the instance endpoints. Reports can't cite them yet. See
  `docs/api.md`.
- Apps can read a user's posting and reading defaults through the Mastodon API's `GET /api/v1/preferences`. Only the
  quote policy can be changed so far. See `docs/api.md`.
- People can mute a thread from apps that support it, through the Mastodon API's `POST /api/v1/statuses/:id/mute` and
  `/unmute`, to stop getting notifications about its posts. See `docs/api.md`.
- Private notes on accounts, as on Mastodon, for apps that support them. Only the person who writes a note sees it, and
  it's never sent to other servers. See `docs/api.md`.
- People can endorse accounts they follow from apps that support it, through the Mastodon API's
  `POST /api/v1/accounts/:id/endorse` and `/unendorse`, or the older `/pin` and `/unpin`, and apps can list them with
  `GET /api/v1/endorsements`. Endorsements aren't sent to other servers. See `docs/api.md`.
- People can give their profile a background image, which is shown behind it on its page here, at `/settings` or from
  apps that support Pleroma's profile backgrounds, such as Pleroma-FE and Akkoma-FE. Backgrounds aren't sent to other
  servers, and those from other servers aren't shown. See `docs/accounts.md` and `docs/api.md`.

### Changed

- The web pages' top bar now stays at the top of the window as you scroll, and the "Edit your profile" button on your
  own profile sits at the right.

### Fixed

- The Mastodon API now accepts trailing slashes, as Mastodon does. Apps such as Brutaldon can connect using paths like
  `/api/v1/instance/` or `/api/v2/instance/`, which previously returned 401.
- The settings page is wider, and the avatar and header previews fit within the page instead of being shown at the
  uploaded image's full size.

## [0.3.0] - 2026-11-20

### Added

- Bookmarks, as on Mastodon, for apps that support them. They're private, and search finds bookmarked posts. See
  `docs/api.md`.
- Profile pages have a follow button. Visitors from other servers can enter their address to follow from their own server,
  and people here can follow from profiles on Mastodon and other servers that support remote follow. See
  `docs/accounts.md` and `FEDERATION.md`.
- Profile links on remote accounts show as verified when the linked website links back to the account with `rel="me"`.
  Previously stored profiles are checked when they're next fetched.
- Moving accounts, as on Mastodon. Someone moving here adds their old account as an alias at `/settings/aliases`
  first. Someone moving away moves their followers at `/settings/move`, which needs their password and works once
  every 30 days. Their account keeps working here, but shows as moved.

  When an account that people here follow moves, they're moved to follow the new account, with its lists, blocks, and
  mutes carried over, and get a `move` notification. See `docs/accounts.md`, `docs/api.md`, and `FEDERATION.md`.
- Scheduled posts, as on Mastodon, for apps that support them. A post can be scheduled more than a minute ahead, and
  is posted within about a minute of its time. Each user can have up to 300 scheduled, and 25 on one day. One that can
  no longer be posted then, such as a reply to a post that's been deleted, is dropped.

  See `docs/api.md`.
- People who approve followers by hand can choose at `/settings` to approve requests from people they follow straight
  away. Turning it on approves those requests that are already waiting. See `docs/accounts.md`.
- People can choose whether the quotes of their posts that aren't approved straight away, such as those of people who
  don't follow them when only followers' quotes are, are rejected or wait for them to approve by hand. They can choose
  it for all of their new posts or for each one, in apps that support it, and review quotes with GoToSocial's
  interaction requests. Quotes waiting for them give a `pending.quote` notification. A rejected quote can be approved
  later.

  Someone whose quote was rejected or revoked can ask again, at most once an hour, from here or from their server, and
  asking again always waits for the quoted author. See `docs/api.md` and `FEDERATION.md`.
- Editing a post can change what it quotes, or remove the quote, in apps that send `quoted_status_id` when editing.
  Mastodon doesn't allow this. A new quote is approved as it would be in a new post. See `docs/api.md` and
  `FEDERATION.md`.

### Changed

- Followers-only pinned posts now show on profiles from other servers, such as Mastodon, to people here who follow the
  account. Pins are read signed as the account here that has followed it the longest. Other servers that ask for a
  user's pins, signed as one of their followers, now get their followers-only pinned posts too, if that follower could
  already fetch them. See `FEDERATION.md`.
- Blocking someone revokes their quotes of your posts for good, as though you had revoked each one, and tells their
  server. Unblocking them doesn't bring the quotes back, though they can then ask again. Blocks made before upgrading
  don't revoke anything.
- A post that another server forwards, such as a reply that Mastodon passes on to the followers of the account being
  replied to, is now kept when the server it came from serves the post but not the activity that created it, as long as
  it was posted in the last 3 days. A forwarded edit of a post, such as Mastodon's, is now applied the same way. Before,
  both were dropped.
- The public pages have a new look, with light and dark themes that follow the visitor's device. Posts show their
  author's name and avatar, and how many replies, boosts, and likes they have. Profiles show how many posts, follows, and
  followers the account has, and have tabs for posts with replies, at `/users/<username>/with_replies`, and posts with
  media, at `/users/<username>/media`.
- Background fetches for a peer already handling other Elysium fetches now wait and retry after a few seconds, up to a
  minute for jobs that have waited longer. Previously those jobs failed and retried a minute or more later, and a
  large backlog could exhaust retries. Searches and mentions in new posts now wait up to two seconds per lookup when
  the peer is busy. Scheduled posts skip that wait.
- An edit from another server of an older post that never arrived here, such as one whose delivery was held up, now
  stores it, in its place by date and without notifying anyone. Older direct messages are still left out. Before, edits
  of posts more than 3 days old were dropped.
- Approving a follow request gives the user a follow notification from the new follower, in place of the request's
  notification. That includes requests approved automatically, which can give several at once, such as when a user stops
  approving followers by hand. Requests approved before upgrading don't get one.
- Elysium checks each upload’s own size limit before receiving its body. Uploads must include a length, and chunked
  uploads without one are rejected. Browsers and nginx provide a length, but apps that send chunked uploads through a
  streaming proxy such as Caddy may now fail. See [Media](docs/configuration.md#media).
- Copies of other servers' avatars and headers are removed after `elysium.attachments.remote-cache-retention`, as
  attachments' copies are. Copies kept before upgrading count from the upgrade.
- An attachment, avatar, or header from another server whose copy was removed, or that hasn't been copied yet, is
  downloaded when someone views it, rather than loaded from its server, so the other server doesn't see your users'
  addresses. Apps get a `/media_proxy/` URL for it, as on Mastodon. Attachments whose copies were removed before
  upgrading come back this way too.
- Visitors who aren't logged in no longer get a login session. Before, each visit to the login or sign-up page, or to an
  app's link for logging in, stored one in the database, with no limit on how many. Login and sign-up forms that are
  open while you upgrade have to be reloaded before they can be sent.
- An activity that's waited 3 days for its turn to be sent to a busy server gives up, as one for a server that keeps
  failing already did, rather than being sent days late.
- The job queue's **History** no longer lists runs where a job only waited, such as for a busy server. A large backlog for
  a server that answers slowly used to add hundreds of thousands of these a day.

## [0.2.1] - 2026-11-17

### Added

- Each release now has the server as a JAR, and a container image on `ghcr.io/normikoto/elysium` for amd64 and arm64
  machines, so installing no longer needs a checkout or a JDK. See `docs/installation.md`.

### Changed

- `compose.yaml` runs the image from the newest release, rather than one built locally. To upgrade with Docker Compose,
  download the release's `compose.yaml` over yours and keep your `.env`, then run `docker compose pull` and
  `docker compose up -d`. To keep running an image you build yourself, see "Building from source" in
  `docs/installation.md`.

## [0.2.0] - 2026-11-17

### Added

- Authorized fetch, as with Mastodon's `AUTHORIZED_FETCH`, for other servers to have to sign their requests to read
  your users' profiles, posts, and follower lists. It's off by default. Turning it on with
  `elysium.federation.authorized-fetch=true` stops blocked servers and suspended accounts on other servers from reading
  them, but web pages stay public. See `docs/configuration.md` and `FEDERATION.md`.
- Threads fill in from other servers. When someone signed in opens a post's thread, the posts it replies to and the
  replies its server lists are fetched in the background. Apps that support Mastodon's async refreshes can tell when
  that's done, and others show what was found when the thread is opened again. Only public and unlisted posts are
  fetched, and a thread is fetched at most every 15 minutes.

  See `docs/api.md` and `FEDERATION.md`.
- Searching for a post's link, from apps, finds the post, as on Mastodon. A post from another server that isn't here yet
  is fetched from its server, when the app asks for that and the post is public or unlisted. This counts toward the same
  limit of 30 lookups a minute as finding accounts on other servers. See `docs/api.md` and `FEDERATION.md`.
- Local-only posts, which are never sent to other servers, and only people on this server can see. Apps that support
  glitch-soc's `local_only` can post them. Replies to them, quotes of them, and boosts of them are local-only too. See
  `docs/api.md` and `FEDERATION.md`.
- Posts written in Markdown, from apps that support glitch-soc's or Pleroma's `content_type`, such as Phanpy. Plain text
  stays the default. Formatting that other servers don't show, such as headings, images, and tables, is simplified or
  dropped, so a post looks the same everywhere. See `docs/api.md` and `FEDERATION.md`.
- An admin front page at `/admin`, which links to every admin page. Admins find a link to it on the front page and their
  settings page.
- Importing and exporting custom emoji packs. Admins can import a Misskey export, a Pleroma or Akkoma pack, or a .zip
  or .tar.gz of images at `/admin/custom-emojis`, or with the `import-emojis` command for large packs, and choose
  whether emoji that already exist are skipped or replaced. Exporting, from the page or with `export-emojis`, makes
  one .zip that this server, Misskey, and Akkoma can all import. The page takes packs of up to 50 MB with up to 1,000
  files, which `elysium.custom-emojis.max-pack-size` and `elysium.custom-emojis.max-pack-files` change.

  See `docs/accounts.md`.

### Changed

- Elysium now limits unsigned, incorrectly signed, and oversized inbox requests by client address. By default, 60
  refusals in a minute trigger `429` until the window resets. Change the limit with
  `elysium.federation.inbox-limits.refused-per-minute`. Valid deliveries are excluded, so a peer generally reaches it
  only after a burst of signature failures, such as after changing keys.

  For public servers, the limit skips requests from the local network because a proxy may be hiding clients’
  addresses. A proxy inbox limit can still stop floods before they reach Elysium. See [Inbox
  limits](docs/configuration.md#inbox-limits).

### Fixed

- Finding a post at `/admin/statuses` by its link could show a post from another server that claimed that link as its own
  page. A post is now only found by a page on its own server.
- When a server reused a `Follow`'s ID to follow a second account here, an `Undo` of it could leave one of the two follows
  behind, and still send its `Accept`. It now removes both.
- A public or unlisted reply to a followers-only or direct post told apps which post it answered and who wrote it, so
  anyone who could see the reply could tell that the hidden post existed. Apps now only see that when they can see the
  post, as web pages already did.

## [0.1.0] - 2026-11-15

Initial release.

[Unreleased]: https://github.com/normikoto/elysium/compare/v0.7.0...HEAD
[0.7.0]: https://github.com/normikoto/elysium/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/normikoto/elysium/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/normikoto/elysium/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/normikoto/elysium/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/normikoto/elysium/compare/v0.2.1...v0.3.0
[0.2.1]: https://github.com/normikoto/elysium/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/normikoto/elysium/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/normikoto/elysium/releases/tag/v0.1.0
