# Using the API

Elysium implements Mastodon’s client API with the differences below. Each section links to the corresponding Mastodon
documentation.

- Multipart requests require `Content-Length`. A chunked multipart request gets 411. A body over the endpoint’s
  request limit gets 413 before Elysium reads it.

  Media uploads allow the largest configured attachment size plus one image’s size limit for a thumbnail. For
  `PATCH /api/v1/accounts/update_credentials`, the budget is the larger of three profile images and one custom emoji
  image, using their configured limits. Both budgets include another 4 MB for form data.
- A method that an endpoint doesn't support gets 405, or 401 without a valid token, where Mastodon answers 404. An
  endpoint that doesn't exist gets 404, as on Mastodon.
- Requests without a token are limited to 300 every 5 minutes from one address, as on Mastodon. Requests over the limit
  get 429 with a `Retry-After` header, and without Mastodon's `X-RateLimit-*` headers. Requests with a token aren't
  counted. See [Rate limits](accounts.md#rate-limits).
- In lists paged by ID, the `Link` header of every page with results has both `next` and `prev`. Mastodon leaves `next`
  out of a page that isn't full in some lists, such as an account's statuses. The page after the last one is empty and
  has no `Link` header.

## OAuth

Follows [Mastodon's OAuth API](https://docs.joinmastodon.org/methods/oauth/): `POST /api/v1/apps`,
`GET /oauth/authorize`, `POST /oauth/token`, and `POST /oauth/revoke`, with discovery at
`/.well-known/oauth-authorization-server`.

### Scopes and grants

- `prompt` and `/oauth/userinfo` aren't implemented.
- There's no `password` grant, only `authorization_code` and `client_credentials`.
- Pleroma's `read:backups` scope is accepted, for [backups](#backups). `read` grants it.
- Pleroma's `admin` scope is accepted. It grants `admin:read` and `admin:write`, like them.
- Admin scopes only work for accounts whose role has permissions. Each admin endpoint also needs the user's role to allow
  it, and answers 403 otherwise, even with the right scope. Unless the server's admins change it, moderators can use the
  reports, accounts, trends, and metrics endpoints, except deleting accounts.

### Authorization page

- `force_login` asks the user to log in even if they already are, so that another account can authorize the app. If
  they don't log in, they stay logged in as before.
- `lang` is accepted, but the login and consent pages are only in English.

### Tokens

- Each authorization issues a new token rather than reusing the application's existing one.
- Revoking an unknown token succeeds, rather than returning Mastodon's 403.
- JSON bodies for `/oauth/token` and `/oauth/revoke` have a 64 KB limit. Larger bodies get 413. Repeated keys in JSON,
  repeated fields in forms, and JSON array values get 400 `invalid_request`. JSON object and null values are ignored.
- When a request to `/oauth/token` or `/oauth/revoke` has a JSON body, parameters in its URL are ignored.

### Applications

- `POST /api/v1/apps` allows 30 registrations an hour from one address, not counting ones that get a 422, and then
  returns a 429 with a `Retry-After` header.
- Elysium removes applications that go a day after registration without user authorization or a token. A token issued
  through `client_credentials` also keeps the application registered. Removed applications must register again.

## Statuses

Follows [Mastodon's statuses API](https://docs.joinmastodon.org/methods/statuses/).

Pleroma's clients also get these fields on every status.

- `pleroma.local` says whether the author is on this server. `pleroma.thread_muted` is the same as `muted`.
- `pleroma.parent_visible` is true only for a reply whose parent the viewer can see. Then
  `pleroma.in_reply_to_account_acct` is the parent author's `acct`. Otherwise it's null.
- `pleroma.content` and `pleroma.spoiler_text` each have a `text/plain` entry. Markdown appears as rendered text.
- `pleroma.bookmark_folder` is the ID of the [folder](#bookmark-folders) the viewer bookmarked the status in, or null.

### Posting

- `scheduled_at` schedules the status instead, and the response is a `ScheduledStatus`. See
  [Scheduled statuses](#scheduled-statuses).
- `Idempotency-Key` posts a status only once within an hour, as on Mastodon. A retry that arrives while the first
  request is still posting waits for it, rather than posting a duplicate.
- `preview=true`, as on Pleroma, returns the status as it would look, without posting it. It gets the same errors as
  posting would, except that `scheduled_at` is only checked to be a time.
  - `scheduled_at` doesn't schedule a preview, and `Idempotency-Key` is ignored, so the same key can still post the
    status.
  - Its `id`, `uri`, and `url` lead nowhere, and `pleroma.conversation_id` is null.
  - A mention of an account on another server stays as text if this server doesn't know the account yet, though posting
    the status would look it up.
  - `media_ids` and `poll` are shown. The uploads stay unattached.
- When `visibility` is omitted, it's the user's `source[privacy]`, as on Mastodon, which is `public` until they change
  it. Empty or repeated values and `visibility[]` are rejected.
- When `language` is omitted or empty, it's the user's `source[language]`, as on Mastodon. Without one, the status has
  no language, where Mastodon would use the user's interface language.
- `media_ids` can have up to 4 of the user's unattached uploads, as on Mastodon. A video or audio can't be attached with
  anything else, and a status with media can have no text.
- A status with a poll has to have text, and can't have `media_ids`. See [Polls](#polls).
- `DELETE /api/v1/statuses/:id` keeps attachments available for reuse. The default is one hour, compared with
  Mastodon’s one day. Set `delete_media=true` to delete attachments immediately.

### Length and links

- The length limit defaults to 5000 characters rather than 500.
- As in Mastodon, each URL counts as 23 characters, unless it's longer than 2048 characters, in which case it counts at
  its full length. URLs can save at most 4096 characters per status, and any after that count at their full length.
- A mention counts without its domain, as in Mastodon, and the domains can save at most 4096 characters per status.
- Elysium links URLs, mentions, and hashtags. Resolving remote mentions shares the 30-lookups-per-minute limit with
  `lookup` and `search`. Unknown mentions remain plain text if they cannot be resolved, including when the limit is
  reached.

### Editing

- In `PUT /api/v1/statuses/:id`, `media_ids` is the full list of attachments in display order. Omit it to keep the
  existing attachments. Any attachment removed by an edit is deleted immediately.
- `media_attributes[]` only changes `description` and `focus`, and a `thumbnail` in it gets a 422.
- Omitting `language` or sending it empty keeps the existing language, as on Mastodon. Omitting `sensitive` keeps the
  existing flag.
- `visibility` and `in_reply_to_id` are ignored.
- An account that an edit no longer mentions can still see the status, as on Mastodon.
- A no-op edit leaves `edited_at` unchanged. Each new `edited_at` is at least one second later than the previous one,
  even if that puts it slightly in the future. Federation timestamps use whole seconds.
- `GET /api/v1/statuses/:id/history`:
  - For a status from another server, it only has the versions that were sent here, and none from before the upgrade
    that added it.
  - Only the latest 50 versions are kept.
  - Only the current version has `media_attachments`.
  - An entry's `emojis` leaves out emoji that have been removed since, and is empty for a version from before the
    upgrade that added custom emoji.
  - An entry's `poll` only has each option's `title`, and is null for a version with no poll or from before the upgrade
    that added polls.
  - An entry's `quote` is the same as the status's while the status still quotes what that version did. Once an edit
    replaces or removes the quote, earlier entries have the state `pending` and no `quoted_status`, as on Mastodon. It's
    null for a version with no quote or an earlier one from before the upgrade that added this.

### Visibility

- Local followers-only and direct statuses have a `url`, as on Mastodon. The web page requires a login with access to
  the status. Other requests get 404.
- A followers-only or direct status can be seen by the accounts it mentions, as on Mastodon. Mentions from accounts the
  user doesn't follow appear in notifications, and direct messages in conversations, rather than in the home timeline.
- `mentions` leaves out accounts that have been suspended or deleted since. For a status from another server, it also
  leaves out local accounts that it was sent to without mentioning them, which can still see it.
- If the viewer cannot see the parent of a reply, both `in_reply_to_id` and `in_reply_to_account_id` are null.
  Mastodon exposes these IDs to anyone who can see the reply. Once a followers-only or direct parent is deleted,
  `in_reply_to_account_id` is null for everyone on replies from other accounts, and only its author's own replies keep
  it.
- `GET /api/v1/statuses?id[]=` fetches up to 20 statuses at once, as on Mastodon, and also accepts `id` without
  brackets. Unlike on Mastodon, statuses from limited accounts, and from accounts the user blocks, mutes, or blocks the
  server of, are still returned when asked for by ID, as on `GET /api/v1/statuses/:id`.

#### Local-only statuses

- `local_only=true` keeps a status on this server, as on glitch-soc, alongside any `visibility`.
  - It isn't sent to other servers, and only accounts on this server can see it, through an app or logged in to the
    website. Anyone else gets a 404, and it's left out of what they can list, such as the public timeline and an
    account's statuses.
  - A reply to, quote of, or boost of a local-only status is local-only too. A local-only status that quotes a status
    from another server gets a 422. An edit can't change it.
  - Statuses have `local_only`, which is always false for one from another server.

#### Markdown

- `content_type` can be `text/markdown` on a new status or in `PUT /api/v1/statuses/:id`, as on glitch-soc, Pleroma, and
  Akkoma, rather than `text/plain`, which is the default. Anything else, such as `text/html`, gets a 422.
  - An edit with no `content_type` keeps what the status was written in, and `GET /api/v1/statuses/:id/source` has
    `content_type`. `configuration.statuses.supported_mime_types` in `GET /api/v1/instance` and `GET /api/v2/instance`
    lists both.
  - Markdown is CommonMark with `~~strikethrough~~`, and a single new line is a line break. Its `content` only has what
    Mastodon shows: headings are bold paragraphs, an image is a link to it with its description as the text, rules are
    dropped, there are no tables, and only `http` and `https` links are kept. HTML in the text is shown as text.
  - URLs, mentions, and hashtags are linked as in plain text, except in code and in a link's text, where they also don't
    notify anyone or tag the status. The length limit counts the text as written, including its Markdown.

### Languages

A status can have text in several languages, as ActivityPub's `contentMap` allows. `content`, `spoiler_text`, and
`language` are always in the status's own language.

- `translations`, which isn't in Mastodon, gives the text in up to 8 other languages when posting, as
  `{"fr": {"status": "Bonjour", "spoiler_text": "Attention"}}` in JSON, or `translations[fr][status]` in a form.
  - The status needs a `language`, and each language must be a valid code, given once, and not the status's own.
  - Each text has the same length limit as the status. It's written as `content_type` says, and links the same mentions
    as the status. Hashtags come only from the status's own text.
  - Breaking a rule gets a 422.
- In `PUT /api/v1/statuses/:id`, `translations` replaces them. Omit it to keep them, written again as the new text is.
  Send it empty to remove them. A change only to them doesn't change `edited_at` or add to the history, but is still
  sent to other servers.
- `GET /api/v1/statuses/:id/source` also has `language`, and `translations` as `{"fr": {"text": …, "spoiler_text": …}}`.
- Statuses have `translation_languages`, which lists the languages their author wrote them in besides `language`, and
  isn't in Mastodon. They also have `translatable`, which is true when that has any, or when the server's
  [translation service](configuration.md#translation) can translate them.
- `POST /api/v1/statuses/:id/translate` gives the author's text in a language if there is any, or else asks the service.
  - `lang` picks the language, and `pt` also finds `pt-BR`. A language that isn't available gets a 422.
  - Without `lang`, it gives the first available language that `Accept-Language` names, or else the author's first, or
    else the server's main language.
  - The service only translates public and unlisted statuses that aren't local-only. A status it can't translate, with no
    other languages of its own, gets a 403.
  - Each account can ask for 60 new translations every 5 minutes, and then gets a 429 with a `Retry-After` header. Ones
    the server still has don't count.
  - If the service fails or is over its quota, the response is a 503. Without `lang`, a status with other languages of its
    own gives one of those instead.
  - The response has `language`, which isn't in Mastodon.
  - `provider` is `DeepL.com` or `LibreTranslate`, or the status's server for its author's text.
  - In the author's text, a missing content warning is the status's own, and so are poll options and attachment
    descriptions.
- A follow limited to some `languages` also lets in a status with one of them among its other languages.

### Emoji and hashtags

#### Emoji

- A status's `emojis` are this server's custom emoji that its text, content warning, or poll options name when it's
  posted or edited, so one an admin adds later isn't shown on statuses that named it before. A poll's `emojis` are those
  its options name.
- Shortcodes are matched with case, and a status has at most 100 emoji.
- Emoji images are WebP, and `static_url` is the first frame of an animated one.
- An account's `emojis` are those its display name, note, and fields name. For an account on another server, they're the
  ones its server listed that those name.
- `GET /api/v1/custom_emojis` lists every emoji an admin has added, including those hidden from the picker, and no
  disabled ones, since an admin removes an emoji instead.
- Pleroma's `GET /api/v1/pleroma/emoji`, and its older paths `GET /api/pleroma/emoji` and
  `GET /api/pleroma/emoji.json`, list the emoji that pickers show, without a token.
  - Emoji hidden from the picker are left out.
  - `image_url` is a path on this server, as on Pleroma.
  - `tags` has `pack:` followed by the emoji's category, or `pack:Uncategorized` for one with none.
  - Pleroma's emoji pack endpoints aren't supported, since admins manage emoji on the admin pages.

#### Hashtags

- A hashtag needs a letter, and can be up to 100 characters. A status keeps at most 100 tags.
- Tags are matched without regard to case or Unicode composition, and `tags[].name` is the normalized form: lowercase,
  in Unicode's NFKC form.
- `tags[].url` is this server's page for the tag, even on a status from another server, as on Mastodon.
- Statuses posted before the upgrade that added hashtags have no `tags`, and their hashtags aren't linked, until
  they're edited.

### Instance

#### Limits and features

- `GET /api/v1/instance` reports the length limit in `max_toot_chars` and `configuration.statuses.max_characters`, and
  the media limits in `configuration.media_attachments`, where `video_size_limit` is the larger of the video and audio
  limits. `video_frame_rate_limit` and `video_matrix_limit` aren't enforced, since video isn't decoded.
- `version` is a Mastodon version followed by `(compatible; Elysium)`.
- `languages` in v1 and v2 is the `elysium.instance.languages` setting, `en` by default.
- `configuration.urls` in v2 has only `streaming` and `status`. `status` is the server's status page, from the
  `elysium.instance.status-page-url` setting, or null if it's unset.
- `invites_enabled` is always `false`, since only admins can make invites. Apps can still use an invite to [sign
  someone up](#signing-up).
- `GET /api/v2/instance` has the same limits in `configuration`, and `api_versions.mastodon` is 7, which is what clients
  look for before they offer quotes. Not everything Mastodon added up to that version is here, as this page lists, and
  what's missing gets a 404.
- `GET /api/v2/instance` has no contact account. `configuration.translation.enabled` is always
  true, since statuses can be written in several [languages](#languages) even without a translation service.
  `usage.users.active_month` counts the local accounts that used the server in the last 30 days, through an app or a
  login session, and can be up to an hour old. If the admin has turned that off with `elysium.usage.publish`, it counts
  every local account.
- `GET /api/v1/instance/translation_languages` is `{}` without a translation service, and gets a 503 if the service
  can't be reached. It doesn't list the languages that authors write statuses in.

#### Name, description, rules, and background

- Admins set the server's name, description, icon, and thumbnail on the `/admin/branding` page.
  - `title` is the name, or the domain when there's none. `uri` in v1 and `domain` in v2 are always the domain.
  - `short_description` in v1 and `description` in v2 are a plain-text excerpt of the description, up to 200 characters
    including an ellipsis when shortened. They're empty when no description is set.
  - `thumbnail` is a 1200 × 630 WebP image, or null. In v2, `thumbnail.description` is the image's alt text or an empty
    string. The thumbnail has no `blurhash` and only the `@1x` version.
  - `icon` in v2 has one 512 × 512 WebP image, or is empty.
- `description` on `GET /api/v1/instance` contains the full description as HTML, and is empty when it's unset or
  cleared.
- `GET /api/v1/instance/extended_description` is public. It returns the server's Markdown description rendered as HTML
  in `content`, with raw HTML escaped. An unset or cleared description has empty `content`. `updated_at` gives the time
  of its last change, or the time the description was initialized. It uses UTC with three fractional digits.
- Admins set the server's rules on the `/admin/rules` page. `GET /api/v1/instance/rules` lists them in order, as do
  `rules` in `GET /api/v1/instance` and `GET /api/v2/instance`. Their IDs are UUIDs rather than numbers, and they have
  no `translations`. The sign-up page lists them too. A deleted rule leaves these lists, but reports that cite it keep
  it.
- Admins set the server's background on the `/admin/background` page. `GET /api/pleroma/frontend_configurations`, which
  pleroma-fe and akkoma-fe read when they start, gives its URL as `pleroma_fe.background`, and `GET /api/v1/instance`
  gives it as Pleroma's `background_image`. Without one, `pleroma_fe` has no `background`, so frontends keep their
  own, and `background_image` is null. Neither needs a token.

#### Other servers and activity

- [`GET /api/v1/instance/peers`](https://docs.joinmastodon.org/methods/instance/#peers) is public and returns known
  remote account domains in alphabetical order.
  - Suspended servers, and domains known only from suspended or deleted accounts, are excluded. Limited servers, and
    those with blocks that only reject media, can still appear.
  - If the admin has turned the list off with `elysium.peers.publish`, it returns 404. `stats.domain_count` in
    `GET /api/v1/instance` counts those domains either way.
- [`GET /api/v1/instance/domain_blocks`](https://docs.joinmastodon.org/methods/instance/#domain_blocks) returns an empty
  404 by default. With `elysium.domain-blocks.publish=true`, anyone can list suspended and limited domains in
  alphabetical order. Each entry contains the full `domain`, its SHA-256 `digest`, `severity` set to `suspend` or
  `silence`, and `comment` set to null. Blocks that only reject media are excluded.
- `GET /api/v1/instance/activity` returns 12 weeks of counts as strings, newest week first. Weeks start Monday at
  midnight UTC, and counts may be up to an hour old.

  `statuses` counts existing statuses from local accounts for the week, excluding boosts, direct statuses, and posts
  from suspended accounts. `logins` counts local accounts that used the server that week. `registrations` counts
  accounts created that week that still exist. The endpoint returns 404 when `elysium.usage.publish` is off.

#### Pleroma's instance fields

- `GET /api/v1/instance` has Pleroma's `pleroma` object, which pleroma-fe and akkoma-fe need before they read the rest
  of the response:
  - `vapid_public_key` is the same key as `configuration.vapid.public_key` in v2.
  - `stats.mau` is the same count as `usage.users.active_month` in v2.
  - `metadata.account_activation_required` is true when anyone can sign up without an invite, since those sign-ups
    confirm an email address first.
  - `metadata.features` is the same as in [NodeInfo](../FEDERATION.md#nodeinfo).
  - `metadata.federation` only has `enabled`, which is true, since Elysium has no MRF policies to describe.
  - `metadata.fields_limits` and `metadata.post_formats` repeat the profile field limits and the formats in
    `configuration`.
- `pleroma_fe.loginMethod` is always `token`, so that pleroma-fe and akkoma-fe log in through `/oauth/authorize`
  rather than with the `password` grant. The endpoint has no other settings.

### Pins

- `POST /api/v1/statuses/:id/pin` and `/unpin` need `write:accounts`, as on Mastodon.
- A user can pin up to 5 statuses, which `configuration.accounts.max_pinned_statuses` says.
- Pinning someone else's status, a boost, or a direct status gets a 422 with Mastodon's message, and so does a sixth
  pin. Unpinning a status that isn't pinned does nothing.
- `pinned` is only true for the user's own statuses.

### Bookmarks

- `POST /api/v1/statuses/:id/bookmark` and `/unbookmark` need `write:bookmarks`, and `GET /api/v1/bookmarks` needs
  `read:bookmarks`. Repeats do nothing more, and a boost's ID stands for the status it boosts.
- Bookmarks are private. Nobody else is told, including the status's author and other servers, and `bookmarked` is only
  true for the user who made it.
- `GET /api/v1/bookmarks` pages by when each status was bookmarked, with the bookmarks' IDs as cursors in the `Link`
  header, as on Mastodon.
  - Bookmark IDs are whole numbers, given as strings, and a cursor that isn't one gets a 422.
  - Statuses the user can no longer see, such as those of an account that blocks them, are left out, so a page can be
    shorter than `limit` and still have more after it.
  - Filters don't hide statuses, but are given in `filtered`.
- Unbookmarking a status the user can no longer see still removes the bookmark, but answers 404.
- A bookmark goes when its status is deleted.

### Bookmark folders

Users can sort bookmarks into folders, as on Pleroma. NodeInfo and `GET /api/v1/instance` list `pleroma:bookmark_folders`
among their features, which pleroma-fe looks for.

- `GET /api/v1/pleroma/bookmark_folders` needs `read:bookmarks` and lists the user's folders, oldest first. Each has `id`,
  `name`, `emoji`, and `emoji_url`.
- `POST` to the same path creates a folder, and `PATCH` and `DELETE /api/v1/pleroma/bookmark_folders/:id` change and delete
  one. They need `write:bookmarks` and return the folder.
- `name` is required, can have up to 255 characters, and can't be the same as another of the user's folders. `emoji` is
  optional. It's one Unicode emoji, or one of this server's custom emoji, which is returned as `:shortcode:` with its image
  in `emoji_url`. If that emoji is removed from the server, both are null. Anything else gets 422.
- Deleting a folder keeps its bookmarks, which are then in no folder.
- `folder_id` in `POST /api/v1/statuses/:id/bookmark` puts the bookmark in a folder, or moves it there. Null or an empty
  value takes it out. A moved bookmark keeps its place among the user's bookmarks.
- `GET /api/v1/bookmarks` with `folder_id` lists only that folder.

Differences from Pleroma:

- A user can have up to 50 folders. Another one gets 422.
- Bookmarking a status again without `folder_id` leaves it in its folder.
- `PATCH` without `emoji` keeps the folder's emoji. Send null or an empty value to remove it.
- A folder that doesn't exist or is another user's gets 404, including as `folder_id`.

### Muting threads

- `POST /api/v1/statuses/:id/mute` and `/unmute` need `write:mutes`, and work on any status the user can see, as on
  Mastodon. Repeats do nothing more, and a boost's ID stands for the status it boosts, so `muted` is always false on the
  boost itself.
- A mute covers the status's whole thread. When a missing parent arrives and joins two parts of a thread, a mute of
  either part covers all of it.
- A muted thread adds no notifications about its statuses, and unmuting it doesn't bring back what came while it was
  muted. Quotes waiting for the user's review still ask for it, and direct statuses still reach
  `GET /api/v1/conversations`.
- Mutes are private. Nobody else is told, including other servers.
- Unmuting a status the user can no longer see still unmutes its thread, but answers 404.

### Favourites

- `GET /api/v1/favourites` needs `read:favourites`, and pages by when each status was favourited, with the favourites'
  IDs as cursors in the `Link` header, as on Mastodon. Statuses the user can no longer see are left out, so a page can be
  shorter than `limit` and still have more after it. Filters don't hide them, but are given in `filtered`.
- `GET /api/v1/statuses/:id/favourited_by` needs no token for a status anyone can see, and a boost's ID stands for the
  status it boosts. It pages by the favourites' IDs, like `GET /api/v1/favourites`, and leaves out suspended and deleted
  accounts, and those on suspended servers. With a token, it also leaves out accounts the user has blocked, muted, or
  blocked the server of, and those that block the user, as on Mastodon.
- For a status from another server, `favourited_by` only lists this server's accounts, since favourites from elsewhere
  aren't sent here.

### Statuses from other servers

- A status from another server is only stored when it's sent here: when a local account follows its author or is
  addressed by it, or when it's a public or unlisted reply to a stored status of a local account or of one that's
  followed here.
- When a local account starts following someone, up to 40 of their recent public and unlisted statuses are fetched too.
  These are ordered by when they were posted, so a client that's already loaded newer statuses won't be given them as
  new. Other older ones, and replies that arrive before their parent, aren't there.
- Their HTML is sanitized, so it can differ from what the other server shows.
- Their `emojis` are the ones their server listed, which are copied here as their attachments are, and link to their
  server until then.
- Their `media_attachments` are copied here shortly after they arrive, as Mastodon does. Until then, `url` and an
  image's `preview_url` are `/media_proxy/:id/original` and `/media_proxy/:id/small`, which download the file and
  redirect to the copy, as Mastodon's do. One that can't be copied has `url` and an image's `preview_url` the same as
  `remote_url`, and the proxy redirects to it when its server is past its hourly limit or fails.
  - A copy is checked like an upload, so its type is what the file is, and a file that isn't an accepted format is
    `unknown`.
  - Copies are removed after 30 days by default, and their URLs are the proxy's again until it fetches them again.
  - Up to 16 are kept, more than Mastodon shows.
  - One from a server or account whose media an admin rejects is `unknown`, with `url` the same as `remote_url`, and no
    `preview_url`.
- Their `tags` are the hashtags their server listed, and are replaced when they're edited.
- Their `mentions` only list local accounts, and accounts on other servers that are already known here.
- A reply whose parent isn't stored has a null `in_reply_to_id` and `in_reply_to_account_id`.

### Context

`GET /api/v1/statuses/:id/context` only lists statuses stored here.

- With a token, missing parents and replies to a status from another server are fetched in the background, at most
  every 15 minutes for each status, so a later request can list more. Nothing is fetched without a token.
- While a fetch is running, the response has Mastodon's `Mastodon-Async-Refresh` header, always with `retry=5`, and its
  `result_count` counts parents as well as replies.
- It lists up to 40 ancestors, and up to 60 descendants at most 20 replies deep, the limits Mastodon uses without a
  token, whoever asks. Statuses the user can't see are left out after those limits apply, so fewer can be listed.
- Every status has Pleroma's `pleroma.conversation_id`, a number that the statuses in a thread share, which pleroma-fe
  and akkoma-fe group them by. It can change when the server learns that two threads are one. A boost has its own, and
  the response to deleting a status has null.

`GET /api/v1_alpha/async_refreshes/:id` reports only context refreshes.

- A refresh is found for a day after it starts, or until its status's thread is fetched again, and only for a user who
  can see its status.
- It's `finished` once nothing is left to fetch, or after 15 minutes even if some fetches are still waiting.
- `result_count` includes statuses the user can't see.
- A token with `read:statuses` is enough, where Mastodon wants `read`.

### Timelines

#### Home timeline

- `GET /api/v1/timelines/home` reads the statuses currently stored here and never returns 206. Following an account
  immediately includes its eligible statuses, including older ones.
  - A followed account's reply is only listed when it's to its author, to the user, or to someone they follow, as on
    Mastodon, and one to a status that isn't stored here is left out until that status is, as on Mastodon too.
  - Direct messages addressed to the user are included only when they follow the author.
  - The user's own statuses and replies are always listed.
  - Statuses and boosts by members of the user's exclusive lists are left out, as on Mastodon, unless a followed
    hashtag adds them.
  - `local` has no effect.
  - [Followed hashtags](#tags) add public statuses with them, replies included, from accounts the user doesn't follow
    too. Boosts and unlisted statuses aren't added, and neither is anything from accounts the user has blocked or
    muted, or whose server they've blocked. Following a tag includes the statuses with it that are already stored
    here, and unfollowing it removes them.
  - It lists every boost from the accounts the user follows, even of a status that's already there.

#### Public, bubble, hashtag, and link timelines

- `GET /api/v1/timelines/public` lists public statuses from other servers too, as on Mastodon. With both `local` and
  `remote`, `local` wins. Boosts aren't listed there, as on Mastodon.
- `GET /api/v1/timelines/bubble` is [Akkoma's bubble
  timeline](https://docs.akkoma.dev/stable/development/API/akkoma_api/#apiv1timelinesbubble). It lists what the public
  timeline would from this server and the servers [admins have chosen](accounts.md#bubble-timeline), which are in
  `metadata.localBubbleInstances` in [NodeInfo](../FEDERATION.md#nodeinfo).
  - While there are no such servers, it only lists this server's statuses, and `metadata.features` doesn't have
    `bubble_timeline`.
  - It works without a token. With one, it needs `read:statuses`.
  - Replies to other accounts are left out, as in the public timeline, where Akkoma lists them.
  - `only_media` works, but Akkoma's `remote`, `with_muted`, and `reply_visibility` have no effect.
- `GET /api/v1/timelines/tag/:hashtag` lists public statuses with the tag, replies included, from this server and
  others, as on Mastodon, with the same `local`, `remote`, and `only_media` as the public timeline.
  - `any[]`, `all[]`, and `none[]` each use their first 4 names, as on Mastodon.
  - A `:hashtag` that isn't a valid name, or a name in `all[]` that isn't one, gives an empty list.
- `GET /api/v1/timelines/link?url=` lists public statuses that share a link, replies included, from discoverable
  accounts, as on Mastodon. It works without a token. With one, it needs `read:statuses`.
  - The link has to be [trending](#trends), for no user in particular. Otherwise it gets a 404, as does every link while
    the operator has turned trends off.
  - The list can be empty, when none of the accounts sharing the link are discoverable.
  - Links are matched as they're written in statuses, without their fragment. Mastodon matches the page's canonical URL.
  - Sensitive statuses and ones with content warnings are listed, and local-only ones only with a user token.
- `only_media` works on the public, bubble, and hashtag timelines and on `GET /api/v1/accounts/:id/statuses`, and
  leaves out boosts.

#### Direct timeline

- `GET /api/v1/timelines/direct`, which Mastodon removed in 3.0 but Pleroma still has, is kept for clients such as
  pleroma-fe. It pages like the home timeline.
  - It lists the direct statuses the user wrote or is mentioned in, including from accounts they don't follow, unlike
    the home timeline.
  - Statuses from accounts the user has blocked or muted, or whose server they've blocked, are left out.
  - Filters don't apply, as with conversations, and Pleroma's extra parameters aren't supported.

### Tags

- `GET /api/v1/tags/:id` finds any valid tag name, even one that nothing uses, and gets a 404 for an invalid one. Any
  token works, or none.
- A Tag's `id` is its normalized name, the same as `name`, where Mastodon's is a number in a string.
- `history` counts only public statuses stored here, over the last 7 days.
- `following` and `featuring` are left out without a user token.
- `POST /api/v1/tags/:id/follow` and `/unfollow` take any valid tag name, even one that nothing uses, and get a 404 for
  an invalid one. Doing either again has no further effect. Other servers aren't told about tag follows, so they
  only bring in statuses that already reach this server.
- `GET /api/v1/followed_tags` lists the most recently followed first, and pages by the IDs in its `Link` header, as on
  Mastodon.
- `POST /api/v1/featured_tags` takes any valid tag name, with or without its `#`, even one the user hasn't used, and
  gets a 422 for an invalid one. A user can feature up to 10 tags, which `configuration.accounts.max_featured_tags`
  says, and an eleventh gets a 422. Featuring a tag again returns it unchanged.
- `POST /api/v1/tags/:id/feature` and `/unfeature` do the same by the tag's name, with the same limit, and return a Tag.
  An invalid name gets a 404. Doing either again has no further effect.
- A FeaturedTag's `statuses_count` and `last_status_at` count the account's public and unlisted statuses with the tag,
  not boosts. As Mastodon actually sends them, `statuses_count` is a string and `last_status_at` is a date, such as
  `2026-11-24`, though Mastodon's examples show a number and a time. `url` is the tag's page on this server, since
  profile pages can't show one tag.
- `GET /api/v1/featured_tags` and `GET /api/v1/accounts/:id/featured_tags` list the most used first, in one page.
  An account on another server features what its server last listed, as
  [Federation](../FEDERATION.md#featured-tags) describes, and its counts only include its statuses stored here.
  A user's featured tags are sent to other servers, as Mastodon sends them.
- `GET /api/v1/featured_tags/suggestions` suggests up to 10 tags from the user's recent public and unlisted statuses
  that they don't feature, the most recently used first.

### Trends

Follows [Mastodon's trends API](https://docs.joinmastodon.org/methods/trends/) at `GET /api/v1/trends/tags`,
`/api/v1/trends/statuses`, and `/api/v1/trends/links`. The older `/api/v1/trends` alias is unsupported.

- The lists are public, accept any valid token, and return empty arrays if the operator turns trends off. A malformed
  `limit` or `offset` gets 422. Limits are clamped to the supported range and negative offsets count as zero. The
  `Link` header points to the previous page for any positive offset and the next page when the query fills the page.
- Admins can [reject](#admin-trends) a tag, status, or link, which leaves it out. If the operator requires review, only
  what an admin has approved is listed.
- Ranking is automatic and independent of language.
  - Tags and links rank by how many different accounts used them in the last 48 hours, with at least two accounts.
  - Statuses from the past seven days rank by how many different accounts favourited or publicly boosted them in the
    last 48 hours, with at least two accounts other than the author.
- Tags' and links' seven days of history count eligible public statuses stored here.
- Only public original statuses from discoverable accounts are eligible to trend. Replies, sensitive statuses, and
  statuses with content warnings are excluded. Quotes require consent and a public, non-sensitive quoted status from a
  discoverable account.
- A user's public post filters can shorten the returned page of statuses.
- Local-only statuses are excluded from all three lists. A signed-in user's blocks, mutes, and domain blocks are
  applied before ranking.
- Link cards use the URL as the title and its host as the provider name. Page metadata and images are empty. Only links
  in eligible original posts count, with one use per URL per post. Sensitive posts and posts with content warnings don't
  contribute to link trends.
- A trending link's `url` opens its [timeline](#public-bubble-hashtag-and-link-timelines).

### Boosts

- `POST /api/v1/statuses/:id/reblog` boosts a public or unlisted status, or one of the user's own followers-only
  statuses, whose boost is always followers-only. Any other status gets a 404.
- `visibility` can be `public`, `unlisted`, or `private`, sent as a form, a query parameter, or JSON. It defaults to the
  user's `source[privacy]`, as on Mastodon. `direct` gets a 422.
- Boosting a status again returns the boost that's there.
- Use a boost’s ID to refer to the original status when boosting, favouriting, replying, or getting context. `DELETE
  /api/v1/statuses/:id` with a boost ID undoes that boost.
- `GET /api/v1/statuses/:id/reblogged_by` works like
  [`favourited_by`](#favourites), but only lists public and unlisted boosts, so an author's boost of their own
  followers-only status isn't listed. For a status from another server, it only lists the boosts this server knows of.
- A boost from another server is only stored when it's of a local status, or when a local account follows the booster,
  so a remote account's other boosts aren't listed with its statuses.
- A boosted status that isn't stored yet is fetched first, so the boost can show up a little later than on Mastodon.
- `reblogs_count` only counts the boosts this server knows of.

### Quotes

#### Quoting a status

- `quoted_status_id` quotes a status the user can see, and a boost's ID quotes the status it boosts. One that can't be
  found gets a 404, and one the user isn't allowed to quote a 422.
- `quote_id`, as on Pleroma, is another name for `quoted_status_id` on a new status, which pleroma-fe sends. Both with
  different statuses get 422.
- A direct status can't be quoted, and a followers-only one only by its author, which makes the quote followers-only
  too.
- A status from before this server supported quotes can only be quoted by its author, until `quote_approval_policy` or
  `quote_others` is set on it. Setting only `quote_others` keeps it `nobody`. A status from another server that
  doesn't say who can quote it can be quoted by anyone, and the quote is accepted straight away, since that server can't
  be asked.
- The text starts with a `<p class="quote-inline">RE: …</p>` link to the quoted status unless it links to it already,
  as on Mastodon.
- `PUT /api/v1/statuses/:id` can change or remove a quote. Mastodon ignores `quoted_status_id` on edit. Omit it or
  send the current ID to keep the quote and its approval. Use null or an empty value to remove it.

  A different ID starts approval again and uses the same 404 and 422 rules as a new status. An edit cannot make a
  public or unlisted status quote a followers-only status. Quoting itself, quoting a remote status from a local-only
  status, or quoting a local-only status from a federated status also gets 422. Removing a quote clears the
  notification to the quoted author.
- NodeInfo's `metadata.features` lists `quote_posting`, which pleroma-fe looks for before it offers quotes.

#### Choosing who can quote

- `quote_approval_policy` says whose quotes are approved automatically: `public`, `followers`, or `nobody`, meaning
  only the author. It's accepted on a new status, in `PUT /api/v1/statuses/:id`, and in
  `PUT /api/v1/statuses/:id/interaction_policy`. Missing means the account's `source[quote_policy]`, which is
  `public` until it's changed. A followers-only or direct status is always `nobody`.
- Elysium adds `quote_others` to control quotes that lack automatic approval. `reject` matches Mastodon’s behavior and
  `review` lets the author decide through [interaction requests](#interaction-requests). It uses the same endpoints as
  `quote_approval_policy`.

  A new status defaults to the account’s `source[quote_others]`, which starts at `reject`. An edit keeps the current
  value when the field is omitted. A `public` quote policy ignores and discards it, so switching from `public` to
  `followers` or `nobody` without specifying it uses the account default.

  `PUT /api/v1/statuses/:id/interaction_policy` accepts either policy field on its own. Invalid values get 422.
- With `review`, `quote_approval.manual` has `public`, so a client shows `current_user` as `manual` for everyone whose
  quotes aren't approved automatically. With `followers`, `automatic` has `followers`, and with `nobody` it's empty.
  Changing either setting doesn't change the quotes approved or waiting already.

#### Quote states

- A quote of a status on another server is `pending` until that server approves it, and `rejected` if it refuses.
  A quote of a local status whose quotes need approval is `pending` until its author decides.
- A quote from another server is `pending` until this server has checked its approval, which can take a moment. One
  from a server that can't ask for approval is `accepted`, unless it quotes a local status whose policy wouldn't allow
  it.
- `quote` is a Quote at the top level, including in `reblog`, and a ShallowQuote inside `quoted_status`.
- `quoted_status` is null when the user can't see the quoted status, with the state `unauthorized`, and it's `deleted`
  once the quoted status is.
- `quote_approval.automatic` and `manual` can have `unsupported_policy` for a status from another server, and
  `current_user` is `unknown` without a token.

#### Asking for approval again

- Elysium adds `POST /api/v1/statuses/:id/quote/request` to request approval again for what one of the user’s own
  statuses quotes. It applies when `quote.state` is `pending`, `rejected`, or `revoked` and returns the updated
  status. For a quote of a local status, Elysium applies the quoted author’s current policy. For a quote of a remote
  status, it sends a new request and marks the quote `pending`.

  The endpoint returns 422 if the quote is already accepted, a request was made in the past hour, or the author’s
  policy disallows it. A status that belongs to someone else or quotes nothing gets 404.
- A quote that was rejected or revoked can be asked for again, by its author here or by its server, once an hour, and
  then waits for the quoted author to review it, even if their policy approves quotes automatically.

#### Listing quotes

- `quotes_count` only counts the accepted quotes this server knows of that anyone can see. `pleroma.quotes_count` is the
  same, for pleroma-fe, which reads it only from there.
- `GET /api/v1/statuses/:id/quotes` lists the accepted quotes that the user can see, of any status they can see, not
  only their own. Pleroma's `GET /api/v1/pleroma/statuses/:id/quotes` is the same.

#### Revoking quotes

- `POST /api/v1/statuses/:id/quotes/:quoting_status_id/revoke` revokes any quote of the user's status, accepted or not,
  and gets a 404 for a status that doesn't quote it. Revoking a quote from a server that can't ask for approval only
  hides it here.
- Blocking an account revokes its accepted and pending quotes of the user's statuses, which Mastodon doesn't do.
  Unblocking it doesn't bring them back.

### Interaction requests

Quotes that need approval are reviewed with GoToSocial's `/api/v1/interaction_requests`, which Mastodon doesn't have.

- `GET /api/v1/interaction_requests` lists the quotes of the user's statuses that wait for them, newest first, and takes
  `status_id`, `limit`, `max_id`, `since_id`, and `min_id`. Pages are by when the quote was posted, and default to 20
  and allow up to 40. It needs `read:notifications`.
- Only quotes are approved by hand, so each request's `type` is `quote`, which GoToSocial doesn't have. `quotes=false`
  lists nothing, and `favourites`, `replies`, and `reblogs` are accepted and change nothing.
- A request's `id` is the quote's, `account` is who quoted, `status` is the user's status, and `quote`, which
  GoToSocial doesn't have, is the quote. `created_at` is when the quote was last asked for. `accepted_at` or `rejected_at` is
  when it was last decided, and neither is there while it's waiting. A quote decided before this server recorded when
  has the time it was asked for, or posted.
- `GET /api/v1/interaction_requests/:id` shows any quote of the user's statuses, waiting or not.
- `POST /api/v1/interaction_requests/:id/authorize` and `/reject` need `write:statuses` and return the request. A quote
  the user rejected can be approved later, and an approved one is returned as it is. To withdraw an approval, revoke the
  quote. Either gets a 404 for a quote of someone else's status, and approving one gets a 404 if the status's policy no
  longer allows its author to quote it.
- A user is notified with a `pending.quote` notification when a quote waits for them, and again when it's asked for
  again. It's removed once the quote is decided, and an approved quote gets a `quote` notification.

## Announcements

- Admins write announcements at `/admin/announcements`. `GET /api/v1/announcements` returns published announcements,
  including dismissed ones. It requires a user token with any scope, as on Mastodon.
- Their IDs are UUIDs rather than numbers.
- `content` is HTML made from plain text, with links and hashtags linked, and mentions left as text. `mentions` and
  `statuses` are always empty.
- There's no scheduled publishing, so `published_at` is when an admin last published it.
- Reactions take one Unicode emoji or the shortcode of one of this server's custom emoji, as on Mastodon, and anything
  else gets a 422. An announcement can have up to 8 different emoji, and a 9th gets a 422.
- `DELETE /api/v1/announcements/:id/reactions/:name` for an emoji the user hasn't reacted with returns `{}`, rather than
  Mastodon's 404.

## Emoji reactions

Follow [Pleroma's API](https://docs.akkoma.dev/stable/development/API/pleroma_api/#emoji-reactions), since Mastodon has
none.

- `PUT /api/v1/pleroma/statuses/:id/reactions/:emoji` reacts to a status, and `DELETE` with the same path removes the
  reaction. Both need `write:favourites` or `write:statuses`, return the status, and do nothing more when repeated.
- A boost's ID stands for the status it boosts.
- `GET /api/v1/pleroma/statuses/:id/reactions`, and the same with `/:emoji`, list reactions with their `accounts`, and
  need no token for a status anyone can see.
- `:emoji` is one Unicode emoji, the shortcode of one of this server's custom emoji, with or without colons, or
  `shortcode@domain` for another server's emoji that this server has from a post or a reaction. Anything else,
  including text and two emoji, gets a 422.
- An account can react to a status with up to 20 different emoji, and a 21st gets a 422.
- A reaction isn't a favourite, so it doesn't change `favourited` or `favourites_count`.
- `pleroma.emoji_reactions` lists reactions in the order each emoji was first used. Each entry has `name`, `count`,
  and `me`. Custom emoji also have `url` and `static_url`, and their `name` is the shortcode, with `@domain` appended
  for remote emoji.
- A listing's `accounts` has up to 40 of each emoji's accounts, the most recent first.
- Reactions from other servers are only known for this server's statuses, so another server's status only shows this
  server's accounts' reactions.
- The author gets a `pleroma:emoji_reaction` notification, with the emoji in `emoji`, and a custom emoji's image in
  `emoji_url`. In grouped notifications, each reaction is a group of its own, and has neither field.
- Reactions aren't streamed, as favourites aren't.
- NodeInfo's `metadata.features` lists `pleroma_emoji_reactions` and `custom_emoji_reactions`, which clients look for.

## Polls

Follow [Mastodon's polls API](https://docs.joinmastodon.org/methods/polls/).

- A poll's `id` is its status's.
- A new poll needs 2 to 4 distinct, nonblank options of up to 50 characters. It requires `expires_in` from 300 to
  2629746 seconds, as on Mastodon. `GET /api/v1/instance` reports these limits.
- In `PUT /api/v1/statuses/:id`, a missing `poll` keeps the status's poll, and a null or empty one removes it.
  - Changing its `options` or `multiple` makes it a new poll, as on Mastodon, which loses its votes and is open for
    `expires_in` from then.
  - Otherwise the poll keeps its votes and when it closes, and only `hide_totals` changes.
- `voters_count` is null unless more than one option can be chosen.
- While a poll with `hide_totals` is open, each option's `votes_count` is null, even for its author, and `votes_count`
  still has the total.
- `POST /api/v1/polls/:id/votes` takes `choices[]` as a form, a query parameter, or JSON. A choice that isn't an
  option, one given twice, more than one in a poll that allows one, or none at all, gets a 422.
- Remote polls show the latest counts received from their server, plus local votes cast since then. `GET
  /api/v1/polls/:id` refreshes counts in the background when they are over five minutes old and once the poll ends.
  Clients can fetch the updated counts in a later request.

## Scheduled statuses

Follow [Mastodon's scheduled statuses API](https://docs.joinmastodon.org/methods/scheduled_statuses/), with the
`read:statuses` and `write:statuses` scopes.

### Scheduling

- `scheduled_at` in `POST /api/v1/statuses` has to be an ISO 8601 date and time with an offset, such as
  `2030-01-01T09:00:00Z`. It has to be more than a minute ahead, rather than Mastodon's 5 minutes. A user can have up
  to 300 scheduled, with at most 25 on one day in UTC, as on Mastodon. Anything else gets a 422.
- A `scheduled_at` in the past posts the status now, and the response is a `Status`, as on Mastodon.
- A scheduled status is checked when it's scheduled, as if it were posted then, and gets the same errors. It's checked
  again when it's posted, within about a minute of its time.
- `params` has the fields the request gave, and also `quoted_status_id`, `quote_approval_policy`, `local_only`,
  `content_type`, and `quote_others`. `idempotency`, `scheduled_at`, and `application_id` are always null, and a poll's `expires_in` is a
  string, as on Mastodon.

### Changing and cancelling

- `PUT /api/v1/scheduled_statuses/:id` only changes `scheduled_at`, as on Mastodon, which is required, and has the same
  limits. A time in the past gets a 422 there, as on Mastodon.
- `DELETE /api/v1/scheduled_statuses/:id` makes its media unattached uploads for an hour by default, so that it can be
  posted another way.

### Posting at the scheduled time

- A posted status's `created_at` is when it was posted, and a poll's `expires_in` counts from then.
- A scheduled status that can no longer be posted is dropped, as on Mastodon, with no notification. That happens when
  what it replies to or quotes has been deleted or can't be seen, or it's no longer allowed to quote. Its media becomes
  unattached uploads for an hour by default, as a deleted status's does.
- While the user is suspended, their scheduled statuses aren't posted. Any that came due in the meantime are posted
  once the suspension ends.
- If posting one fails for some other reason, such as the database being unavailable, it's tried again later, waiting
  longer each time, and dropped after about an hour and a quarter.

### Reserved media

- Scheduled statuses reserve their media. Reserved uploads do not expire or count toward the unattached upload limit.
  Scheduling a status that would put the user over 100 reserved uploads gets 422.

  Reserved media cannot be attached to another status. `DELETE /api/v1/media/:id` gets 422 for reserved media, and
  `GET` and `PUT /api/v1/media/:id` do not find it.

## Uploads

Follow [Mastodon's media API](https://docs.joinmastodon.org/methods/media/), with the `write:media` scope.

- `POST /api/v2/media` and `POST /api/v1/media` process uploads before responding. On success both return 200 with a
  `url`.

### Images

- Images are re-encoded as WebP, without their metadata, and scaled down to fit 3840 × 2160 pixels in area. Their
  `preview_url` fits 640 × 360.
- An animated GIF becomes an animated WebP of type `image`, never `gifv`.
- An image with more than 30 million pixels gets a 422, and so does an animation with more than 300 frames, or with
  more than 25 million pixels in all its frames together, such as 100 frames of 500 × 500.
- New image uploads and supplied thumbnails have a `blurhash`. Use it to show a blurred preview before revealing
  sensitive media. `preview_remote_url` and `text_url` are always null.

### Video and audio

- Video and audio are kept as they were uploaded, so `meta` has no `original` for them, and they have no `preview_url`
  unless a `thumbnail` is uploaded with them. A `thumbnail` with an image gets a 422, and so does one in
  `PUT /api/v1/media/:id`.

### Types and limits

- Uploads can be PNG, JPEG, GIF, or WebP images, MP4, MOV, or WebM video, or MP3, M4A, Ogg, FLAC, or WAV audio. A file's
  type is worked out from its content, and anything else gets a 422, whatever it's sent as.
- The default size limits are 16 MB for images, 100 MB for video, and 40 MB for audio. Files over their limit get 422.
  The request budget adds the largest configured attachment limit, the image limit for a `thumbnail`, and 4 MB for
  form data. A body over that budget gets 413 before Elysium reads it.
- A user can have at most 20 uploads waiting to be posted by default, and one more gets a 422. An upload that isn't
  posted within a day, by default, is deleted.

### Changing and deleting uploads

- `GET` and `PUT /api/v1/media/:id` only find uploads that aren't attached to a status yet, as on Mastodon. In a `PUT`,
  a missing `description` or `focus` keeps what the upload has, and an empty `description` removes it.
- `DELETE /api/v1/media/:id` gets a 422 for an upload that's attached to a status.

## Notifications

Follow [Mastodon's notifications API](https://docs.joinmastodon.org/methods/notifications/) and
[grouped notifications API](https://docs.joinmastodon.org/methods/grouped_notifications/).

### Endpoints

- V1: `GET /api/v1/notifications`, `GET /api/v1/notifications/:id`, `POST /api/v1/notifications/clear`,
  `POST /api/v1/notifications/:id/dismiss`, and `GET /api/v1/notifications/unread_count`.
- V2: `GET /api/v2/notifications`, `GET /api/v2/notifications/:group_key`,
  `GET /api/v2/notifications/:group_key/accounts`, `POST /api/v2/notifications/:group_key/dismiss`, and
  `GET /api/v2/notifications/unread_count`. V1's clear endpoint clears notifications from both views.
- [Policies and requests](#notification-policies-and-requests): `GET` and `PATCH /api/v2/notifications/policy`, their
  older form at `/api/v1/notifications/policy`, and `/api/v1/notifications/requests` with its endpoints.
- `supported_types[]` has no effect, because generated types have no fallback representations.
- Pleroma's `DELETE /api/v1/notifications/destroy_multiple` dismisses the user's notifications among `ids[]`, given in
  the query, a form, or JSON, as dismissing each one would, and returns `{}`. IDs of notifications that are missing or belong to someone else are
  ignored, and a request with no `ids[]` gets a 422. It needs `write:notifications`.
- [Push subscriptions](#push-notifications) and [streaming](#streaming) both deliver new notifications.
- Notification IDs are whole numbers that increase, given as strings, as on Mastodon, and the `ungrouped-` group keys
  are made from them. Where Pleroma's endpoints take IDs in JSON, they can also be numbers. A cursor that isn't a
  notification ID gets a 422, and a path that isn't one gets a 404, including the UUIDs that earlier versions gave.

### Types

Only these types are generated: `mention`, `status`, `follow`, `follow_request`, `favourite`, `reblog`, `quote`,
`quoted_update`, `update`, `poll`, `move`, `severed_relationships`, `moderation_warning`, `admin.report`, `pleroma:emoji_reaction`, which
[Emoji reactions](#emoji-reactions) describes, and
`pending.quote`, which [interaction requests](#interaction-requests) describes.

- A `status` arrives, as on Mastodon, for a new post by an account the user follows with `notify`, if the post reaches
  their home timeline. Replies to others, and posts in languages the follow leaves out, don't.
- A `quote` arrives once the quote is accepted, and `quoted_update` once for each edit of a status that a user quoted.
  `update` arrives, as on Mastodon, once for each edit of a status that a user boosted, and goes away if they unboost it.
- A `poll` arrives within about a minute of a poll ending, for its author if they're a local user, and for each local
  user who voted in it. Its `account` is the poll's author.
- Each account whose role can handle reports gets `admin.report` except the person who filed the report. Losing the role hides these
  notifications and removes them from counts until the role is restored. The `account` is the actor that sent the report, usually
  the instance actor for a report from another server. Blocking or muting that actor leaves the notification visible.
- A `move` goes to each local follower that was moved when an account moved. Its `account` is the old account, and
  `target` the new one, as on Mastodon. A follower who couldn't be moved, because the new account blocks them, gets
  none. Grouped notifications don't include `target`, so clients use the sample account's `moved`.
- A `severed_relationships` arrives when a domain block, the suspension of an account on another server, or the user's
  own block of a server ended their follows. Its `account` is the user, and `event` is in V1 and V2, as on Mastodon.
  - `event.type` is `domain_block`, `account_suspension`, or `user_domain_block`. A user's own block only removes
    followers, so its `following_count` is 0.
  - `event.id` is a UUID, and `event.purged` is always true, because which accounts the follows were with isn't kept.
  - Follow requests that were still waiting aren't counted, and losing only those sends nothing.
  - One domain block sends each user one notification for all its subdomains, once the server's data has been removed. A
    follow that was being saved at the time can add another a few minutes later.
  - Nothing is sent for follows that [allowlist mode](accounts.md#allowlist-mode) ends.
- A `moderation_warning` arrives when staff warn the user, or act on their account or remove a status and tell them. Its
  `account` is the user, and `moderation_warning` is an AccountWarning in V1 and V2, as on Mastodon.
  - `action` is `none`, `sensitive`, `silence`, `disable`, `suspend`, or `delete_statuses`. Statuses aren't marked sensitive
    one by one, so `mark_statuses_as_sensitive` is never used.
  - `id` is a UUID. `status_ids` has the removed status, which is gone, or those in the report the warning came of.
  - The user reads and appeals the warning on the website, at `/settings/warnings/:id`. Mastodon's
    `/disputes/strikes/:id` redirects there. There's no API for appealing, as on Mastodon.
  - A suspended or disabled user only sees it once that ends.
- A `follow_request` notification is removed once the request is approved, refused, or withdrawn, as on Mastodon.
  Approving it adds a `follow` notification from the new follower, which Mastodon doesn't, including when requests are
  approved because the account stopped approving followers by hand, or approves requests from accounts it follows.
- Notifications of subscribed accounts' posts, and `admin.sign_up`, await their features.
- Notifications start with new activity after upgrading, so historical mentions and follows don't generate any.
  Silent mentions and self-mentions don't notify.
- An update may appear shortly after the activity that caused it is stored.

### Paging and filtering

- Pages default to 40 notifications, and at most 80. Unread counts default to a cap of 100, and at most 1000.
- V2 groups follow events within a span of up to twelve hours, and favourites and reblogs by status. Mentions remain
  individual groups.
- `types[]`, `exclude_types[]`, and `account_id` filter both lists and counts, and exclusions win over inclusions.
- Pleroma's `include_types[]` names the same thing as `types[]`, so a notification of a type in either is included.
- Pleroma's `exclude_visibilities[]` leaves out notifications about statuses with those visibilities, in lists and
  counts. Notifications with no status, such as `follow`, are kept, and visibilities Elysium doesn't have, such as
  `local`, have no effect.
- Lists leave out what the user's [policy](#notification-policies-and-requests) filtered unless `include_filtered` is
  true, or, in V1 only, `account_id` is given, as on Mastodon. Unread counts always leave it out.

### What's hidden

- Notifications from suspended, deleted, or domain-blocked senders are omitted, as are those about deleted statuses.
  So are those from senders the user blocks, mutes with notifications, or has blocked the server of, and from senders
  that block the user.
- Blocking removes the notifications between the two accounts. Nothing new is added from a muted sender, so unmuting
  brings back only what came before the mute.
- Notifications aren't suppressed by a per-domain quota.
- Reads don't mark notifications as read, and dismissing a conversation doesn't dismiss its notifications.

### Notification policies and requests

Follow Mastodon's [policy](https://docs.joinmastodon.org/methods/notifications/#get-policy) and
[requests](https://docs.joinmastodon.org/methods/notifications/#get-requests) API, which needs `read:notifications` or
`write:notifications`.

#### Policy

- The policy has Mastodon's V2 fields: `for_not_following`, `for_not_followers`, `for_new_accounts`,
  `for_private_mentions`, `for_limited_accounts`, and `for_bots`, each `accept`, `filter`, or `drop`, and `summary`.
- The older V1 policy is a view of the same one, with `filter_not_following`, `filter_not_followers`,
  `filter_new_accounts`, `filter_private_mentions`, and `filter_bots` as booleans, and `summary`. As on Mastodon, each is
  true for `filter` or `drop`, and `for_limited_accounts` isn't included.
  - Setting one to true sets `filter`, unless it's already `drop`, which Mastodon changes to `filter`. False sets
    `accept`.
  - `false` in a form turns a field off, as in JSON.
- The defaults are Mastodon's: private mentions from accounts the user doesn't follow, other than replies to a private
  mention of the user's that mentioned the sender, are filtered, and everything else is accepted.
- As on Mastodon, a follower counts as one after 3 days, an account is new for 30 days after it was created, and the
  new-account, bot, and private-mention policies only apply to accounts the user doesn't follow. Admins' mentions are
  never filtered or dropped, nor are `status`, `update`, `quoted_update`, `poll`, `move`, `severed_relationships`,
  `moderation_warning`, `admin.report`, and `pending.quote`.

#### Requests

- Only filtered mentions and quotes make a request. Other filtered notifications are only seen with
  `include_filtered`. Filtered and dropped notifications aren't pushed or streamed.
- In V2, filtered notifications are grouped apart from the rest, with group keys that start with `filtered-`, so a
  group's count doesn't change with `include_filtered`. Accepting a request moves its notifications back into the
  usual groups.
- Unlike Mastodon, a filtered direct status stays out of [conversations](#conversations) until its request is
  accepted.
- Accepting a request brings its notifications and conversations back straight away, without pushing them, and lets
  the sender through from then on. So `GET /api/v1/notifications/requests/merged` is always true.
- Dismissing a request dismisses its notifications. Later ones from the sender are filtered again, into a new request.
- Requests are listed newest first, 40 to a page and at most 80, and their IDs are UUIDs. The bulk accept and dismiss
  endpoints leave out IDs that aren't found.

#### Pleroma's notification settings

- Pleroma's `PUT /api/pleroma/notification_settings` takes `block_from_strangers` and `hide_notification_contents` as
  flags, in JSON, a form, or the query, needs `write:accounts`, and returns `{"status":"success"}`. Each one left out stays as
  it is. Both are returned in `pleroma.notification_settings`, only on the user's own account.
- `block_from_strangers` is a view of `for_not_following`. It's true while that's `filter` or `drop`. Turning it on
  sets `drop`, unless it's already `filter`, and turning it off sets `accept`. As with the policy, admins' mentions and
  accepted requests still get through.

### Seen notifications

- Each notification has Pleroma's `pleroma.is_seen`. It's true for one at or before the notifications marker's
  `last_read_id`, the same marker that unread counts use, and for one marked as seen on its own.
- Pleroma's `POST /api/v1/pleroma/notifications/read` with `max_id` moves the notifications marker forward to it, and
  returns the notifications that it made seen, newest first, and at most 80. It never moves the marker back, and
  returns none if the marker is already there. It needs `write:notifications`.
- With `id` instead, the same endpoint marks that one notification as seen and returns it, as pleroma-fe does when one
  is clicked. The marker stays where it is, and unread counts leave the notification out. `id` is used when both are
  given, as on Pleroma.
- Grouped notifications don't have `is_seen`.

## Push notifications

Follow [Mastodon's push API](https://docs.joinmastodon.org/methods/push/): `POST`, `GET`, `PUT`, and
`DELETE /api/v1/push/subscription`, with a user token that has the `push` scope. App tokens get 422.

- Each token has at most one subscription, and `POST` replaces it with a new one, as on Mastodon. Subscription IDs are
  UUIDs rather than numbers. A subscription ends when its token is revoked, its app is revoked, or the user's password
  changes.
- The server's key is `server_key` on the subscription, `configuration.vapid.public_key` in `GET /api/v2/instance`,
  and `vapid_key` on applications.
- `subscription[standard]=true` encrypts messages as RFC 8291's `aes128gcm`. Without it they use the older `aesgcm`, as
  on Mastodon. Keys can be base64url, with or without padding, or plain base64.
- `subscription[endpoint]` has to be an HTTPS URL of at most 2048 characters, on a public address. Others get 422, as
  do a `p256dh` that isn't a P-256 point and an `auth` that isn't 16 bytes.
- `data[alerts]` takes Mastodon's types and `pleroma:emoji_reaction` for [emoji reactions](#emoji-reactions). Types that
  aren't given aren't pushed, and other keys are ignored. `move`, `pending.quote`,
  `severed_relationships`, and `moderation_warning` notifications are never pushed.
- In a `PUT`, `data[alerts]` replaces every alert when it's given, as on Mastodon, and is kept when it isn't. A missing
  `data[policy]` keeps the policy. `POST` defaults it to `all`.
- `followed` pushes only notifications from accounts the user follows, and `follower` only those from accounts that
  follow the user.
- Messages have Mastodon's fields: `access_token`, `preferred_locale`, `notification_id`, `notification_type`, `icon`,
  `title`, and `body`. The title and body are always in English. The body is a status's content warning if it has one,
  otherwise its text, cut to 140 characters, or the sender's handle for notifications without a status.
- With Pleroma's [`hide_notification_contents`](#notification-policies-and-requests) on, every message leaves out who
  sent it and what it says. The title only names the type, such as "New mention", the body is empty, and the icon is
  the placeholder avatar.
- A message that can't be sent is retried for up to 48 hours, which is also its `TTL`. A push service that answers 400,
  404, or 410 ends the subscription, and so does an endpoint whose host stops having a public address.

## Conversations

Follow [Mastodon's conversations API](https://docs.joinmastodon.org/methods/conversations/).

- `GET /api/v1/conversations`, `DELETE /api/v1/conversations/:id`, and `POST /api/v1/conversations/:id/read` are
  implemented.
- Pages default to 20 conversations and allow up to 40. Use the `Link` header for pagination. Cursors identify the
  latest status in each conversation.
- A conversation is a thread of direct statuses for one participant set. A new top-level message starts a separate
  conversation even with the same participants.
- Only stored statuses are included, and missing remote parents are never fetched. Thread parts join when a missing
  parent arrives, which can merge provisional conversation entries.
- Existing direct messages appear as read conversations after upgrading. New incoming messages make a conversation
  unread, and sending a message or marking it read clears that.
- Deleting a conversation hides it only for the user, until a newer message arrives, and doesn't delete statuses.
- Notification read markers are independent.
- As in Mastodon, silent mentions don't create recipient conversations.
- Suspended, deleted, and domain-blocked accounts are omitted from conversation accounts and message summaries.
  A conversation's latest status leaves out accounts hidden from the user's notifications, and a direct status from one
  of them doesn't start a conversation.
- A direct status that the user's [notification policy](#notification-policies-and-requests) filters joins its
  conversation only once its request is accepted, unlike on Mastodon.

## Markers

Follow [Mastodon's markers API](https://docs.joinmastodon.org/methods/markers/).

- `GET /api/v1/markers` and `POST /api/v1/markers` support `home` and `notifications` with Mastodon's scopes.
- Reads without `timeline[]` return `{}`. Writes accept JSON, form, or multipart bodies and return marker versions and
  timestamps.
- Saving a notifications marker controls both notification unread counts without dismissing notifications.
- The home position must be a status ID, and the notifications position a notification ID, which can be given as a JSON
  number too. Invalid values get a 422. Concurrent marker updates can get a 409.
  Missing or other users' notification and conversation IDs get a 404.
- These endpoints require user tokens, and an app token gets a 422.

## Filters

Follow [Mastodon's filters API](https://docs.joinmastodon.org/methods/filters/), in both its v2 form at
`/api/v2/filters` and its deprecated v1 form at `/api/v1/filters`, which some clients still use.

### Matching

- Statuses have Mastodon's `filtered`, listing the user's unexpired filters that they match in any context. It's left
  out without a user token.
- A boost matches by the status it boosts. The user's own statuses, and boosts of them, never match, as Mastodon's own
  app treats them, so notifications about them aren't hidden either.
- Keywords are matched without regard to case, in a status's content warning, text, poll options, and media
  descriptions. For a status from another server, its text is what its HTML shows.
- A whole-word keyword only needs a word boundary at an end that's a letter, digit, or underscore, so `#tag` doesn't
  match `#tagged` but does match `#tag!`.
- A `hide` filter, or an `irreversible` v1 filter, hides matches in the selected contexts. `home` covers the home
  timeline, `notifications` covers notifications about matched statuses, and `public` covers public and hashtag
  timelines. `thread` covers a status’s context, and `account` covers account statuses. The same filters apply to
  streams of those timelines.
  - Pages can then have fewer statuses than `limit`, but their `Link` headers still work.
  - A status that's fetched by itself is always given, with `filtered`.
  - `warn` and `blur` filters are left to clients.

### Limits and behavior

- A user can have up to 100 filters, each with up to 100 keywords and 1000 statuses. Titles can be up to 256 characters,
  and keywords up to 512. Mastodon has no limit on how many there are, and going over these gets a 422.
- Adding a status to a filter needs a status the user can see, or the answer is a 404. A status that's deleted is taken
  out of the filters it was in.
- Where more than one copy of the server runs, a change to a user's filters can take up to a minute to apply to what the
  other copies list.
- `keywords_attributes` can be a list or an object keyed by position in JSON. In a form, it can be
  `keywords_attributes[][keyword]`, where the nth value of each field makes the nth keyword, or numbered, as
  `keywords_attributes[0][keyword]`. A keyword's `id` that isn't one of the filter's gets a 404, and nothing changes.
- A new keyword's `whole_word` defaults to true in v2, as on Mastodon, and to false in v1, as Mastodon documents.

### v1

- Each v1 filter is one keyword of a v2 filter, with the keyword's ID. Creating one makes a filter named after the
  phrase.
- The context, `irreversible`, and expiry of a filter with more than one keyword can't be changed through v1, as on
  Mastodon, but unlike Mastodon its keywords' phrases and `whole_word` can. `phrase` and `context` aren't required when
  updating.
- A `blur` filter is shown as not `irreversible`, and making it not `irreversible` leaves it as it is.
- Deleting a v1 filter removes its keyword, and also its v2 filter if nothing else is left in it, where Mastodon keeps
  an empty filter.

## Lists

Follow [Mastodon's lists API](https://docs.joinmastodon.org/methods/lists/), with
`GET /api/v1/timelines/list/:list_id` and `GET /api/v1/accounts/:id/lists`.

- A user can have up to 50 lists, as on Mastodon, and a title can be up to 256 characters, which Mastodon doesn't limit.
  Going over either gets a 422. Lists are listed oldest first.
- An account can be added once the user follows it or has asked to, as on Mastodon.
  - Adding one they don't follow, or one that's suspended, deleted, or unknown, gets a 404, and one that's already in
    the list a 422. Either way, none of the accounts are added.
  - Unfollowing or blocking an account takes it out of the user's lists, as on Mastodon.
  - Removing accounts with an ID that isn't a UUID gets a 404, where Mastodon ignores it.
- `GET /api/v1/lists/:id/accounts` pages by when each account was added, newest first, and the cursors are the IDs in
  the `Link` header, not account IDs. `limit=0` lists all of them, as on Mastodon. Suspended and deleted accounts are
  left out.
- A list timeline reads the statuses currently stored here, like the home timeline. A newly added member’s older
  statuses appear immediately.
  - It lists what the home timeline would of its members' statuses and boosts, apart from direct statuses, and nothing
    from a member whose follow request is still waiting.
  - A member's reply to themselves or to the user is always listed, and other replies by `replies_policy`.
  - Filters for `home` apply to it, as on Mastodon.
- `exclusive` leaves the members' statuses and boosts out of the home timeline and the `user` stream, apart from what a
  followed hashtag adds.

## Streaming

Follows [Mastodon's streaming API](https://docs.joinmastodon.org/methods/streaming/), over a WebSocket at
`/api/v1/streaming`, which `urls.streaming_api` points to, and as server-sent events at its other paths.

### Events

- There are no `announcement`, `announcement.reaction`, `announcement.delete`, `notifications_merged`, or
  `encrypted_message` events.
- `filters_changed` is sent on `user`, as on Mastodon, with no payload: the WebSocket message has no `payload`, and the
  event stream's `data` is empty.
- An edit that makes a status match a filter that hides it there is sent as a `delete`. `delete` goes to every stream
  that carries statuses, whether or not it carried that status.
- Events can arrive out of order, or more than once, shortly after what they're about happens.

### Streams

- Streams follow the same visibility and filters as their timelines. `user` follows the home timeline, `list` follows
  the selected list, and `public` and `hashtag` follow their respective timelines. `direct` carries conversations, as
  on Mastodon, rather than the direct timeline's statuses. Remote statuses appear once Elysium
  stores them.
- `public`, `public:local`, `public:remote`, their `:media` forms, `hashtag`, and `hashtag:local` work without a token,
  as their timelines do. With one, they need `read:statuses`.
- The bubble timeline has no stream, as on Akkoma.
- `user`, `direct`, and `list` need `read:statuses`, as on Mastodon, though a list's timeline needs `read:lists`.
- `user:notification` needs `read:notifications`, with a user token, and `user` only has notifications if the token can
  read them.

### Errors and limits

- The token can be in the `Authorization` header, the `access_token` query parameter, or the `Sec-WebSocket-Protocol`,
  but the last two only work for streaming.
- Pleroma's `{"type": "pleroma:authenticate", "token": …}` is answered as on Pleroma, with a `pleroma:respond` message:

  ```json
  {
    "event": "pleroma:respond",
    "payload": "{\"type\":\"pleroma:authenticate\",\"result\":\"success\"}"
  }
  ```

  The result is `success` for the token the connection was opened with. Otherwise it's `error`, with an `error` of
  `already_authenticated` for a different token. A connection opened without a token can't be authenticated this way,
  and gets `unauthorized`.
- A WebSocket can have up to 50 subscriptions, and more get an error.
- An invalid WebSocket command gets an error message in the form `{"error": …, "status": 400}`. The message uses a
  `status` of 401 for a missing token or 403 for a missing scope. The connection stays open for command errors. If
  subscribing to the stream given in the URL fails, Elysium sends the error and closes the connection.
- An event stream with a missing or invalid `tag`, or a missing `list`, gets a 400, and one with an app token for a
  stream that needs a user gets a 422.
- A `list` that isn't the user's, or doesn't exist, gets a 401 with "Not authorized to stream this list", as on
  Mastodon, on a WebSocket too.
- The server limits how many streaming connections can be open at once, from all clients together. Past that, a
  WebSocket is closed with code 1013, and an event stream gets a 503.
- A connection is closed within about 30 seconds of its token being revoked or expiring, or its account being
  suspended.

## Accounts and follows

Follow [Mastodon's accounts API](https://docs.joinmastodon.org/methods/accounts/) and
[search API](https://docs.joinmastodon.org/methods/search/).

### Endpoints

Only these exist:

- `GET /api/v1/accounts`, `GET /api/v1/accounts/:id`, `verify_credentials`, `lookup`, `search`, `relationships`,
  `familiar_followers`, `:id/statuses`, `:id/followers`, `:id/following`, `:id/featured_tags`,
  and `:id/endorsements`
- `POST /api/v1/accounts/:id/follow`, `/unfollow`, `/remove_from_followers`, `/block`, `/unblock`, `/mute`, `/unmute`,
  `/note`, `/endorse`, `/unendorse`, `/pin`, and `/unpin`
- `POST /api/v1/accounts`, to [sign up](#signing-up), and `POST /api/v1/emails/confirmations`, to send its email
  again
- Pleroma's `POST /auth/password`, to [reset a password](#resetting-a-password)
- `PATCH /api/v1/accounts/update_credentials`
- `DELETE /api/v1/profile/avatar` and `/api/v1/profile/header`
- `GET /api/v1/follow_requests`, and `POST /api/v1/follow_requests/:account_id/authorize` and `/reject`
- `GET /api/v1/blocks`, `/api/v1/mutes`, and `/api/v1/endorsements`
- `GET /api/v1/suggestions` and `/api/v2/suggestions`, and `DELETE /api/v1/suggestions/:account_id`. The server never
  suggests accounts, so the lists are always empty, and removing one does nothing.
- `GET`, `POST`, and `DELETE /api/v1/domain_blocks`
- `GET /api/v2/search`

### Signing up

`POST /api/v1/accounts` follows [Mastodon's](https://docs.joinmastodon.org/methods/accounts/#create), and takes any
token with `write:accounts`, including one from `client_credentials`. It follows the server's sign-up mode, as the
`/signup` page does, and shares its limit of 5 sign-ups an hour from one address.

#### With an invite

- With `invite_code`, the account is created straight away.
- `email` is optional. If the server can send email, the address is emailed a link, and kept once that's opened. A taken
  or invalid one gets 422, and no account is made. If the server can't send email, `email` is ignored.
- From an address whose sign-ups need approval, sign-ups wait for an admin whatever the server's mode, even with
  `invite_code`. An invited one that gives no `email` waits straight away, without confirming anything.

#### Refused sign-ups

| Sign-up                                                                                   | Response                                    |
|-------------------------------------------------------------------------------------------|---------------------------------------------|
| Without `invite_code`, on a server that only takes invites                                | 403 `This action is not allowed`            |
| Any, while the server has no accounts                                                     | 403 `This action is not allowed`            |
| From an address with an [IP block](#admin-ip-blocks) on sign-ups                          | 403 `This action is not allowed`            |
| Without `invite_code`, and `email` has an [email domain block](#admin-email-domain-blocks) | 422 with `ERR_BLOCKED`, or waits for an admin |
| Without `invite_code`, and `email` has an [address block](#admin-canonical-email-blocks)  | 422 with `ERR_TAKEN`                        |
| Without `invite_code`, and the provider's mail servers can't be looked up                 | 503, and can be tried again                 |

Blocks are checked again when the person opens the emailed link. If the address has been blocked since, the token keeps
getting 403 `Your login is missing a confirmed e-mail address`, and `POST /api/v1/emails/confirmations` can give another
address.

#### The returned token

The token is like Mastodon's for an account that's waiting. It has the application's scopes, except admin ones. Until the
account is ready, requests with it get an error:

| Sign-up                                        | Response                                                     |
|------------------------------------------------|--------------------------------------------------------------|
| Hasn't opened the emailed link                 | 403 `Your login is missing a confirmed e-mail address`       |
| Confirmed, and waits for an admin's approval   | 403 `Your login is currently pending approval`               |
| Rejected, or the link expired after a day      | 401                                                          |

#### Parameters

- `locale`, `time_zone`, and `date_of_birth` are ignored, and emails are in English.
- `reason` is optional, even when sign-ups need approval.
- Passwords are 8 to 128 characters, and usernames 1 to 30 letters, digits, or underscores.

#### Sending the link again

`POST /api/v1/emails/confirmations` sends a new link while the sign-up waits for its address to be confirmed. It takes
the token from `POST /api/v1/accounts` whatever its scopes.

- The link goes to `email` if it's given, which the sign-up then uses.
- The earlier link stops working, and the new one expires when it would have, a day after the sign-up.
- A sign-up can ask for 5 emails an hour, and a request with `email` also counts toward the limit on sign-ups from one
  address.
- An invalid, taken, or blocked `email` gets 422 with `details`, as signing up does. A failure to send or to look up its
  mail servers gets 503 and changes nothing.
- A token whose sign-up expired gets 401, since the sign-up is gone.

### Resetting a password

Pleroma's `POST /auth/password` emails a link to choose a new password to the account whose confirmed address is
`email`, given in the query or a form body. It needs no token or CSRF token, and allows any origin.

- It always answers 204 with no body, whether or not an account has the address, the address is valid, or the server can
  send email. Nothing is sent to a suspended account or one whose login is disabled.
- One address can ask 5 times an hour, and gets 429 with `Retry-After` after that. An account is sent at most 3 links an
  hour, and further requests still get 204.
- Pleroma's `nickname` isn't accepted.
- The link works once, for an hour, and opens a page on this server. NodeInfo's `metadata.mailerEnabled` is true when
  the server can send email.

### Accounts on other servers

- An account on another server shows its profile as of when this server last fetched it, so a change can take a while
  to show if its server doesn't announce it.
- A remote account's `acct` uses its verified [WebFinger address](../FEDERATION.md#webfinger) when available. The
  `username` still comes from the actor's `preferredUsername` when it provides one. A user's domain block covers both
  the domain in `acct` and the actor's own. Account searches by username match either username.
- One with no name has its username as `display_name`, where Mastodon sends an empty one.
- `avatar`, `header`, their `_static` forms, and `pleroma.background_image` use `/media_proxy/accounts/:id/…` until
  they are cached. That URL
  downloads the image and redirects to the local copy. If Elysium cannot download the media or an admin rejects it for
  the account or domain, these fields use the original URL, which may be on another host.
- A `fields` entry containing only an HTTPS URL can get a `verified_at` after the profile is fetched. If the URL is an
  HTML link, its text has to match its destination. The linked page has to link back with `rel="me"` to the actor URI
  or to the profile URL on the actor's origin, matching the case of its path and query.
- `followers_count` and `following_count` only count accounts on this server, and `hide_collections` is null.
- `discoverable`, `indexable`, and `is_cat` are what the actor document said when this server last fetched it, and
  `bot` is true when its type is `Service` or `Application`.
- `GET /api/v1/accounts/:id/statuses` only lists its statuses stored here, and `:id/featured_tags` only counts those.
- `moved` is the account its actor document or `Move` last said it moved to. It's left out if that account isn't stored
  here, or is suspended, deleted, or on a blocked server.

### Profile

#### Changing a profile

`PATCH /api/v1/accounts/update_credentials` can change:

| Setting          | Parameters                                                                                               |
|------------------|----------------------------------------------------------------------------------------------------------|
| Profile          | `display_name`, `note`, and [`fields_attributes`](#profile-fields)                                       |
| Images           | `avatar`, `header`, `pleroma_background_image`, and [their descriptions](#profile-images)                |
| Account          | `locked`, `bot`, `discoverable`, `indexable`, `hide_collections`, and `is_cat`                           |
| Posting defaults | `privacy`, `language`, `sensitive`, `quote_policy`, and `quote_others`, [in `source`](#posting-defaults) |
| Pleroma's        | [Account settings](#pleromas-settings) and [app settings](#pleromas-app-settings)                        |

- An invalid value, or any other field with a value, gets a 422 naming it, and nothing is changed.
- Empty values are ignored, except where they clear what's there: `display_name`, `note`, `fields_attributes`,
  `source[language]`, `pleroma_background_image`, and the images' descriptions.
- `source` also has `discoverable`, `indexable`, and `hide_collections`, as on Mastodon. They're accepted there too, so
  clients can send them back. The top-level values win when both are given, including `hide_follows` and
  `hide_followers`.
- `is_cat` is Elysium's own field. It's true for an account that says it's a cat, as Misskey's `isCat` does, and every
  Account entity includes it.
- Turning `locked` off approves the requests that are waiting, as on Mastodon, but in the background, so they can still
  be listed just after the response. Turning it on keeps the account's followers.

#### Posting defaults

These are set in `source`, which also returns them.

- `source[privacy]` can be `public`, `unlisted`, or `private`. `direct` gets a 422, as on Mastodon. The server uses it
  for new statuses and boosts that don't send `visibility`, including scheduled ones.
- `source[language]` is a language code, such as `en` or `pt-BR`, for new statuses that don't send `language`,
  including scheduled ones. An empty value or `null` removes it, as on Mastodon, and `source` then has `""`.
- `source[sensitive]` isn't only a default for clients. While it's true, every status with media the user posts or edits
  is marked sensitive, even when `sensitive` is false. Statuses without media aren't affected.
- `source[quote_others]` is Elysium's own. See [Choosing who can quote](#choosing-who-can-quote), which
  covers `source[quote_policy]` too.

#### Preferences

- `GET /api/v1/preferences` needs `read:accounts`, as on Mastodon.

  | Preference                                             | Value                                                     |
  |--------------------------------------------------------|-----------------------------------------------------------|
  | `posting:default:visibility`                           | `source[privacy]`                                         |
  | `posting:default:language`                             | `source[language]`, or `null` for none                    |
  | `posting:default:quote_policy`                         | `source[quote_policy]`                                    |
  | `posting:default:sensitive`                            | `source[sensitive]`                                       |
  | `reading:expand:media`, `reading:expand:spoilers`      | Set at `/settings`. Apps can't change them, as on Mastodon |
  | `reading:autoplay:gifs`                                | Always `false`, as for a new account on Mastodon          |

#### Profile fields

- `fields_attributes` replaces all profile fields. Fields with both name and value empty are left out.
- In JSON, send a list or an object keyed by position. In a form, use `fields_attributes[0][name]` or
  `fields_attributes[][name]`.
- The admin sets how many fields there can be, which is 4 by default. `GET /api/v1/instance` reports it in
  `configuration.accounts.max_profile_fields`, which Mastodon doesn't send.
- A field whose value is only an `https` URL gets a `verified_at` once that page links back to the account with
  `rel="me"`. This server checks when the field is saved, and only follows 3 redirects. A field keeps its `verified_at`
  while its value stays the same.

#### Profile images

Images can only be uploaded in a multipart form, not as data in JSON. They have to be a PNG, JPEG, GIF, or WebP, 8 MB at
most by default. They're always re-encoded as WebP, which removes their metadata.

| Parameter                  | Size                                          | Description                            |
|----------------------------|-----------------------------------------------|----------------------------------------|
| `avatar`                   | Cropped to 400 × 400                          | `avatar_description`                   |
| `header`                   | Cropped to 1500 × 500                         | `header_description`                   |
| `pleroma_background_image` | Scaled down to fit 3840 × 2160 pixels in area | `pleroma_background_image_description` |

- Animated avatars and headers stay animated, and `avatar_static` and `header_static` are their first frame.
- The background is as on
  [Pleroma](https://docs.akkoma.dev/stable/development/API/differences_in_mastoapi_responses/#accounts). An empty value
  instead of a file removes it, and null in JSON leaves it as it is.
- Every account has the background's URL in `pleroma.background_image`, or null. Accounts on servers that send one, such
  as Sharkey and Akkoma, can have one too.

Descriptions are plain text of up to 1,500 characters:

- They can be sent without uploading the image again. An empty value removes one.
- A replaced image keeps its description unless a new one is sent. Removing an image removes its description.
- A description for an image the profile doesn't have is dropped.
- Every account has `avatar_description` and `header_description`, which are empty when there's none, and
  `pleroma.background_image_description`, which is null then.

#### Roles

- An account's `roles` has its role, such as `{"id": "admin", "name": "Admin", "color": "#1f6feb"}`, if the role allows a
  badge, as Mastodon's highlighted roles do, and the user also turned on `show_role`. Otherwise it's empty. It isn't
  federated, so it's always empty for an account on another server.
  - `id` is `admin`, `moderator`, or a UUID for a role the server's admins made. `color` is empty for a role without one.
    Admins can rename every role but `admin`, so use `id` to tell them apart.
  - Pleroma's `pleroma.is_admin` is true for the `admin` role, and `pleroma.is_moderator` for any other that can handle
    reports or manage accounts. Both are left out for accounts that don't show their role, except the user's own, which
    always has them.

#### Relationships and paging

- On followers, following, blocks, mutes, `/api/v1/accounts/search` and `/api/v2/search`, use
  `with_relationships=true` to include the viewer's `pleroma.relationship` on each account in the list.
  It's omitted without a user token with `read:follows`, the scope for `/api/v1/accounts/relationships`.
- Followers, following, blocks and mutes also accept the last listed account's ID as `max_id`, as pleroma-fe sends
  it. The `Link` header still uses the follow, block or mute ID.

#### Pleroma's settings

`update_credentials` accepts Pleroma's account settings, so that pleroma-fe can save the profile and its settings. These
change something:

| Parameter                           | Effect                                                                                            |
|-------------------------------------|---------------------------------------------------------------------------------------------------|
| `hide_follows` and `hide_followers` | Both change `hide_collections`, since an account hides both lists or neither.                     |
| `actor_type`                        | Changes `bot`. `Service` is a bot, `Person` isn't, and `Group` gets a 422.                        |
| `show_role`                         | Shows the user's [role](#roles), if it allows a badge. Saved for any account, and off by default. |

Settings that disagree in one request get a 422, such as `actor_type` and `bot`, or `hide_follows` and `hide_followers`.

The others say what Elysium always does, so any other value gets a 422:

| Parameter                                                                                              | Accepted value                                   |
|--------------------------------------------------------------------------------------------------------|--------------------------------------------------|
| `hide_follows_count`, `hide_followers_count`, `accepts_chat_messages`, `show_birthday`, `no_rich_text` | `false`                                          |
| `hide_favorites`, `allow_following_move`                                                               | `true`                                           |
| `birthday`                                                                                             | Empty                                            |
| `language`, the language of emails, and not `source[language]`                                         | A list that starts with English, such as `en,ja` |

An account's `pleroma` has these:

- `hide_follows` and `hide_followers` follow `hide_collections` for local accounts, and are false for remote ones.
- `hide_follows_count` and `hide_followers_count` are always false, and `hide_favorites` is always true.
- `fqn` is the full `user@domain` address. It includes the account domain for local accounts, and equals `acct` for
  remote ones.
- Only the user's own account includes `allow_following_move`, `accepts_chat_messages`, `show_birthday`, and the settings
  in `source.pleroma`, such as `actor_type` and `show_role`.

#### Pleroma's app settings

`pleroma_settings_store` keeps apps' own settings with the account, as pleroma-fe does. It's an object with a value for
each app, such as `{"pleroma-fe": {…}}`, and can only be sent as JSON.

- Each value replaces that app's, null removes it, and other apps' are kept.
- All of an account's app settings can be 256 KB of JSON in total, and each app's can be 100 objects and lists deep.
  More gets a 422, and nothing is changed.
- They're returned in `pleroma.settings_store`, only from the endpoints that return the user's own account with
  `source`. `verify_credentials` leaves them out for a token that only has `profile`.
- Any app with `read:accounts` or `write:accounts` can read every app's.
- For apps registered as `PleromaFE`, `verify_credentials` supplies an empty `prefsStorage.simple.muteFilters` object
  when the app has no settings yet, or its version 2 settings omit that field. The default only appears in the response
  and leaves saved filters alone.

### Following

- Following an account on another server returns `requested: true` until that server accepts, even if it doesn't
  approve followers by hand.
- Following a `locked` account here that follows you can return `following: true` straight away, when its user has
  chosen at `/settings` to approve requests from people they follow. Clients can't read or change that choice.
- Following yourself, or an account on a server the admin has blocked, gets a 422. Following an account when either
  blocks the other, or on a server the user has blocked, gets a 403, as on Mastodon.
- `reblogs` and `languages` apply to lists and the home timeline, as on Mastodon. A boost uses the original status’s
  language. Statuses with an unknown language always appear. Language matching ignores case, and `pt` also matches
  regional codes such as `pt-BR`.

#### Follow requests and follower lists

- `GET /api/v1/follow_requests` pages by the request, like `:id/followers`, and leaves out suspended and deleted
  accounts. `authorize` and `reject` get a 404 when that account has no request waiting.
- `:id/followers` and `:id/following` page by the follow, so a cursor from a follow that's since been removed gives an
  empty page. If the account hides them, anyone else gets an empty list.
- `GET /api/v1/accounts/familiar_followers` lists the most recent follow first, and gives an empty list for an account
  that hides its followers, unless it's the user's own. For an account on another server, it only knows of followers on
  this server.
- A suspended account gets a 404 from `GET /api/v1/accounts/:id` and the lists, and is left out of
  `GET /api/v1/accounts`, `relationships`, even with `with_suspended`, and of followers and following. An account can
  still be unfollowed, or removed from followers, while it's suspended.

#### Endorsements, notes, and pins

- `POST /api/v1/accounts/:id/endorse` gets a 422 unless the user follows the account, as on Mastodon, and an endorsement
  ends when the follow does, including when the account moves. `/pin` and `/unpin` are the same as `/endorse` and
  `/unendorse`. Endorsements aren't sent to other servers.
- `GET /api/v1/endorsements` and `GET /api/v1/accounts/:id/endorsements` page by when each endorsement was made, like
  `/api/v1/mutes`, and leave out suspended and deleted accounts.
- `GET /api/v1/accounts/:id/endorsements` works without a token. With one, it needs `read:accounts`.
  - If the account hides its endorsements, anyone else gets an empty list. Unlike on Mastodon, an account that hides its
    follows hides these too, unless its owner chose otherwise at `/settings`. Clients can't read or change that choice.
  - An account on another server gets an empty list, and a suspended one gets a 404.
- `POST /api/v1/accounts/:id/note` reads `comment` from the query, a form, or JSON, and gets a 422 if it isn't text, is
  longer than 2,000 characters, or has a NUL character or an unpaired surrogate.
- `GET /api/v1/accounts/:id/statuses?pinned=true` lists the pins the viewer can see, the most recently pinned first,
  with no `Link` header, since they fit in one page. Only `limit` applies, and `max_id`, `since_id`, or `min_id` gets an
  empty list. An account on another server has the pins its server has told this one about, which are only kept for
  statuses stored here, and at most 40 of them.

### Blocks and mutes

- Blocking or muting yourself gets a 422, and so does a `duration` that's negative or not a whole number of seconds.
  `duration` can be up to about 100 years. Muting an account already muted replaces the mute's `notifications` and
  `duration`.
- `POST /api/v1/accounts/:id/block` takes a `duration` too, as on Pleroma. With 0 or none, the block lasts until it's
  lifted. Blocking an account already blocked replaces its `duration`, so leaving it out makes the block permanent.
- `GET /api/v1/blocks` adds Pleroma's `block_expires_at` to each account, which is null if the block doesn't end. NodeInfo
  and `GET /api/v1/instance` list `pleroma:block_expiration` among their features, which pleroma-fe looks for.
- Pleroma's `expires_in`, which pleroma-fe sends, is another name for a mute's `duration`. If both are given, `duration`
  is used, even if it's 0.
- `GET /api/v1/blocks` and `/api/v1/mutes` page by when each block or mute was made, like `:id/followers`, and leave out
  suspended and deleted accounts. A mute that's changed counts as made then, but a block keeps its place. Expired
  blocks and mutes are left out of the lists, and stop applying as soon as they expire. Follows that a block ended don't
  come back.
- `/api/v1/domain_blocks` blocks a server's subdomains too, where Mastodon blocks only the domain given.
  - A domain is read as an admin's [domain block](#admin-domain-blocks) is, so one with a wildcard, a port, or other
    parts of a URL gets a 422, as do IP addresses, a domain with only one label, and this server's own domain.
  - `domain` can be in the query, a form, or JSON, for `DELETE` too.
  - The list pages by when each block was made, defaulting to 100 and at most 200, with cursors in the `Link` header.
- What's hidden by blocks, mutes, and server blocks follows Mastodon: the home, public, and hashtag timelines leave out
  statuses by those accounts and boosts of them, and the home timeline also leaves out replies to them. Threads leave
  them out, apart from the status asked for.
- An account that blocks the user, or the user's server, shows them no statuses, and its statuses get a 404.
- Unlike on Mastodon, the home timeline still shows statuses that only mention those accounts, and searching for
  accounts and hashtags isn't filtered. Searching for statuses is.

### Search

- `GET /api/v1/accounts/search` finds accounts as `search` does below, with the same `following` and `offset`, and
  returns up to 40 by default and at most 80. An `https` URL only finds the account stored with that ID, and another
  server is never asked about it, where Mastodon finds nothing.
- `lookup` and `search` only ask another server about an account, or `search` about a status, for a signed-in user, and
  `search` only when `resolve` is true. Each user can make 30 of those lookups a minute, and then gets a 429.
- `search` finds a query that's a `username@domain` as that one account, and an `https` URL as the one account or status
  there, and nothing else. Any other query matches the start of the usernames this server knows, not display names.
  - A status is found by its URI or by the page its server gave, such as Mastodon's `https://example.com/@alice/1`.
  - A profile page only finds an account with `resolve`.
  - Statuses at a URL are only found for a signed-in user who can see them, even when they block or mute the author, as
    a status's own thread shows it.
  - With `resolve`, a status from another server that isn't stored is fetched, and only stored and found if it's public
    or unlisted. A status that's stored already isn't refreshed.
- `offset` pages through the first 200 account matches and returns an empty list beyond them. `following` limits
  results to accounts the user follows and disables remote lookups. Without a user, `following` is ignored.
  `exclude_unreviewed` is ignored.
- `search` matches hashtag prefixes from public statuses stored here and sorts matches by usage. A valid tag name with
  or without `#` appears first, whether or not anything uses it, as on Mastodon. `offset` counts it, and pages through
  the first 200 results.
- `search` only finds statuses for a signed-in user. As on Mastodon, those are the statuses they wrote, favourited,
  bookmarked, or are mentioned in, and public statuses by accounts whose `indexable` is true, newest first. It only
  finds what the user can see, and leaves out accounts they block or mute. Unlike Mastodon:
  - It matches whole words of a status's text and content warning, in any language, with no stemming, so `cats` doesn't
    find `cat`. Words in quotes are a phrase, `OR` goes between alternatives, and `-` before a word leaves out statuses
    that have it. Mastodon's operators, such as `from:`, `has:`, and `before:`, aren't supported, and are read as words.
  - Poll options and media descriptions aren't searched.
  - A `username@domain` query finds no statuses, and an `https` query finds only the status at that URL.
  - The user's filters don't leave statuses out, but are given in `filtered`.
  - Only the first 200 statuses can be paged through with `offset`, and `max_id` and `min_id` page through the rest.
    They don't apply to accounts and hashtags. An `account_id` that isn't a valid ID finds no statuses.
  - An account on another server is only indexable once this server has fetched its actor since `indexable` was set.

### Directory

- `GET /api/v1/directory` lists accounts whose `discoverable` is true, from this server and others, without a token or
  with `read:accounts`. It takes `offset`, `limit`, `order`, and `local` as on Mastodon, and returns up to 40 accounts by
  default and at most 80.
- It leaves out suspended, deleted, and moved accounts, and those on suspended servers. For a signed-in user, it also
  leaves out accounts they've blocked or muted, or whose server they've blocked, and those that block them, as Mastodon
  does.
- `order=active`, the default, puts accounts that posted most recently first, and those that never have last. Unlike
  Mastodon:
  - `order=new` puts accounts on other servers by when this server first stored them, not by when they were created.
  - An `order` other than `active` or `new` gets a 422.
  - The server's operator can turn the directory off, and then it gets a 404.
- An account on another server is only listed once this server has fetched its actor since `discoverable` was set.

## Reports

Follow [Mastodon's reports API](https://docs.joinmastodon.org/methods/reports/), with the `write:reports` scope.

- A report that cites the server's rules in `rule_ids` is a `violation`, whatever its `category`, as on Mastodon. Rule
  IDs are UUIDs. One that isn't a current rule here gets a 422, and so does a `violation` that cites no rules.
  `rule_ids` in a report is null unless it's a `violation`, and keeps rules that have been deleted since.
- A status in `status_ids` that isn't the account's, or that the user can't see, gets a 404 rather than being left out.
  A report can include up to 100 statuses, and more get a 422.
- `comment` can be up to 1000 characters, as on Mastodon. Reporting your own account gets a 422.
- `forward` only sends the report to the reported account's server, and `forward_to_domains` is ignored. `forwarded` is
  only `true` when the account is on another server.
- A status that's deleted after it's reported goes from the report, and from its `status_ids`.

## Admin reports

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/reports/), under `/api/v1/admin/reports`, with
the `admin:read:reports` and `admin:write:reports` scopes.

- `GET /api/v1/admin/reports` only filters by `resolved`, `account_id`, and `target_account_id`, and pages with
  `max_id`, `since_id`, `min_id`, and `limit`, which defaults to 100 and is at most 200.
- `statuses` has every reported status, even followers-only and direct ones, since whoever reported them shared them
  with admins. `rules` has the rules a `violation` cites, even ones that have been deleted since.
- `PUT /api/v1/admin/reports/:id` changes `category` and `rule_ids`. Any category but `violation` drops the rules.
  `rule_ids` without a `category` makes it a `violation`, and a `violation` keeps the rules it cites unless `rule_ids`
  is given. A rule that isn't one of the server's gets a 422, unless the report cites it already and it's been deleted
  since, and so does a `violation` that would cite no rules.
- Resolving a report doesn't do anything to the account, so suspend it through the accounts API. Resolving a report
  that's resolved already keeps who resolved it first.
- A report from another server has the server's actor, usually its instance actor, as `account`.
- A report is removed when the account it's about is deleted, or when it's by or about an account on a server that's
  been blocked.

## Admin domain blocks

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/domain_blocks/), under
`/api/v1/admin/domain_blocks`, with the `admin:read:domain_blocks` and `admin:write:domain_blocks` scopes.

- `severity` is `suspend`, `silence`, or `noop`, and defaults to `silence`, as on Mastodon. Other values get a 422.
- `reject_media` works on `silence` and `noop` blocks. A `suspend` block always rejects media, and is returned with
  `reject_media` and `reject_reports` as `true`.
- `silence` and `noop` blocks always have `reject_reports` as `false`, since those servers' reports are accepted.
- `obfuscate` is always `false`, and `public_comment` null. Any values sent for `reject_reports`, `obfuscate`, and
  `public_comment` are ignored.
- `PUT` changes only what it's sent, as on Mastodon, and an empty `private_comment` removes it. Changing a block to
  `suspend`, or turning on `reject_media`, removes what that block removes, and changing it back doesn't bring that
  back.
- A domain with a wildcard, a port, or a URL's other parts is refused, as are IP addresses, a domain with only one label
  such as `com`, and this server's own domain or one above it. Blocks always cover subdomains and every port.
- A Unicode domain that converting would change, such as `faß.example`, has to be sent in its `xn--` form.
- `private_comment` can be up to 1000 characters.
- A domain that a broader block already covers gets a 422 with `existing_domain_block`, like one that's already blocked,
  unless the new block does more, such as limiting a subdomain of a `noop` block. `suspend` does the most, then
  `silence`, then `noop`, and then whether media is rejected.

## Admin domain allows

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/domain_allows/), under
`/api/v1/admin/domain_allows`, with the `admin:read:domain_allows` and `admin:write:domain_allows` scopes.

- Allows can be listed and changed whether or not [allowlist mode](accounts.md#allowlist-mode) is on. Admins turn the mode
  on and off at `/admin/domain-allows`, since Mastodon's API has no way to.
- Allowing a domain that's already allowed returns its existing allow, as on Mastodon.
- Domains are read as [domain blocks](#admin-domain-blocks)' are. A domain with a wildcard, a port, or a URL's other
  parts is refused with a 422, as are IP addresses and a domain with only one label such as `com`. Allows always cover
  subdomains and every port.
- Removing an allow while the mode is on removes what's stored from that server, unless another allow still covers it.

## Admin IP blocks

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/ip_blocks/), under `/api/v1/admin/ip_blocks`,
with the `admin:read:ip_blocks` and `admin:write:ip_blocks` scopes.

- `ip` is required, and can be an IPv4 or IPv6 address or a range in CIDR notation. Bits after the prefix are cleared, so
  `192.0.2.7/24` is returned as `192.0.2.0/24`. A missing or invalid one gets a 422, as does a range that already has a
  block.
- A `no_access` block that covers the address the request comes from gets a 422, so that an admin can't cut themselves
  off.
- `sign_up_block` and `sign_up_requires_approval` apply to sign-ups with an invite too, as on Mastodon. If several blocks
  cover an address, the strictest applies.
- `expires_in` is from 1 second to 100 years. Expired blocks aren't returned.
- `PUT` changes only what it's sent. An empty `comment` removes it, and an empty `expires_in` makes the block never expire.
- `comment` can be up to 1000 characters.
- Clients at a `no_access` address get a 403 with a plain-text body for every request, before their token is read.

## Admin email domain blocks

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/email_domain_blocks/), under
`/api/v1/admin/email_domain_blocks`, with the `admin:read:email_domain_blocks` and `admin:write:email_domain_blocks` scopes.

- `allow_with_approval`, which Mastodon accepts and returns but doesn't document, makes sign-ups wait for an admin instead
  of refusing them. It defaults to `false`.
- A block covers subdomains, and domains whose MX records point to a host it covers.
- Blocks apply when an account [changes its address](#managing-your-account) too, unless they have `allow_with_approval`.
- `history` is always empty, since sign-up attempts aren't counted.
- Domains are read as [domain blocks](#admin-domain-blocks)' are, so a domain with only one label such as `com` gets a 422.
  So does one that already has a block.

## Admin canonical email blocks

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/canonical_email_blocks/), under
`/api/v1/admin/canonical_email_blocks`, with the `admin:read:canonical_email_blocks` and
`admin:write:canonical_email_blocks` scopes.

- Hashes are the same as Mastodon's, so blocks can be copied from one server to another.
- `canonical_email_hash` has to be 64 hexadecimal digits, and is ignored if there's an `email`. A missing or invalid value
  gets a 422, as does an address that's already blocked.
- `POST /test` answers a missing or invalid `email` with a 422.
- Blocks apply when an account [changes its address](#managing-your-account) too.
- Suspending a local account adds a block on its address, and ending the suspension removes it.

## Admin accounts

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/accounts/), under `/api/v1/admin/accounts`,
with the `admin:read:accounts` and `admin:write:accounts` scopes.

- `GET /api/v1/admin/accounts` and `GET /api/v2/admin/accounts` ignore `ip` and `invited_by`. Accounts are ordered by their random IDs, not by age, and deleted accounts aren't listed.
  - With no filters, v1 lists every account, local and remote, whatever its status, rather than only active local ones.
    Asking for both `local` and `remote` lists both.
  - `username` matches the start of the username, and `display_name` matches part of the display name.
  - `role_ids[]` works in both, though Mastodon only has it in v2. It takes a `role.id`, once for each role, including
    `user` for local accounts without one. An unknown ID matches nothing. It leaves out sign-ups waiting for approval.
  - `staff` and `permissions=staff` list accounts whose role has any permission.
  - v2 answers an unknown `origin`, `status`, or `permissions` with a 400.
- Sign-ups waiting for approval aren't accounts yet.
  - They're only listed by v1's `pending` and v2's `status=pending`, and other lists leave them out.
  - `GET /:id`, `/approve`, and `/reject` find them by ID, and the account they become keeps that ID.
  - They're shown as the account they'd become, with `approved` false, the reason they gave in `invite_request`, and an
    `account` with no profile.
  - Approving or rejecting one that another admin answered first gets a 403, with the reason in `error`.
- An account only has `id`, `username`, `domain`, `email`, `created_at`, `role`, `confirmed`, `approved`, `disabled`,
  `suspended`, `silenced`, `sensitized`, `invite_request`, and `account`.
  - `confirmed` is always true, since sign-ups are only shown once they confirm their address, if they gave one.
  - `silenced` is true when an admin limited the account or its server. `unsilence` only ends the account's own limit,
    so it stays true while its server is limited.
  - `role` has an `id`, `name`, `color`, `permissions`, and `highlighted`, or is null for a remote account. A local account
    without a role has one with the ID `user`, the name `User`, and `permissions` of `0`.
  - `role.permissions` is a string with Mastodon's permission flags. An admin's has `Administrator` and every flag for
    something Elysium has, rather than every one of Mastodon's.
  - `role.highlighted` says whether the role allows a badge. Its accounts only show it if they also turned on `show_role`.
  - `domain` is the host of a remote account's actor URL. It can differ from the domain in `account.acct`, which uses
    the account's verified WebFinger address. [Domain blocks](#admin-domain-blocks) cover both, but `by_domain` only
    matches `domain`.
  - `email` is null for a remote account, for a local one made from the command line, and for one that signed up with, or
    is waiting to with, an invite and didn't give an address, or hasn't confirmed it yet.
- `POST /:id/action` warns a local account, with `text` as the message, and does what `type` says: `none`, `sensitive`,
  `disable`, `silence`, or `suspend`.
  - The account gets a `moderation_warning` [notification](#types), and an email if it has an address, unless
    `send_email_notification` is false. As on Mastodon, it can see the warning on the website either way.
  - `text` can have up to 2000 characters. A longer one gets a 422.
  - `report_id` resolves that report. Unlike on Mastodon, other open reports about the account stay open, whatever `type`
    is. It needs a role that can handle reports, or gets a 403. An unknown one gets a 404, and one about another account a
    422.
  - There are no warning presets, so `warning_preset_id` gets a 422.
  - Accounts on other servers aren't warned, so `text` is ignored for them, and `none` gets a 403.
- Appeals are only handled on the website, as on Mastodon.
- `sensitive` marks the media in the account's new and edited statuses sensitive, and `unsensitive` stops it. Statuses
  it already has keep their flag either way. `sensitized` doesn't show the account's own `source[sensitive]`.
- `disable` and `enable` are only for local accounts, and get a 403 for a remote one. A disabled account's tokens get a
  403 with `Your login is currently disabled` in `error`, as on Mastodon, and work again once it's enabled.
- `DELETE` doesn't need the account to be suspended first. It's only for local accounts, and gets a 403 for a remote
  one.
- Warning, suspending, disabling, or deleting yourself, or the server's last admin, gets a 403, with the reason in `error`. So
  does acting on an account whose role doesn't rank below the user's, except for an admin acting on another. Deleting needs
  a role that can both manage and delete accounts, which by default is only an admin's.

## Admin trends

Follow [Mastodon's admin API](https://docs.joinmastodon.org/methods/admin/trends/), under `/api/v1/admin/trends`, with
the `admin:read` and `admin:write` scopes. Granular admin scopes aren't enough, as on Mastodon.

- `GET /api/v1/admin/trends/tags`, `/statuses`, and `/links` rank as the [public lists](#trends) do, for no one in
  particular, and include what isn't allowed to trend. They work while the operator has turned trends off. They page with
  `limit` and `offset`, with the public lists' limits and `Link` header.
- `POST /api/v1/admin/trends/tags/:id/approve` and `/reject`, and the same for `statuses` and `links`, return the item.
- A tag's `id` is its normalized name, and `usable` is always `true`. A tag can be reviewed before anyone uses it. A name
  that isn't a tag's gets 404.
- A link's `id` is its URL in URL-safe Base64 without padding. A link can be reviewed before anyone shares it. An `id`
  that isn't a normalized http or https URL gets 404.
- Statuses and links have `trendable` and `requires_review`, as tags do. Only a public status that isn't a boost can be
  reviewed, and any other ID gets 404. The admin's post filters don't apply.
- `requires_review` is `true` only when the operator requires review and no admin has decided. Without a decision,
  `trendable` is `true` unless review is required.

## Admin metrics

Follow Mastodon's admin API for [dimensions](https://docs.joinmastodon.org/methods/admin/dimensions/),
[measures](https://docs.joinmastodon.org/methods/admin/measures/), and
[retention](https://docs.joinmastodon.org/methods/admin/retention/), under `/api/v1/admin/dimensions`,
`/api/v1/admin/measures`, and `/api/v1/admin/retention`, with the `admin:read` scope. Granular admin scopes aren't
enough, as on Mastodon.

- Every key Mastodon has works, and unknown ones are left out. `measures` without `keys` gets a 422.
- Days are in UTC. `start_at` and `end_at` are used as written, without their time or offset. The range is cut to its last
  two years, or for retention its last 31 days or 12 months, as on Mastodon.
- A date that's missing, invalid, or outside 1970 to 9999 gets a 422, as does an `end_at` before `start_at`.
  `space_usage`, `software_versions`, and the `instance_accounts` dimension need no dates.
- Results can be up to five minutes old.
- `limit` is at most 100, which is also the default.
- A tag's `id` is its normalized name. A name that isn't a tag's gets a 404, and a tag nobody has used has zeros. `tag_*`
  counts the same statuses as the tag's `history`.
- `instance_*` counts accounts whose actor or verified address is on `domain`, and never this server's own.
  `include_subdomains`, which Mastodon accepts for measures but doesn't document, works for dimensions too, and is off
  when it's `false`.
- `languages` counts active accounts by their default language for statuses, since there's no interface language. Accounts
  that haven't set one are left out.
- `languages` and `active_users` cover at most the last 180 days.
- `sources` has `web` for people who signed up on the website, whose app has been removed, or who signed up before Elysium
  recorded their app.
- `interactions` leaves out favourites, boosts, and replies that have been undone or deleted since.
- `instance_media_attachments` leaves out previews.
- `space_usage` has `postgresql` and `media`. `software_versions` has `elysium`, `java`, and `postgresql`.

## Managing your account

Pleroma's account settings take a user token with `write:accounts` and the current `password`. Send a form, multipart
body or JSON object (up to 4 KiB of JSON). Check the body even on HTTP 200. Success gives `{"status":"success"}`,
and a wrong password or a refused change gives `{"error":"..."}`. Incorrect passwords count against the same limits
as logging in. Too many attempts get 429 with `Retry-After` in seconds. A busy password checker gets 503.

- `POST /api/pleroma/change_password` signs out every browser and revokes all app access, including the token that
  made the request. Send `new_password` (8 to 128 characters) and a matching `new_password_confirmation`.
- `POST /api/pleroma/change_email` sends a confirmation link to `email`. Success means the message was sent.
  - The old address stays in use until confirmation, which invalidates password reset links sent to it.
  - The link expires after a day, another request replaces it, and changing the password cancels it.
  - An address already in use or reserved can't be taken, and neither can one that an
    [email domain block](#admin-email-domain-blocks) or [address block](#admin-canonical-email-blocks) refuses.
  - The limit is 5 requests per account per hour.
  - Without SMTP the change is refused, and a failure to deliver the message or look up the address's mail servers gets
    503.
- `POST /api/pleroma/delete_account` permanently deletes the account. The server's last admin can't delete their account.
- `POST /api/pleroma/move_account` transfers followers to `target_account`. See [Moving your account](#moving-your-account).

### Two-factor login

These follow [Pleroma's API](https://docs.akkoma.dev/stable/development/API/pleroma_api/). They need a user token with
`write:accounts`, except the first, which needs `read:accounts`. Pleroma's `read:security` and `write:security` scopes
don't exist here. To turn two-factor login on, call the middle three in the order they're listed.

- `GET /api/pleroma/accounts/mfa` returns `{"settings":{"enabled":false,"totp":false}}`. The two are always the same.
- `GET /api/pleroma/accounts/mfa/backup_codes` returns 10 new recovery codes in `codes`. Each call replaces the old ones,
  even when two-factor login is on.
- `GET /api/pleroma/accounts/mfa/setup/totp` returns a new secret in `key`, and as an `otpauth:` link in
  `provisioning_uri`. Each call replaces the secret of an unfinished setup. It gets 422 when two-factor login is on.
- `POST /api/pleroma/accounts/mfa/confirm/totp` takes `password` and the authenticator app's `code`, and turns two-factor
  login on. It signs out every browser, and apps keep their access. A wrong password or code gets 422, and so does
  confirming without recovery codes or a setup.
- `DELETE /api/pleroma/accounts/mfa/totp` takes `password` and turns two-factor login off. A wrong password gets HTTP 200
  with `error`, so check the body.

The last two take the same kinds of body as the endpoints above, return `{}` on success, and have the same 429 and 503.
Wrong codes are limited like wrong passwords.

`/oauth/mfa/challenge` isn't implemented, since people log in on Elysium's own pages, which ask for the code.

### Other settings

People can also hide their followers and following, and choose who sees their
[endorsements](#endorsements-notes-and-pins), on the `/settings` page. As on Mastodon, there's no API for automated
post deletion. It's on the `/settings/post-cleanup` page, and its deletions reach clients as if the author had deleted
each post.

## Importing follows, blocks, and mutes

Mastodon has no API for importing or exporting follows, blocks, and mutes, so imports follow
[Pleroma's API](https://docs.akkoma.dev/stable/development/API/pleroma_api/#apipleromafollow_import), which pleroma-fe and
akkoma-fe use. People can also import and export these on the `/settings/imports` page. There's no API for exports, so
build them from `GET /api/v1/accounts/:id/following`, `GET /api/v1/blocks`, and `GET /api/v1/mutes`, as pleroma-fe does.

- `POST /api/pleroma/follow_import` needs `write:follows`, `POST /api/pleroma/blocks_import` needs `write:blocks`, and
  `POST /api/pleroma/mutes_import` needs `write:mutes`. `follow` grants all three.
- `list` can be a multipart file, or a string in a form, the query, or a JSON body.
- A `list` that starts with Mastodon's `Account address` header is read as one of Mastodon's CSV exports, with its other
  columns. Otherwise it's addresses separated by line breaks or other whitespace, as on Pleroma. Only the first column of
  each line is read, so a CSV file without a header works too. An address without a domain is a local account's.
- The response is the JSON string `"jobs started"`, as on Pleroma. The import runs in the background, and the person can
  follow it on the `/settings/imports` page. What it adds reaches clients as if each account had been followed, blocked,
  or muted one at a time.
- An import only adds, and accounts that can't be found or added are skipped.
- A list can have at most 20,000 accounts, and be at most 2 MiB. One that's larger, has no accounts, or has something that
  isn't an address gets 422, with an `error` saying why, where Pleroma would answer 500.
- A person can only have one import running at once. Another one gets 422 until it's finished.

## Backups

Mastodon has no API for backing up an account, so this follows Pleroma's, which pleroma-fe uses. People can also make
backups on the `/settings/backups` page. See [what's in one](accounts.md#backing-up-an-account).

- `POST /api/v1/pleroma/backups` starts a backup, and `GET` with the same path lists the user's, newest first. Both need
  `read:backups` and return the list.
- `state` is `pending`, `running`, `complete`, or `failed`. `processed` is true once it's `complete`, and
  `processed_number` is how many posts have been written so far.

Differences from Pleroma:

- `url` is null until the backup is complete. A token can't download it. Open it in the user's browser, which asks them to
  log in to the website if they aren't already. On Pleroma, anyone with the link can download the backup.
- `id` is a string, not a number.
- Starting a backup too soon after the last one, or while one is being made, gets 422 with an `error` saying why, rather
  than 400.
- Backups include the user's media, and CSV files of the accounts they follow, block, and mute.

## Moving your account

Moving followers can't be undone. Before [moving](#managing-your-account), add the old account as an alias on the
new one. Use `user@server` or a local username for `target_account` and when adding an alias. An account can move
once every 30 days.

- `GET /api/pleroma/aliases` needs `read:accounts` and returns `{"aliases":["alice@example.org"]}`. An unavailable
  account is listed by its actor URI so that it can still be removed.
- `PUT` and `DELETE /api/pleroma/aliases` take `alias` and need `write:accounts`. Remove one by local username
  or by the value returned by GET. Neither needs a password. Success gives `{"status":"success"}`. An invalid change,
  including a duplicate or more than 10 aliases, gets 422. Too many account lookups when adding an alias or moving
  get 429.

A local account that has moved has `moved` set, as one on another server does, but can still post and follow. Its
owner can clear the redirect at `/settings/move`. The `moved` account never has a `moved` of its own.

## API documentation

The public API reference is available at `/api-docs/ui`, `/api-docs` (OpenAPI JSON), and `/api-docs.yaml`. Each client
endpoint lists its differences and links to Mastodon’s documentation. The reference includes OAuth, required scopes,
and the federation endpoints for ActivityPub, WebFinger, and NodeInfo. A scope such as `read` grants its granular
scopes too.

To sign in through Swagger UI, register an app with the redirect URI
`<base-url>/api-docs/swagger-ui/oauth2-redirect.html`. Enter its `client_id` and `client_secret` under **Authorize**.
Swagger UI uses the request URL to build the redirect URI, so behind a reverse proxy, [configure forwarded
headers](configuration.md#reverse-proxies) for sign-in to work.
