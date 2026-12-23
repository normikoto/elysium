# Federation

Elysium supports server-to-server ActivityPub for basic federation with Mastodon and other common implementations.
This reference describes what peers can send, receive, and fetch.

## Supported federation protocols and standards

- [ActivityPub](https://www.w3.org/TR/activitypub/) (server to server)

  - [Activity support](#activity-support) lists the activities Elysium sends and receives.
- [WebFinger](https://webfinger.net/)
- [NodeInfo](https://nodeinfo.diaspora.software/) 2.0 and 2.1

## Supported FEPs

- [FEP-044f: Consent-respecting quote posts](https://codeberg.org/fediverse/fep/src/branch/main/fep/044f/fep-044f.md), as
  [Quotes](#quotes) describes
- [FEP-2677: Identifying the Application Actor](https://codeberg.org/fediverse/fep/src/branch/main/fep/2677/fep-2677.md)
- [FEP-2c59: Discovery of a WebFinger address from an ActivityPub actor](https://codeberg.org/fediverse/fep/src/branch/main/fep/2c59/fep-2c59.md),
  as [WebFinger](#webfinger) describes
- [FEP-521a: Representing actor's public keys](https://codeberg.org/fediverse/fep/src/branch/main/fep/521a/fep-521a.md),
  for the keys that check integrity proofs, as [Actor keys](#actor-keys) describes, and Ed25519 and ML-DSA-44 RFC 9421
  [HTTP signatures](#http-signatures)
- [FEP-67ff: FEDERATION.md](https://codeberg.org/fediverse/fep/src/branch/main/fep/67ff/fep-67ff.md)
- [FEP-8b32: Object Integrity Proofs](https://codeberg.org/fediverse/fep/src/branch/main/fep/8b32/fep-8b32.md), on
  activities that are sent, and checked on forwarded activities that arrive, as [Integrity proofs](#integrity-proofs)
  describes
- [FEP-7628: Move actor](https://codeberg.org/fediverse/fep/src/branch/main/fep/7628/fep-7628.md), with Mastodon's terms
  and only `movedTo`, as [Moving accounts](#moving-accounts) describes
- [FEP-c0e0: Emoji reactions](https://codeberg.org/fediverse/fep/src/branch/main/fep/c0e0/fep-c0e0.md), as
  [Emoji reactions](#emoji-reactions) describes
- [FEP-e232: Object Links](https://codeberg.org/fediverse/fep/src/branch/main/fep/e232/fep-e232.md), only for quotes
- [FEP-f1d5: NodeInfo in Fediverse Software](https://codeberg.org/fediverse/fep/src/branch/main/fep/f1d5/fep-f1d5.md)
- [FEP-f228: Backfilling conversations](https://codeberg.org/fediverse/fep/src/branch/main/fep/f228/fep-f228.md), with a
  collection of posts, which is served as [Threads](#threads) describes and read when [fetching
  threads](#fetching-threads)

## ActivityPub

### Activity support

`Type(Object)` stands for an activity of that type whose `object` is of that type. Elysium ignores other activities, and
these activities with other objects. Each section linked below says what's checked, and what's sent in reply.

| Activity                                                     | Sent                   | Received                         | Section                                                                    |
|--------------------------------------------------------------|------------------------|----------------------------------|----------------------------------------------------------------------------|
| `Follow(Actor)`, `Undo(Follow)`                              | Yes                    | Of a local user                  | [Follows](#follows), [Following other actors](#following-other-actors)     |
| `Accept(Follow)`, `Reject(Follow)`                           | Yes                    | Yes                              | [Follows](#follows), [Following other actors](#following-other-actors)     |
| `Create(Note)`, `Create(Question)`                           | Yes                    | Yes                              | [Statuses](#statuses), [Polls](#polls)                                     |
| `Create(Note)` that votes in a poll                          | Yes                    | In a local poll                  | [Polls](#polls)                                                            |
| `Create` of `Article`, `Page`, `Event`, `Video`, `Audio`, or `Image` | No             | Stored as a status               | [Other object types](#other-object-types)                                  |
| `Update(Note)`, `Update(Question)`                           | Yes                    | Yes                              | [Statuses](#statuses), [Receiving updates](#receiving-updates)             |
| `Update(Actor)`                                              | Yes                    | Fetches the actor again          | [Actors](#actors), [Receiving updates](#receiving-updates)                 |
| `Delete(Tombstone)` of a status                              | Yes                    | Yes                              | [Statuses](#statuses), [Receiving deletes](#receiving-deletes)             |
| `Delete(Actor)`                                              | Yes                    | Yes                              | [Suspended and deleted accounts](#suspended-and-deleted-accounts)          |
| `Like(Note)`, `Undo(Like)`                                   | Yes                    | Of a local status                | [Likes](#likes)                                                            |
| `EmojiReact(Note)`, `Undo(EmojiReact)`                       | Yes                    | Of a local status                | [Emoji reactions](#emoji-reactions)                                        |
| `Like(Note)` with an emoji in `content` or `_misskey_reaction` | No                   | As a reaction                    | [Emoji reactions](#emoji-reactions)                                        |
| `Announce(Note)`, `Undo(Announce)`                           | Yes                    | Yes                              | [Boosts](#boosts)                                                          |
| `Add(Note, target: featured)`, `Remove(Note, target: featured)` | Yes                 | Yes                              | [Pinned statuses](#pinned-statuses)                                        |
| `Add(Hashtag, target: featured)`, `Remove(Hashtag, target: featured)` | Yes           | Fetches `featuredTags` again     | [Featured tags](#featured-tags)                                            |
| `Block(Actor)`, `Undo(Block)`                                | Unless an admin turns it off | Of a local user            | [Blocks](#blocks)                                                          |
| `Flag` of an actor and its statuses                          | Signed as the instance actor | Of local users and statuses | [Reports](#reports)                                                       |
| `Move(Actor, target: Actor)`                                 | Yes                    | From the old account only        | [Moving accounts](#moving-accounts)                                        |
| `QuoteRequest(Note, instrument: Note)`                       | Yes                    | Of a local status                | [Quotes](#quotes)                                                          |
| `Accept(QuoteRequest)`, `Reject(QuoteRequest)`               | Yes                    | Yes                              | [Quotes](#quotes)                                                          |
| `Delete(QuoteAuthorization)`                                 | Yes                    | Yes                              | [Approvals](#approvals), [Receiving quotes](#receiving-quotes)             |

### Requirements for peers

Elysium refuses or drops what doesn't meet these:

- Each `POST` to an inbox is [signed](#http-signatures) by its `actor`, with draft-cavage and an RSA key, or with RFC
  9421 and an RSA, Ed25519, or ML-DSA-44 key. The signature covers a digest of the body. A copy signed by another
  server needs an [integrity proof](#integrity-proofs), or it's fetched from its origin instead.
- The body is a JSON object of up to 1 MiB, sent as `application/activity+json` or `application/ld+json`, with one
  `actor`.
- The activity's `id` is an HTTPS URL on the same host and port as its `actor`. Only an `Add` or `Remove` can leave it
  out.
- Properties have their usual names. Elysium doesn't process JSON-LD, so a term renamed in `@context` isn't read, as
  [Reading activities](#reading-activities) describes.
- An object in a `Create` or `Update` is attributed to its `actor` alone, and its `id` is on the same host and port.
- An `Update` of a status has an `updated` later than the last edit, or it isn't applied as an edit.
- The actor document is served at the actor's `id`. It has an actor `type`, a `preferredUsername` or a verified
  [`webfinger`](#webfinger) address, and an HTTPS `inbox` on its own host and port, as [Follows](#follows) describes.

These aren't required, but some features don't work without them:

- Accept draft-cavage signatures, or answer them with a `400`, `401`, or `403`, so that Elysium tries again with RFC 9421.
- Answer WebFinger for `acct:` addresses, so local users can follow and mention the actor by its address.
- Answer a `Follow` with an `Accept` or `Reject`. A follow from here isn't active until it's accepted.
- Give `published` on statuses. Statuses fetched for [backfill](#backfill), [threads](#fetching-threads), and
  [pins](#pinned-statuses) are only stored with one.
- Serve an `outbox`, `featured`, and `featuredTags` on the actor's host and port, for [backfill](#backfill),
  [pins](#pinned-statuses), and [featured tags](#featured-tags).
- Give statuses an `interactionPolicy` and answer `QuoteRequest`s, so that quotes wait for approval, as
  [Quotes](#quotes) describes. Without one, a quote of the status is shown straight away.
- Honour `Retry-After` on a `429`.

### Limits

Requests to Elysium:

| What                                           | Limit                                    | Beyond it                                        |
|------------------------------------------------|------------------------------------------|--------------------------------------------------|
| [Inbox](#inboxes) body                         | 1 MiB                                    | `413`                                            |
| Activity `id`                                  | 2048 bytes                               | `400`                                            |
| Deliveries from one server, by default         | 120 a minute, and 20 MiB of bodies an hour | `429`, with `Retry-After`                      |
| Key fetches caused by one address              | 30 a minute, and 4 at once               | `429`, with `Retry-After`                        |
| Refused requests from one address, by default  | 60 a minute                              | `429` for every request until the minute ends    |
| [Signature](#http-signatures) age              | 5 minutes unless it says otherwise, and at most 12 hours, with 1 hour of clock difference | `401` |
| Fetches from one host made on another server's word | 60 a minute, and 15 a minute for each server that causes them | [Delayed](#forwarded-activities), then dropped |

Admins can also [block IP addresses](docs/accounts.md#ip-address-blocks). Every request from a blocked address gets a
`403` with a plain-text body, whatever it's for. Elysium still delivers to servers at that address.

What's kept from other servers:

| What                                           | Limit                                    | Beyond it                                        |
|------------------------------------------------|------------------------------------------|--------------------------------------------------|
| [Mentions](#receiving-statuses) in a status    | 100                                      | Not read                                         |
| [Hashtags](#receiving-statuses) in a status    | 100, of up to 100 characters each        | Not read                                         |
| [Custom emoji](#receiving-custom-emoji) in a status | 100, of up to 256 KB each by default  | Not read, or linked to when too large            |
| [Attachments](#receiving-statuses) in a status | 16                                       | Not read                                         |
| Attachment size, by default                    | 16 MB for images, 100 MB for video, 40 MB for audio | Linked to                             |
| Attachment downloads, by default               | 2 GB an hour for each server             | Linked to until there's room                     |
| Attachment and profile image descriptions      | 1,500 characters                         | Cut short                                        |
| Other languages in `contentMap`                | 8                                        | Not read                                         |
| [Poll](#receiving-polls) options               | 32, of up to 1,000 characters each       | Cut off                                          |
| [Reactions](#emoji-reactions) by one actor to a status | 20 different emoji               | Ignored                                          |
| [Pins](#pinned-statuses) of an actor           | 40                                       | Not kept                                         |
| [Featured tags](#featured-tags) of an actor    | 10                                       | Not read                                         |
| [Profile](#profiles-from-other-servers) `name` | 200 characters                           | Cut short                                        |
| Profile `summary`                              | 20,000 characters once sanitized         | Left out                                         |
| Profile fields                                 | 16, with names of up to 255 characters and values of up to 2,000 | Left out                 |
| Avatars, headers, and backgrounds, by default  | 8 MB                                     | Linked to                                        |
| `alsoKnownAs`                                  | 20 URLs                                  | Not read                                         |
| `preferredUsername`                            | 255 characters                           | The actor is refused                             |
| [Reports](#reports)                            | 110 objects, and 1,000 characters of `content` | Not read, or cut short                     |
| `updated` of a status                          | 1 hour ahead of this server's clock      | The `Update` is ignored                          |
| [Threads](#fetching-threads) fetched           | 40 parents, and 60 replies down to 20 deep | Not fetched                                    |
| [Backfill](#backfill)                          | 40 items of the outbox's first page      | Not read                                         |

What local users can send:

| What                                           | Limit                                    |
|------------------------------------------------|------------------------------------------|
| Display name                                   | 30 characters                            |
| Username                                       | 1 to 30 letters, digits, or underscores  |
| Attachments in a status                        | 4                                        |
| Hashtags in a status                           | 100                                      |
| Other languages in `contentMap`                | 8                                        |
| Poll options                                   | 2 to 4, of up to 50 characters each, open for 5 minutes to a month |
| Pins                                           | 5                                        |
| Featured tags                                  | 10                                       |
| Reactions to a status                          | 20 different emoji                       |
| Items in a page of a collection                | 40                                       |

Admins can change the limits marked "by default" in [Configuration](docs/configuration.md).

### Actors

Local users are actors at `/users/{username}`. Their `type` is `Person`, or `Service` for a user who marks the account
as a bot, as Mastodon sends bots. The type changes when the user changes that setting. A suspended user's document is
always a `Person`.

The `Accept` header decides what a request gets:

| `Accept`                                                               | Response           |
|------------------------------------------------------------------------|--------------------|
| `application/activity+json`, or `application/ld+json` with any profile | The actor document |
| HTML without ActivityPub, `*/*`, or no header                          | The profile page   |
| Anything else                                                          | `406`              |

The standard `application/ld+json; profile="https://www.w3.org/ns/activitystreams"` is one of those profiles.

The document’s `url` points to the profile page at the same URL. Any origin can read the document through CORS.

Usernames are 1 to 30 letters, digits, or underscores, and are matched case-insensitively. A deleted account's username
can't be used again, because other servers can still know its URI.

#### Actor keys

Actor documents include an RSA 2048 `publicKey` at `{actor-uri}#main-key` and `endpoints.sharedInbox` at
[`/inbox`](#inboxes). With [authorized fetch](#authorized-fetch), an unsigned request gets a shorter document without
the profile.

Each actor document, including the shorter one, also has keys in `assertionMethod`, as FEP-521a describes. They check
the actor's [integrity proofs](#integrity-proofs). Elysium signs its own HTTP requests only with the RSA key, but
[checks](#http-signatures) RFC 9421 signatures from other servers made with keys like these.

- An Ed25519 key, `{actor-uri}#ed25519-key`, for `eddsa-jcs-2022` proofs. Its `publicKeyMultibase` is base58btc (`z`).
- An ML-DSA-44 key, `{actor-uri}#mldsa44-key`, for `mldsa44-jcs-2024` proofs, only on servers
  [set](docs/configuration.md#ml-dsa-proofs) to send ML-DSA proofs. Its `publicKeyMultibase` is base64url without
  padding (`u`), with the `mldsa-44-pub` multicodec prefix (`0x1210`), as the [Quantum-Resistant
  Cryptosuites](https://w3c.github.io/vc-di-quantum-resistant/) draft requires. It's left out otherwise, because Fedify
  can't read an actor document with a key type it doesn't know.

```json
"assertionMethod": [{
  "id": "https://elysium.example/users/alice#ed25519-key",
  "type": "Multikey",
  "controller": "https://elysium.example/users/alice",
  "publicKeyMultibase": "z6Mk..."
}, {
  "id": "https://elysium.example/users/alice#mldsa44-key",
  "type": "Multikey",
  "controller": "https://elysium.example/users/alice",
  "publicKeyMultibase": "ukCQ..."
}]
```

The `@context` defines `assertionMethod`, `Multikey`, `controller`, and `publicKeyMultibase` inline, with the IRIs that
`https://www.w3.org/ns/cid/v1` gives them, rather than naming that context. It's protected, and its definitions could
clash with the ones for Mastodon's profile terms.

#### Actor profiles

An actor document also has the user's profile, as Mastodon sends it, and leaves out each part that's empty:

- `name`, the display name, which is plain text of up to 30 characters.
- `summary`, the bio, as HTML: `<p>` paragraphs and `<br>` line breaks, with URLs as `<a>` links and hashtags in
  [the same markup as a status's](#objects). Everything else is escaped.
- `tag`, a `Hashtag` for each hashtag in the bio, as a `Note` has them, and an `Emoji` for each
  [custom emoji](#custom-emoji) in the display name, bio, or fields.
- `icon` and `image`, the avatar and header, as `Image`s with a `url` and a `mediaType` of `image/webp`. They're always
  WebP, and can be animated. An avatar is 400 × 400, and a header 1500 × 500.
- `backgroundUrl`, the profile's background, as Sharkey and Akkoma send it. Despite its name, it's an `Image` like
  `icon` and `image`, scaled down to fit 3840 × 2160 pixels in area without being cropped.
- `name` in each of `icon`, `image`, and `backgroundUrl`, when its owner described it: what it shows, as plain text of
  up to 1,500 characters. It's left out otherwise.
- `attachment`, the fields, as `PropertyValue`s (`schema:PropertyValue`), each with a `name` and a `value` that's HTML. A
  URL in a value is a link with `rel="me nofollow noopener noreferrer"`. Whether this server has verified the link isn't
  sent, since each server checks for itself.
- `published`, when the account was created, and `updated`, when the profile last changed, both to the second.
- `alsoKnownAs`, the accounts the user has added as aliases, which can [move here](#moving-accounts), and `movedTo`, the
  account the user has moved to.

A background looks like this:

```json
"backgroundUrl": {
  "type": "Image",
  "mediaType": "image/webp",
  "url": "https://elysium.example/media/…webp",
  "name": "A starry sky"
}
```

These are always included, even when they're false:

| Property                    | True when the user                                                         |
|-----------------------------|----------------------------------------------------------------------------|
| `manuallyApprovesFollowers` | [Approves followers by hand](#follows)                                     |
| `indexable`                 | Lets anyone's search find their public statuses, as Mastodon sends it      |
| `discoverable`              | Chooses to be listed in directories, including this server's               |
| `isCat`                     | Says they're a cat, as Misskey sends it                                    |

`indexable` and `discoverable` are false until the user chooses otherwise. This server's own search follows other
servers' actors' `indexable` in the same way.

`featured` is the user's [pinned statuses](#pinned-statuses), at `/users/{username}/collections/featured`, and
`featuredTags` is their [featured tags](#featured-tags), at `/users/{username}/collections/tags`.

A suspended user's document leaves out `indexable`, `discoverable`, `isCat`, `featured`, and `featuredTags`.

The `@context` defines these terms for the profile:

| Term                        | IRI                                                          |
|-----------------------------|--------------------------------------------------------------|
| `schema`                    | `http://schema.org#`                                         |
| `PropertyValue`, `value`    | `schema:PropertyValue`, `schema:value`                       |
| `Hashtag`                   | `as:Hashtag`                                                 |
| `manuallyApprovesFollowers` | `as:manuallyApprovesFollowers`                               |
| `alsoKnownAs`, `movedTo`    | `as:alsoKnownAs`, `as:movedTo`, both `@id`s                  |
| `toot`                      | `http://joinmastodon.org/ns#`                                |
| `featured`, `featuredTags`  | `toot:featured`, `toot:featuredTags`, both `@id`s            |
| `indexable`, `discoverable` | `toot:indexable`, `toot:discoverable`                        |
| `Emoji`                     | `toot:Emoji`                                                 |
| `misskey`                   | `https://misskey-hub.net/ns#`                                |
| `isCat`                     | `misskey:isCat`                                              |
| `sharkey`                   | `https://joinsharkey.org/ns#`                                |
| `backgroundUrl`             | `sharkey:backgroundUrl`                                      |

- `alsoKnownAs` and `movedTo` are as Mastodon defines them, rather than with FEP-7628's IRIs.
- `backgroundUrl` is as Sharkey defines it. Akkoma's definition adds `"@type": "@id"`, which only matters for a string
  value.

#### Profile updates

The followers' servers get an `Update` of the actor when a user:

- changes their profile or their aliases
- changes whether they approve followers by hand, or whether they're indexable, discoverable, a bot, or a cat
- stops being marked as moved

It's signed by the actor, with the ID `{actor-uri}#profile/{milliseconds}`, and addressed to the public, with the
followers collection in `cc`. Its `object` is the actor document as it is when it's sent, without a `@context` of its
own.

A save that changes nothing sends nothing, and neither does verifying a field.

These aren't ordered, so a server that's been down can get an older `Update` last. The actor's `updated` says which is
newer.

#### Profile link checks

When a field's value is only an `https` URL, this server fetches that page when the field is saved, to see whether it
links back to the actor with `rel="me"`.

- These requests aren't signed, ask for `text/html`, follow up to 3 redirects, and only reach public addresses over
  HTTPS.
- A link back is an `<a>` or `<link>` whose `rel` includes `me`, and whose `href` resolves to the actor's URI, ignoring
  a trailing slash.

#### Followers and following

An actor's `followers` and `following` are `OrderedCollection`s at `/users/{username}/followers` and
`/users/{username}/following`. They're served as `application/activity+json` or `application/ld+json` with any profile,
including for `*/*` or no `Accept` header, and any origin can read them through CORS. There's no web page at these URLs,
so a request that only accepts HTML gets a 406.

Each collection has a `totalItems` and a `first` page, at `?page=true`. A page is an `OrderedCollectionPage` with:

- `partOf`
- up to 40 `orderedItems`, which are actor URIs, newest follow first
- a `next` page if there are more, at `?page=true&max_id={cursor}`

Only accepted follows are counted or listed, and suspended actors are left out. A user can hide who's in their
collections. Then a collection, or any page of it, only has its `totalItems`, with no `first` or items.

#### Outbox

An actor's `outbox` is an `OrderedCollection` at `/users/{username}/outbox`, served like
[followers and following](#followers-and-following), with the same paging, 403, and 410. It lists the user's public and
unlisted posts and boosts, newest first, and `totalItems` counts them.

- A post is the `Create` that was [sent](#statuses) for it, embedding the `Note` as it's served now.
- A boost is its [`Announce`](#boosts).
- Followers-only and direct posts, followers-only boosts, and boosts of posts that can't be shown are left out, so a
  page can have fewer than 40 items and still have a `next`.

Any signature is ignored unless [signed fetches are required](#authorized-fetch). The [instance
actor](#instance-actor)'s outbox, at `/actor/outbox`, is always empty.

### Instance actor

The server itself is an `Application` actor at `/actor`, with the `preferredUsername` `instance.actor`. It's for
signing requests that no user is behind, which so far means fetching keys and actor documents, and sending
[reports](#reports).

Its document is served as `application/activity+json` or `application/ld+json` with any profile, and any origin can read
it through CORS. It never requires a signature. The document has:

- `url`, a link to the front page, since there's no web page at the actor's own URL.
- A key identified as `{actor-uri}#main-key`, and an Ed25519 key in `assertionMethod` as [a user does](#actor-keys).
- `endpoints.sharedInbox`, which is `/inbox`.
- `name`, the server's name, or its domain when the admin hasn't
  [set one](docs/accounts.md#name-description-and-icon).
- `icon`, a WebP `Image`, omitted when there's none.

No `Update` is sent when the name or icon changes, so other servers see a change when they fetch the actor again.

It isn't counted as a user. It can't be followed, so a `Follow` of it is ignored, with no `Reject`.

The instance actor is linked from the NodeInfo well-known URL at `/.well-known/nodeinfo` for servers that look for such
a thing per FEP-2677. Elysium currently does not do this with other servers.

### Objects

Statuses are `Note` objects at `/users/{username}/statuses/{id}`, which is also the URL of their web page. These are
served the same way as actor documents: the same `Accept` types get the object, requests that accept HTML get the page,
and any origin can read both through CORS. Public and unlisted statuses are served to anyone, unless they're
[local-only](#local-only-statuses).

A fetch of a `Note` doesn't need a signature unless [signed fetches are required](#authorized-fetch), but one is checked
if it's sent. The request is then answered as the actor that owns the signing key:

- **Followers-only statuses** are served to an actor that follows the author and was sent the `Create`, including one
  that has unfollowed and followed again since, and to the actors in the status's `Mention` tags, or in them before an
  edit. A former follower isn't served it. For a status posted before this server version recorded who its `Create` went
  to, it's served to followers who have been following since before it was posted.
- **Direct statuses** are served to the actors in their `Mention` tags, or in them before an edit.
- **Everyone else** gets a 404, the same as for a status that never existed.

Only the signer counts. An instance actor, or any other actor, isn't served a status because other actors on its server
can see it. This matches Mastodon. Misskey's lookups, and Mastodon's and this server's searches, are signed as their
instance actor, so they can't find a followers-only or direct status that wasn't delivered to them.

A signature that can't be accepted gets the answer an unsigned request would. That's for any reason, including a key on
a [blocked domain](#domain-blocks), a suspended signer, or a key that can't be fetched right now. When
[signed fetches are required](#authorized-fetch), it's refused instead. Key fetches count toward the same
[limits](#inbox-limits) as for inboxes.

Answers vary by `Signature`, and a followers-only or direct `Note` has `Cache-Control: no-store, private`. Browsers can't
send a `Signature` header to these URLs from another origin, so what other sites can read through CORS is always the
unsigned answer.

Once a public or unlisted status is deleted, a request for the object gets a `410` with a `Tombstone`, and a request for the
page gets a 404. A deleted followers-only or direct status gets a 404 from then on, even with a signature, the same as one
that never existed.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
  "type": "Tombstone",
  "formerType": "Note",
  "deleted": "2026-01-02T00:00:00Z"
}
```

A `Note` has `id`, `attributedTo`, `url`, `published`, `to`, `cc`, `content`, and `sensitive`. Its `@context` defines
`sensitive` as `as:sensitive`, `Hashtag` as `as:Hashtag`, and `blurhash`, `focalPoint`, and `Emoji` in Mastodon's
`toot` namespace, as Mastodon's does. It can also have:

- `likes`: the post's likes collection, at `{note-uri}/likes`.
- `shares`: the post's [boosts](#boosts) collection, at `{note-uri}/shares`.
- `updated`: when it was last edited, if it has been.
- `summary`: the content warning, as plain text rather than HTML, which matches Mastodon.
- `inReplyTo`: the parent status.
- `context`: the [collection of its thread's posts](#threads), if it's listed in one.
- `contentMap`: the `content` under its language, then under each other language its author wrote it in, up to 8, if
  its language is set.
- `summaryMap`: the content warning in the same languages, if it has one. A language its author didn't write one in
  has the post's own `summary`.
- `source`: for a status written in Markdown, the text as written, with `mediaType` `text/markdown`, as Misskey and
  Pleroma send it. `content` is still the HTML to show, and only uses the tags that
  [statuses from other servers](#receiving-statuses) keep, so headings are bold paragraphs and images are links. A plain
  text status has no `source`. A `source` that another server sends is ignored.
- `tag`, with these in order:
  - A `Mention` for each account the status mentions, with the actor's ID as `href` and its full address, such as
    `@bob@example.com`, as `name`. Mentioned accounts that have since been suspended or deleted are left out.
  - A `Hashtag` for each of its hashtags, up to 100, with `#` and the normalized name as `name`, such as `#café`. A
    normalized name is lowercase, in Unicode's NFKC form. Its `href` is this server's page of public statuses with the
    tag, `/tags/{name}`, which is HTML only, and isn't an ActivityPub collection.
  - An `Emoji` for each [custom emoji](#custom-emoji) that its text, content warning, or poll options name.
- `attachment`: a `Document` for each of its images, video, and audio, up to 4, in order, as Mastodon sends them. A
  status can have attachments and empty `content`. Each `Document` has `mediaType` and `url`, and can have:
  - `name`: the description, as plain text.
  - `width` and `height`: for images only.
  - `focalPoint`.
  - `blurhash`: for new image uploads and supplied thumbnails.
- `quote`: what it [quotes](#quoting-a-status). Once the quote is approved, `quoteUri`, `quoteUrl`, `_misskey_quote`, a
  `Link` tag, and `quoteAuthorization` are there too.
- `interactionPolicy`: who can [quote](#quote-policies) it, which every `Note` has.

An image's `mediaType` is always `image/webp`. Video and audio are the files as they were uploaded, so theirs is one of
`video/mp4`, `video/quicktime`, `video/webm`, `audio/mp4`, `audio/mpeg`, `audio/ogg`, `audio/flac`, or `audio/wav`.

The `@context` also defines `quote` and `quoteAuthorization` in FEP-044f's namespace, `quoteUri` in Fedibird's,
`quoteUrl` as `as:quoteUrl`, `_misskey_quote` in Misskey's, and `interactionPolicy`, `canQuote`, `automaticApproval`,
and `manualApproval` in GoToSocial's, as Mastodon's does.

Statuses are addressed like this, where `followers` is the author's followers collection and `mentioned` the actors in its
`Mention` tags:

| Visibility     | `to`      | `cc`                 |
|----------------|-----------|----------------------|
| Public         | public    | followers, mentioned |
| Unlisted       | followers | public, mentioned    |
| Followers-only | followers | mentioned            |
| Direct         | mentioned |                      |

A reply that isn't direct also has the parent's author in `cc`, if its `inReplyTo` is shown and that's someone else. A
direct reply only addresses its parent's author if it mentions them, as on Mastodon. A quote also addresses the quoted
status's author, as [quotes](#quoting-a-status) describes.

In the `content`, a mention is a link to the actor's ID, in Mastodon's markup:
`<span class="h-card" translate="no"><a href="…" class="u-url mention" title="@bob@example.com">@<span>bob</span></a></span>`.
Only the username is shown, also for an actor on another server. A hashtag is a link to its `href`, with the name as it
was written: `<a href="…" class="mention hashtag" rel="tag">#<span>Café</span></a>`.

A reply's `inReplyTo` is shown if the parent is public or unlisted, or if a followers-only status replies to its author's own
followers-only status. A direct reply also shows a followers-only or direct parent if it mentions the parent's author, so
that direct conversations stay threaded.

### Threads

A public or unlisted status that isn't a reply has the collection of its thread's posts at `{note-uri}/context`, as
FEP-f228 has it, and its `context` names it. So does the `context` of each status that the collection lists. Any other
status gets a 404 there. It's served as the `likes` collection is, with the same `Accept` types, signatures, and CORS.
HTML requests redirect to the status's page.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000/context",
  "type": "OrderedCollection",
  "attributedTo": "https://elysium.example/users/alice",
  "totalItems": 3,
  "first": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000/context?page=true"
}
```

- `attributedTo` is the thread's author.
- Each `OrderedCollectionPage` has up to 40 IDs in `orderedItems`, oldest first, starting with the status that starts the
  thread. `next` has a `min_id` cursor. Unlike this server's other collections, the order is chronological, as FEP-f228
  has it.
- It lists the public and unlisted replies under that status that are stored here, down to 40 replies deep, including
  those from other servers, by their own IDs. A reply that isn't public or unlisted, or is
  [local-only](#local-only-statuses), is left out, and so are the replies under it. Statuses by suspended or deleted
  accounts, or from [blocked servers](#domain-blocks), are left out too.
- A local reply to a thread that started on another server has no `context`, since that server lists its thread.

### Custom emoji

Admins add this server's custom emoji, each with a shortcode of 2 to 100 ASCII letters, digits, or underscores, matched
with case. Text names one by its shortcode between colons, such as `:blobcat:`, as on Mastodon: the shortcode can't
touch a letter, a digit, or another colon, and one inside a URL doesn't count. The `content` keeps the shortcode as text,
and each emoji that's used is a `tag`:

```json
{
  "id": "https://elysium.example/emojis/019a0000-0000-7000-8000-000000000000",
  "type": "Emoji",
  "name": ":blobcat:",
  "icon": {
    "type": "Image",
    "mediaType": "image/webp",
    "url": "https://elysium.example/media/019a0000-0000-7000-8000-000000000001.webp"
  }
}
```

The image is always WebP, and can be animated. It fits within 256 × 256 pixels' worth of area, keeping its shape.
There's no `updated`, since an emoji's image never changes: an admin removes it and adds another. The `id` serves the
same object, with an `@context` of its own, as `application/activity+json` or `application/ld+json` with any profile,
including for `*/*` or no `Accept` header, and any origin can read it through CORS.

One that's been removed gets a `404`. A removed emoji's shortcode shows as text from then on, and nothing is sent
about it, so other servers keep the copies they have until they fetch what used it again.

#### Receiving custom emoji

An `Emoji` in a `Note`'s or `Question`'s `tag` is kept if its `name` is a shortcode between colons, and its `icon` is an
object with an HTTPS `url`, or that URL alone. Up to 100 are kept, and the first of each shortcode is taken.

An emoji belongs to the server of the actor whose status used it, as on Mastodon, so a server can only define its own,
whatever host its `id` or image is on. Its `id` is kept, and is the image's URL if there isn't one.

A new emoji is downloaded shortly afterward, [as attachments are](#receiving-attachments), and counts toward the same
hourly limit. Its image has to be within 256 KB by default, which an admin
[can change](docs/configuration.md#custom-emoji-settings), and is kept as WebP. One that's too large or isn't an image is linked to instead.

A later status or `Update` replaces an emoji if it gives the same shortcode a different image, or an `updated` later
than the one kept. It doesn't if its `updated` is earlier than the one kept.

Emoji are also read from [actor documents](#profiles-from-other-servers). Emoji that no status, reaction, or profile
here uses any more are removed.

### Inboxes

There are three kinds of inbox:

- Each local user's, at `/users/{username}/inbox`.
- The instance actor's, at `/actor/inbox`.
- A shared inbox at `/inbox`, which every actor document gives as its `endpoints.sharedInbox`.

They all work the same way, since who an activity is for comes from the activity rather than the inbox it was sent to.
They accept a `POST` with a `Content-Type` of `application/activity+json`, or `application/ld+json` with any profile,
and a body of up to 1 MiB. Activities are read as plain JSON, without a JSON-LD processor, and no `@context` is ever
fetched.

Inboxes can't be read, so a `GET` gets a 403.

| Status | Meaning                                                                                               |
|--------|-------------------------------------------------------------------------------------------------------|
| `202`  | The activity is [queued, or won't be processed](#activities)                                          |
| `400`  | The signature or digest headers can't be read, or the body or the activity's `id` isn't valid         |
| `401`  | There's no signature in a supported format, or it isn't valid                                         |
| `403`  | The activity's `id` is on the wrong host, or the sender is blocked                                    |
| `404`  | The user doesn't exist                                                                                |
| `413`  | The body is too large                                                                                 |
| `415`  | The `Content-Type` isn't one of those above                                                           |
| `429`  | This address or the signer's server is over a limit below, and `Retry-After` says when to try again   |
| `503`  | The sender's key can't be fetched right now                                                           |

A `400` for the body or `id` means one of these:

- The body isn't a UTF-8 JSON object with a string `id`, `type`, and `actor`. An `Add` or `Remove` can leave out its
  `id`, as Mastodon and Misskey send them.
- The `id` isn't a valid URI, or is over 2048 bytes.

A `403` means one of these:

- The activity's `id` is a valid URI, but not an HTTPS URL on the same host and port as its `actor`.
- The signature's key is on a [blocked domain](#domain-blocks).
- The request's address is [blocked](#limits).

#### Inbox limits

**Key fetches.** Requests from one address can start 30 key fetches a minute, with 4 running at once. A request only
counts if it starts a fetch, so one signed with a key this server already has isn't limited, and neither is one waiting
on a fetch that's already running. IPv6 addresses are counted by their /64 network.

**Refused requests.** By default an address can have 60 refusals per minute. Only `413` and signature-related `400` or
`401` responses count, including when Elysium cannot find the key document. A `401` for a key document that returns
`410 Gone` is exempt. After the address reaches the limit, all its inbox requests get `429` until the minute ends, even
valid deliveries, and Elysium skips reading their bodies.

A recently changed key can cause a burst of refusals because Elysium does not immediately refresh recently fetched
keys. Deleted actors whose key documents return `404` can cause refusals too. Admins can change the limit in
[Configuration](docs/configuration.md#inbox-limits).

**Deliveries.** Each server can deliver up to 120 activities per minute by default, with bodies totalling up to 20 MiB
per hour. Admins can change these limits or exempt trusted servers in
[Configuration](docs/configuration.md#inbox-limits).

Elysium groups signers by their actor’s registrable domain according to the [Public Suffix
List](https://publicsuffix.org/). For example, `a.example.com` and `b.example.com` share a limit, while `a.github.io`
and `b.github.io` have separate limits.

IP addresses count separately, with IPv6 grouped by /64. The limits count deliveries that pass every other check,
including duplicate IDs, and exclude requests that receive `429`. Fixed windows allow bursts of up to twice the limit
across a window boundary. `Retry-After` says when the limit resets, and restarting the server clears the counts.

### Activities

A `202` acknowledges the delivery, and means one of these:

- The activity is queued for processing. Queued activities are processed in no particular order.
- It's a repeat of one with the same `id`.
- It was [forwarded](#forwarded-activities), and will be fetched from its origin.
- It was dropped.

[Activity support](#activity-support) lists the activity types Elysium handles, and it ignores the others.

An activity is accepted as it was sent if its `actor`, which can be an array of one, is the actor that signed the request.
One with several actors is answered with a `202` and dropped. [Linked Data Signatures](#linked-data-signatures) aren't
verified.

#### Forwarded activities

An activity is forwarded when its HTTP signer differs from its `actor`. For example, Mastodon may forward a reply to the
followers of the account it replies to.

Elysium accepts the forwarded copy if it has a valid [integrity proof](#integrity-proofs) from the `actor`. It then
processes the activity as a direct delivery from the actor, with two exceptions:

- The delivery counts against the HTTP signer’s server’s [limits](#inbox-limits).
- An `id` that would fail with `400` or `403` on direct delivery gets `202`, and the activity is dropped.

##### Fetching from the origin

Without a valid proof, Elysium queues eligible activities for fetching and responds with `202`. It fetches the
`id` from the origin, signed as the [instance actor](#instance-actor). The ID is recorded as accepted only after the
origin answers, so receiving a forwarded copy leaves the original delivery eligible for acceptance.

To qualify for a fetch, the `id` must be an HTTPS URL on the same host and port as the `actor`, on a remote server
that Elysium has [not blocked](#domain-blocks). Other IDs are dropped with `202`. Eligible deliveries count toward the
HTTP signer’s server’s [limits](#inbox-limits) and can get `429`.

Elysium skips the fetch for IDs it has already accepted or queued. It uses the first delivery time, so an `Undo`
received before the fetch still applies to a forwarded `Follow`.

Elysium accepts an activity from the origin only if its `id` matches the fetched URL and it names one `actor` on the
same host and port. The actor in the fetched activity takes precedence over the one in the forwarded copy.

On a server error or timeout, Elysium retries. A `404`, `410`, or other refusal drops the activity, except when its
`object` is a status object on the actor’s host and port. Then the `object` is used instead:

- **`Delete`**, such as Mastodon's, whose `id` has a fragment: the `object` is
  [checked with its own server](#receiving-deletes).
- **`Create`**: the `object` is fetched, signed as the instance actor.
  - It's kept only if what's served is a [status object](#receiving-statuses) with exactly that `id`, attributed to the
    `actor` alone, and with a `published` no more than 3 days before the first forwarded copy arrived.
  - Who it's for comes from the fetched object's addressing, and nothing else from the forwarded copy is kept.
  - The real `Create` is still accepted if it's delivered later, and its object is then already stored.
- **`Update`**, such as Mastodon's, whose `id` has a fragment: the `object` is fetched in the same way.
  - It's kept if what's served is a [status object](#receiving-statuses) with that `id`, attributed to the `actor`
    alone.
  - It's then [applied as an `Update`](#receiving-updates) would be, so its `updated` decides whether it's an edit, even
    if the same version was applied before.
  - An `Update` of the `actor` itself isn't fetched this way, so it's lost if its origin doesn't serve it.

##### Limits on these fetches

The sender chooses where these fetches go, so they wait for a turn. The limits are shared by all of this server's nodes:

| Fetches                                   | A minute | In a burst | Dropped if the wait is over |
|-------------------------------------------|----------|------------|-----------------------------|
| To one host                               | 60       | 60         | An hour                     |
| To one host, caused by one sending server | 15       | 15         | 15 minutes                  |

- They count the fetches of forwarded activities, of the objects of forwarded `Create`s and `Update`s, of objects
  [checked for a `Delete`](#receiving-deletes), and of [boosted statuses](#boosts) together.
- Sending servers are counted by their registrable domain. One server sending many of these holds up others' fetches
  from the same host for 15 minutes at most.
- Fetches from the sending server itself, such as of its own outbox or pins, only count against the host's limit.

No more than 4 requests to one host are made at once, for fetches of any kind. A fetch that would be over that is tried
again later.

#### Reading activities

Elysium reads activities as plain JSON and matches familiar property names such as `content` and `sensitive`. It
ignores unknown names and does not resolve aliases in `@context`. The following forms are equivalent.

- `to`, `cc`, `bto`, `bcc`, `audience`, `attributedTo`, `type`, and `tag` can be one value or an array, and each address
  can be an ID or an object with an `id`.
- `actor` and `object` can be an ID, an embedded object, or an array of one of those.
- The public collection can be `https://www.w3.org/ns/activitystreams#Public`, `as:Public`, or `Public`.
- `content` and `summary` can be sent only in `contentMap` and `summaryMap`. A value with the language `und` is used first,
  and then the first one given.

An activity is for these local users, going by its addressing and that of the `object` embedded in a `Create` or
`Update`:

- Those named in any of the addressing properties above.
- Those who follow its actor, when the actor's `followers` collection is addressed. Only the actor's own `followers`
  collection is recognized, as given in its actor document. Collections of other actors aren't fetched.
- The `object` of a `Follow`.

### Follows

A `Follow` whose `object` is a local user is accepted straight away, unless the user approves followers by hand, when
it waits for them. A user who approves followers by hand can choose to accept a `Follow` from an actor they follow
straight away, even though their `manuallyApprovesFollowers` is true. An actor they've only asked to follow doesn't
count. Who's following comes from the signature, and not from the activity's body.

A `Follow` from a [limited](#domain-blocks) actor waits for the user's approval even when they don't approve followers
by hand, as on Mastodon, unless the user already follows that actor. Its server isn't told why, and only gets an
`Accept` once the user approves.

The `object` can be an ID, an embedded object with an `id`, or an array of one of those. A `Follow` of anything else
is ignored.

The follower's document is fetched, signed as the [instance actor](#instance-actor), unless a copy from the last 24 hours
is stored. If an older copy is stored, it's used when the fetch fails, unless the server answers with a `404` or `410`. A
`Follow` is refused, and not tried again, unless the document:

- Has an `id` matching the signer, and an actor `type`: `Application`, `Group`, `Organization`, `Person`, or `Service`.
- Has a `preferredUsername` of up to 255 characters, with no control characters, or a verified
  [`webfinger`](#webfinger) address whose username can be used. Other actors on that server can have the same
  username, because an actor's URI is what identifies it.
- Has an `inbox` that's an HTTPS URL on the same host and port as the actor, with no user info. This stops a document from
  aiming this server's requests at another server. An `endpoints.sharedInbox` or `followers` that isn't one is left out,
  without refusing the actor.
- Is on a different domain from this server.

Each `Follow` that's accepted gets an `Accept`, signed as the user being followed, and sent to the follower's `inbox`.
This includes another `Follow` from someone who's already following, since their server may have lost track. It doesn't
matter whether that one has a new `id`, or whether the user approves followers by hand.

The `Accept`'s `id` is `{actor-uri}#accepts/follows/{hash}`, where the hash is the SHA-256 of the `Follow`'s `id`. Its
`object` is the `Follow` with its `id`, `type`, `actor`, and `object`:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#accepts/follows/{sha256-of-follow-id}",
  "type": "Accept",
  "actor": "https://elysium.example/users/alice",
  "object": {
    "id": "https://remote.example/activities/1",
    "type": "Follow",
    "actor": "https://remote.example/users/bob",
    "object": "https://elysium.example/users/alice"
  }
}
```

A `Follow` that waits for the user gets no answer until they decide, however often it's repeated. A newer `Follow` from
the same actor while it's waiting takes its place, and the answer names that one.

Meanwhile the follower doesn't count as one. It's left out of the followers collection, gets no activities sent to
followers, and can't fetch followers-only statuses.

If the user approves it, the follower gets an `Accept` as above. Followers-only statuses posted before then aren't
served to it.

If the user refuses it, the follower gets a `Reject`, with the `id` `{actor-uri}#rejects/follows/{hash}` and the
`Follow` as its `object`, in the same form as an `Accept`:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#rejects/follows/{sha256-of-follow-id}",
  "type": "Reject",
  "actor": "https://elysium.example/users/alice",
  "object": {
    "id": "https://remote.example/activities/1",
    "type": "Follow",
    "actor": "https://remote.example/users/bob",
    "object": "https://elysium.example/users/alice"
  }
}
```

A user can also remove an accepted follower, which gets a `Reject` of the same form.

A repeat of a refused or removed `Follow`'s `id` is ignored for about 34 days, as for one that's been undone. A `Follow`
with a new `id` is a new request.

Changing these settings can answer requests that are waiting:

- When the user stops approving followers by hand, every waiting request is approved, apart from limited actors' ones.
  Turning it on doesn't change who's already following.
- When the user chooses to accept actors they follow straight away, those actors' waiting requests are approved.

#### Undoing a follow

An `Undo` removes a follow, or a request that's waiting, if its `object` names the `Follow` that created it, by `id`, or
as an embedded `Follow` with an `id`. An embedded `Follow` with no `id` removes the follow between its actor and its
`object`. Nothing happens if:

- The embedded `Follow`'s `actor` isn't the actor that signed the `Undo`.
- The follow came from a different `Follow`, which would be a newer one.
- The `Follow`'s `id` isn't an HTTPS URL on the same host and port as the actor, or is over 2048 bytes.

Activities are ordered by when they arrived here, whatever order they're processed in:

- An `Undo` also removes any follow between the two actors from a `Follow` that arrived before the one it names, and stops
  those from creating a follow if they're processed later.
- An `Undo` that names a `Follow` isn't affected by another `Follow` that arrived after the named one, and an `Undo` of an
  embedded `Follow` with no `id` covers every `Follow` that arrived before it.
- A `Follow` that arrived before the one behind an existing follow doesn't replace it, and gets no `Accept`.
- A newer `Follow` replaces an older one's `Accept` if that hasn't been sent yet, and an `Undo` cancels the `Accept` of the
  follow it removes, if that hasn't been sent yet.

If an actor's `Follow`s of more than one account here share an `id`, an `Undo` of that `id` removes all of them, whichever
account its embedded `Follow` names.

An `Undo` of an embedded `Follow` whose `id` isn't known here removes any follow between its actor and its `object` that arrived
before it, because a server can make a new `id`. An `Undo` that only gives an `id` that isn't known has no other effect.

An `Undo` that names a `Follow` before it arrives still counts, for about 34 days, and only stops that actor's `Follow` with
that `id`. If an embedded `Follow` has no `id`, then a `Follow` that arrives after it can't be told apart from a new request,
so it creates a follow.

A `Follow` or `Undo` that repeats an `id` from the same actor is processed again, rather than dropped. Misskey before
2026.11.1 uses the same `id` for each `Undo` between two actors, so a repeated `Undo` can undo a new follow. A repeated
`Follow` gets another `Accept`, unless an `Undo` covers it. It's then treated as a retry, so a new request to follow needs
a new `id`.

### Profiles from other servers

Whenever an actor's document is fetched, as for a `Follow` or an `Update`, its profile is stored with it, and replaces what
was stored before. A part that can't be used is left out, without refusing the actor:

- `name`, as plain text on one line, cut to 200 characters.
- `summary`, or `summaryMap`, as HTML, sanitized as [statuses' `content`](#receiving-statuses) is. One that's longer than
  20,000 characters once sanitized is left out.
- `attachment` items of type `PropertyValue`, as Mastodon sends profile fields: `name` as plain text, of up to 255
  characters, and `value` as sanitized HTML, of up to 2,000 characters. Up to 16 are kept, in order.
- `icon` and `image`, as the avatar and header, and `backgroundUrl`, as the background, as Sharkey and Akkoma send it.
  Each can be a URL, an `Image` whose `url` is a URL or a `Link`, or an array of those, whose first item is taken. Only
  HTTPS URLs are kept. An `Image`'s `name` is its description, as plain text, cut to 1,500 characters.
- `tag` items of type `Emoji`, read as they are [for statuses](#receiving-custom-emoji), and stored under the actor's
  domain.
- `manuallyApprovesFollowers`, `indexable`, `published`, and `url`, a URL or a `Link`, of which the first with an HTTP
  or HTTPS `href` is taken. An actor without `indexable`, or with anything but `true`, isn't indexable, so its public
  statuses are only found here by the users who favourited them or are mentioned in them. A `type` of `Service` or
  `Application` marks the account as a bot, and `Group` as a group.
- `discoverable`, as Mastodon sends it. Only an actor with `discoverable` set to `true` is listed in this server's
  directory, alongside local accounts.
- `isCat`, as Misskey sends it. Anything but `true` means the account isn't a cat.
- `alsoKnownAs`, one ID or an array of IDs or objects with one, of which the first 20 HTTPS URLs are kept, on any server,
  and `movedTo`, an ID or an object with one. A fetch made to check a [move](#moving-accounts) finds the old account
  anywhere in the list. Clients are shown the account as moved while `movedTo` names an actor that's
  stored here and active.

After a profile is stored, its unverified fields that contain only an HTTPS URL can be checked in the background.
If the URL is an HTML link, its text has to match its destination. The linked page has to link back with `rel="me"` to
the actor's URI or its `url` on the same HTTPS origin, matching the case of the path and query. Requests are rate
limited and otherwise follow the same rules as [link checks for local profiles](#profile-link-checks).

Avatars, headers, and backgrounds are downloaded [as attachments are](#receiving-attachments), and count toward the same hourly limit.
Each has to be within 8 MB by default, which an admin [can change](docs/configuration.md#post-and-profile-settings), and is kept as WebP. One
that's too large or isn't an image is linked to instead, until its URL changes. A new URL replaces the copy.

Copies are kept for 30 days by default, after which the image is downloaded again when someone here next views it, or
when the actor is next fetched. A server or account whose media is rejected has its copies removed, and they're linked
to until it's allowed again.

A suspended or deleted actor's profile isn't changed, and a domain block removes the profiles of the server's actors.

### Following other actors

A local user can follow an actor on another server, which they find by its `username@domain` or URL.

**By address:** this server sends an unsigned WebFinger request to `https://{domain}/.well-known/webfinger`. It takes
the `self` link of type `application/activity+json`, or `application/ld+json` with the ActivityStreams profile, and
fetches the actor document as described in [Follows](#follows), with the same checks. One of these has to confirm the
address:

- The actor's verified [`webfinger`](#webfinger) property.
- The actor's `preferredUsername` and domain, ignoring case in the username.
- A WebFinger answer from the actor's own domain that gives the address looked up as the `subject` and links to the
  actor.

**By URL:** the URL is fetched as an ActivityPub document. If that's an actor whose `id` is a different URL, such as a
profile page's, the actor is fetched again from its `id`.

The follow then waits for an answer, and a `Follow` signed as the user is sent to the actor's `inbox`. Its `id` is
`{actor-uri}#follows/{uuid}`, which is new each time the user follows, so an answer to an earlier request doesn't count for
a new one. Asking to follow again while the request is waiting sends the same `Follow` again, unless the user's client is
only changing the follow's options, such as whether they're notified of new posts.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#follows/0f8e7c3a-5b1d-4c7e-9a2f-1d3e5b7c9a0b",
  "type": "Follow",
  "actor": "https://elysium.example/users/alice",
  "object": "https://remote.example/users/bob"
}
```

An `Accept` or `Reject` is only acted on if the actor that signed it is the one being followed, and its `object` is one
of these:

- A `Follow` from here, named by its `id` or embedded with that `id`.
- An embedded `Follow` with no `id`, or with an `id` that isn't from this server. It counts for whatever follow there is
  between its `actor` and the signer, if its `object` is the signer or missing.

An `Accept` makes the follow active, and a `Reject` removes it, whether it was waiting or already accepted. Repeats of
either are processed again.

Anything else is ignored, including an `Accept` or `Reject` of another type of activity.

When the user unfollows, or withdraws a request that's still waiting, the `Follow` isn't sent if it hasn't been already. An
`Undo` is sent either way, with the `id` `{follow-id}/undo`, and it waits until any request with the `Follow` to the same server
has ended:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#follows/0f8e7c3a-5b1d-4c7e-9a2f-1d3e5b7c9a0b/undo",
  "type": "Undo",
  "actor": "https://elysium.example/users/alice",
  "object": {
    "id": "https://elysium.example/users/alice#follows/0f8e7c3a-5b1d-4c7e-9a2f-1d3e5b7c9a0b",
    "type": "Follow",
    "actor": "https://elysium.example/users/alice",
    "object": "https://remote.example/users/bob"
  }
}
```

What the followed actor posts is stored once following them is accepted, as [Receiving statuses](#receiving-statuses)
describes. Following an actor on a [blocked domain](#domain-blocks) is refused.

#### Backfill

When a `Follow` from here is accepted, the followed actor's `outbox` is fetched, signed as the
[instance actor](#instance-actor), to store what they posted before. This happens again for a later accepted follow, and once
for several follows of the same actor at the same time. Fetches share the per-host [turns](#forwarded-activities) of other
fetches made on another server's word.

- **The outbox:** the `outbox` given in the actor document is only used if it's an HTTPS URL on the same host and port as
  the actor. It has to be an `OrderedCollection` or `Collection` whose `id` is the URL fetched.
- **Its first page:** `first` can be embedded, or an ID on the actor's host, which is fetched and has to be an
  `OrderedCollectionPage` or `CollectionPage` with that `id`. A collection with no `first` is read for its own items.
  Only that first page is read, and `next` is never followed.
- **Its items:** up to 40 of `orderedItems`, or `items`, are read. Only a `Create` whose `actor` is the followed actor
  is used. `Announce`s, items that are only an ID, and other activities are skipped.
- **Each `Create`'s `object`** can be an embedded `Note`, as Mastodon and Misskey send it, or the `Note`'s ID, as
  GoToSocial sends it. An ID on the actor's host and port that isn't stored here is fetched, signed as the instance
  actor, each taking its own turn, and has to come back with the same `id`.
- **Each `Note`** has to be attributed to that actor alone, with an `id` on its host and port, and be public or
  unlisted, read [as for a `Create`](#receiving-statuses). It also needs a `published`.
- **Storing:** these are stored as if they'd been sent then, with the same checks on content and repeats, except that they're sorted by
  their `published` time, so they don't look newer than statuses that arrived before them. Local accounts they mention
  aren't notified.
- **Failures:** a `404`, `410`, or other refusal ends the backfill, and a server error or timeout is tried again later. Nothing is fetched
  if no local account still follows the actor, or the actor is suspended or on a blocked domain.

### Statuses

A new status is sent as a `Create`, signed as the user:

| Status                                     | Sent to actors on other servers                              |
|--------------------------------------------|--------------------------------------------------------------|
| Public, unlisted, or followers-only        | The user's followers, and those it mentions                  |
| Direct                                     | Those it mentions                                            |
| Public or unlisted reply to a remote status | Those above, and the author of the status it replies to     |

Each server's shared inbox is used for the recipients that have one, so that they share one delivery. Other recipients'
`inbox` is used otherwise.

A mention of `@user@domain` is looked up through WebFinger when the status is posted, as
[Following other actors](#following-other-actors) describes. One that can't be found stays as text, and isn't sent
anything.

Followers are worked out shortly after posting, and statuses from before someone followed aren't sent. A followers-only
status only goes to those who were already following when it was posted.

Each copy of this server sends at most 3 activities at a time to one server, and any others wait for their turn. A
delivery that gets a `5xx`, `408`, or `429`, or no answer, is retried for up to 3 days, honouring `Retry-After`. So is
one that keeps waiting for its turn because the server answers too slowly. After that it isn't sent, unless an admin
here retries it.

A delivery that gets any other `4xx` isn't retried.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {"sensitive": "as:sensitive", "Hashtag": "as:Hashtag",
    "toot": "http://joinmastodon.org/ns#", "blurhash": "toot:blurhash",
    "focalPoint": {"@container": "@list", "@id": "toot:focalPoint"}}],
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000#create",
  "type": "Create",
  "actor": "https://elysium.example/users/alice",
  "published": "2026-01-01T00:00:00Z",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers"],
  "object": {
    "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
    "type": "Note",
    "attributedTo": "https://elysium.example/users/alice",
    "url": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
    "published": "2026-01-01T00:00:00Z",
    "to": ["https://www.w3.org/ns/activitystreams#Public"],
    "cc": ["https://elysium.example/users/alice/followers"],
    "content": "<p>Hello</p>",
    "sensitive": false
  }
}
```

The `object` is the same `Note` that's described in [Objects](#objects). The `id` can't be fetched as an activity, and gives
the `Note` instead, if the `Note` can be fetched. In rare cases, such as after a failure, a `Create` can be sent again with the
same `id`.

#### Sending edits

When a local user edits a status, an `Update` of it is sent, signed as the user, to everyone its
[`Delete`](#sending-deletes) would be sent to. That includes the actors it mentioned before the edit, who can still
fetch it, and those it now mentions, who haven't been sent its `Create`. For a followers-only status, it only goes to
the followers who still follow the author.

Its `id` is `{note-uri}#updates/{milliseconds}`, it's addressed like the `Note`, and its `object` is the `Note` as it is
when the `Update` is sent, with `updated` set.

Each edit's `updated` is at least a second later than the version before, and an edit that changes nothing sends
nothing. A user can change the text, content warning, sensitivity, and language, but not the visibility or
`inReplyTo`, as on Mastodon.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {"sensitive": "as:sensitive", "Hashtag": "as:Hashtag",
    "toot": "http://joinmastodon.org/ns#", "blurhash": "toot:blurhash",
    "focalPoint": {"@container": "@list", "@id": "toot:focalPoint"}}],
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000#updates/1767229260000",
  "type": "Update",
  "actor": "https://elysium.example/users/alice",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers"],
  "object": {
    "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
    "type": "Note",
    "attributedTo": "https://elysium.example/users/alice",
    "url": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
    "published": "2026-01-01T00:00:00Z",
    "updated": "2026-01-01T01:01:00Z",
    "to": ["https://www.w3.org/ns/activitystreams#Public"],
    "cc": ["https://elysium.example/users/alice/followers"],
    "content": "<p>Hello again</p>",
    "sensitive": false
  }
}
```

`Update`s aren't ordered among themselves, so a server can get an older one last, and the `Note`'s `updated` says which
is newer. A repeat, or an `Update` sent after a later edit, can carry a newer `Note` than its `id` suggests. A `Create`
that hasn't been sent to a server yet carries the latest edit, and an `Update` doesn't overtake a `Create` that's being
sent to the same server.

#### Sending deletes

When a local user deletes a status, or an admin removes it, any delivery of its `Create` or `Update`s that hasn't
started is cancelled. A `Delete` is then sent to their followers on other servers and the actors it mentioned, the same
way as a `Create`.

It's addressed like the `Create`, except that it doesn't address the author of a parent status, though it's sent to them
if the `Create` was.

The `Delete` of a followers-only status goes to the followers its `Create` was sent to, so that it can't tell anyone
else that the status existed. That includes any who have unfollowed since, or unfollowed and followed again. For a
followers-only status posted before this server version recorded that, it only goes to followers who are still
following since before it was posted.

A `Delete` doesn't overtake a `Create` or `Update` that's already being sent: it waits until that request to the same
server has ended, which takes at most 30 seconds. This server can only control when each is sent, so a server that handles activities out of order
could still process them the other way around.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000#delete",
  "type": "Delete",
  "actor": "https://elysium.example/users/alice",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers"],
  "object": {
    "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
    "type": "Tombstone",
    "formerType": "Note"
  }
}
```

A `Delete` can be sent for a status that a server never received, and in rare cases, such as after a failure, it can be sent
again with the same `id`.

#### Receiving statuses

Elysium stores the `Note` from a `Create` that addresses a local user. Addressing the author’s `followers` collection
also qualifies if the author has a local follower.

A public or unlisted reply can also qualify through its stored parent, as on Mastodon. If the parent’s author is local,
that author must allow the replier and their server under its [blocks](#blocks). If the parent’s author is remote, at
least one active local follower of that author must allow both.

This covers replies that Mastodon [forwards](#forwarded-activities) to the parent author’s followers, even when the
reply addresses only the replier’s followers and the parent author.

A reply that arrives before its parent, or whose parent was never sent here, waits about a minute for the parent to
arrive, if a local user follows an actor on the parent's host and port. Otherwise it's ignored. If the parent hasn't
arrived, it's fetched from its `inReplyTo` once for all the replies waiting for it, signed as the
[instance actor](#instance-actor), once its host has a [turn](#forwarded-activities).

- It has to come back as a public or unlisted [status object](#receiving-statuses) with that `id` and a `published`,
  attributed to one actor on the same host and port.
- That actor has to be stored here already, with an active local follower, or neither is kept.
- The parent is then stored as for a [thread](#fetching-threads), and each reply is kept if it would have been had it
  arrived after the parent.
- A `404`, `410`, or other refusal drops the replies, and a server error or timeout is tried again later.

A `Note` that isn't for anyone here is ignored, even if it's public, unless it's [boosted](#boosts),
[backfilled](#backfill), or [fetched for a thread](#fetching-threads). A `Question` is stored as a status with a
[poll](#receiving-polls), and a `Note` that's a vote in a local poll is [counted](#voting-in-a-local-poll). A `Note`, a
`Question`, and the [other types](#other-object-types) below are status objects, and what this section says of a `Note`
applies to each of them. Other object types are ignored.

- **Who it's from:** the `Note`'s `attributedTo` has to be exactly the `Create`'s `actor`, and its `id` an HTTPS URL on the
  same host and port. Anything else is dropped.
- **Sent as an ID:** an `object` that's only an ID is fetched from there, signed as the [instance actor](#instance-actor),
  and has to come back with the same `id`. A server error or timeout is tried again later, and other failures drop it.
- **Visibility:** read from the `Note`'s own `to` and `cc`, not the `Create`'s. The public collection in `to` makes it public,
  and in `cc` unlisted. Otherwise, the author's `followers` collection in either makes it followers-only. Anything else is
  direct.
- **Mentions:** `Mention` tags are read, up to 100 of them. A followers-only or direct `Note` is only shown to the
  local users that it or its `Create` addresses one by one in `to`, `cc`, `bto`, `bcc`, or `audience`, besides
  followers for a followers-only one. A `Mention` tag alone doesn't show it to anyone. A local user it addresses
  without a `Mention` tag can see it, but isn't listed as mentioned, as on Mastodon.

  A public or unlisted `Note` lists every local user it tags. Actors on other servers are only listed as mentioned if
  they're already known here, and they're never fetched for this.
- **Hashtags:** a `Hashtag` tag's `name`, with or without its `#`, is the tag, up to 100 of them. Its `href` isn't
  read. Names are matched without regard to case or Unicode composition. One is ignored if it has no letter, has
  characters other than letters, marks, digits, `_`, and an inner `·` or zero-width non-joiner, or is longer than 100
  characters. Hashtag links in the `content` don't count, as on Mastodon.
- **Content:** Elysium keeps `p`, `br`, `span`, `a`, `del`, `s`, `pre`, `code`, `em`, `strong`, `b`, `i`, `u`, `ul`,
  `ol`, `li`, and `blockquote`. Headings become bold paragraphs, and other elements become plain text.
  - An `ol` keeps its `start`.
  - Links keep only HTTP and HTTPS `href` values and get `rel="nofollow noopener noreferrer"`.
  - Only Mastodon’s `h-card`, `mention`, `hashtag`, `u-url`, `invisible`, and `ellipsis` classes are kept, and other
    attributes are removed.
- **Content warnings:** Elysium displays `summary` as a plain-text content warning and marks the status sensitive. It
  also marks a status with attachments sensitive when an admin has
  [marked its author's media sensitive](docs/accounts.md#marking-media-sensitive).
- **Other properties:** Elysium keeps an HTTP or HTTPS `url` or a `Link` to one with `text/html` or no `mediaType`. If
  `published` is absent, it uses the arrival time.
- **Languages:** the status language is the `contentMap` language whose value equals `content`. If none does, it's the
  first language other than `und`. Without `content`, the text and language come from the same `contentMap` entry: `und`
  first, with no language, and then the first one given.

  Elysium keeps up to 8 other valid languages in `contentMap` as the status's translations, which apps can show. Each
  one's content warning is its `summaryMap` value, or the status's `summary` if it has none there. A status without a
  language keeps no others, and nor does an [object that's converted](#other-object-types).

- **Replies:** `inReplyTo` links the status to its parent once both are stored, even if the parent arrives later.
- **Tags:** only `Mention`, `Hashtag`, and [`Emoji`](#receiving-custom-emoji) tags are read.
- **Attachments:** each `Document`, `Image`, `Video`, or `Audio` in `attachment`, one object or an array, up to 16 in
  order, as Misskey allows. [Receiving attachments](#receiving-attachments) says how they're read and downloaded.
- **Repeats:** a `Note` whose `id` is already stored is ignored, so it can't be changed by sending it again. An
  [`Update`](#receiving-updates) is how it's changed.
- **Edits:** a `Note` that has an `updated` later than its `published`, and no more than an hour ahead of this server's
  clock, is stored as edited at that time, so an `Update` that isn't newer can't replace it.

What happens to the statuses of [suspended](#suspended-and-deleted-accounts) actors and [blocked](#domain-blocks)
servers is described with those.

##### Receiving attachments

An attachment is read like this:

- Its `url` is a string, a `Link`, or an array of them, and the first HTTP or HTTPS one is taken. One without such a URL
  is left out.
- Its `mediaType` decides whether it's shown as an image, video, or audio, and its type does only when there's no
  `mediaType`. Other attachments appear as links.
- Its `name` is the plain-text description, up to 1500 characters.
- Valid `width`, `height`, `blurhash`, and two-number `focalPoint` values are kept.

Elysium attempts an unsigned HTTPS `GET` shortly after receipt, with its usual `User-Agent`. It follows up to 3
redirects within 2 minutes and determines the file type from its bytes. Only one file is downloaded from a host at a
time.

- **Size:** the default limits are 16 MB for images, 100 MB for video, and 40 MB for audio. Elysium leaves oversized or
  unsupported files as links and stops trying to fetch them.
- **Errors:** Elysium retries a `5xx`, `408`, or `429`. Any other result besides `200` leaves a link and ends retries.
- **Budget:** attachments count toward the author’s server’s hourly download budget, 2 GB by default, regardless of the
  file’s host. Once a server reaches its budget, its attachments appear as links until the budget has room and someone
  views them again.

Copies are kept for 30 days by default. An attachment that hasn't been downloaded yet, or whose copy was removed, is
downloaded when someone here views it. So a file can be fetched long after its `Note` arrived, more than once. If that
request is past the hourly limit, or gets a `5xx`, `408`, or `429`, the attachment is linked for that view, and tried
again on a later one.

##### Other object types

An `Article`, `Page`, `Event`, `Video`, `Audio`, or `Image` is stored as a status, as on Mastodon. Unlike Mastodon,
this server keeps its `content`. An object whose `type` also includes `Note` or `Question` is read as that type instead.

- **Text:** its `name` in a bold paragraph, then its `content`, then a link to its `url`, or to its `id` if it has no
  `url`. Its `summary` is a content warning and its `contentMap` gives other languages, as for a `Note`, and each
  language gets the same title and link. It can't be a vote in a poll.
- **Authors:** a `Group` in its `attributedTo`, embedded with its `type`, is left out when there's another author, so a
  PeerTube video attributed to its channel as well as to the account that sent it is that account's. This applies to a
  `Note` too.
- **Media:** only its `attachment` is read, as for a `Note`, so a video's files in its `url` aren't downloaded, and a
  `Link` attachment, as Lemmy sends, isn't media.
- **Other properties,** such as an `Event`'s `startTime` and `location`, aren't read.

#### Receiving updates

An `Update`'s `object` can be an ID, an embedded object, or an array of one of those.

##### Updates of actors

An `Update` whose `object` has the `actor`'s own `id` makes this server fetch the actor's document again, signed as the
[instance actor](#instance-actor), however recently it was fetched. It's fetched once more 5 minutes later, since
Mastodon serves actor documents from a cache for 3 minutes. The embedded object isn't read, since not every server says
when an actor changed, so the document's server is the only one that knows what's current.

- **Stored:** [what a `Follow` stores](#follows), which is the username, inboxes, `followers` collection, key, and
  [profile](#profiles-from-other-servers).
- **Keys:** a key that the new document has dropped, or has with a different value, isn't used for signatures from then
  on, and is fetched again when it's next needed. So is a key on the actor's server that the document now lists and that
  couldn't be found before. This holds even if the rest of the new document can't be used.
- **Failures:** a server error or timeout is tried again later. Other failures, including a `404` or `410`, keep the
  older copy, since only a [`Delete`](#receiving-deletes) removes an actor.
- **Ignored:** an `Update` of an actor that isn't stored, or of another actor.

##### Updates of statuses

For an `Update` of a `Note`, Elysium applies [the same checks as for `Create`](#receiving-statuses). The `Note` must be
attributed to the `actor` alone and have an `id` on the same host and port. Elysium fetches an object sent by ID. It
applies the edit to a stored status by the same author.

- **Replaced:** `content`, `summary`, `sensitive`, languages, `Hashtag` and `Emoji` tags, and attachments, as for a
  `Create`. Attachments with the same `url` are updated in place.
- **Left as they are:** visibility, `inReplyTo`, `url`, and `published`.
- **Other languages:** an `Update` that only changes these replaces them without counting as an edit. They're only
  replaced by an `Update` whose `updated` is later than the one they came from.
- **Polls:** a `Question` is read the same way, and its [poll](#receiving-polls) is replaced too. Other object types are
  ignored.
- **Order:** the `Note` needs an `updated`, and is only applied if that's later than its `published` and the edit stored
  last. Activities are processed in no order, so these are ignored:
  - One that's older, or has no `updated`.
  - One more than an hour ahead of this server's clock, which would keep later edits from being applied.
- **No changes:** one that changes none of what's replaced isn't kept as a version, so the status doesn't show as
  edited.
- **Quotes:** what it [quotes](#receiving-quotes), and who can quote it, are applied whatever its `updated` says.
- **Before its `Create`:** an `Update` of a `Note` that isn't stored is treated as its `Create`, with the same checks,
  including who it's for. The `Create` is then ignored when it's processed. A `Note` with no `published` is ignored.
- **Old posts:** if the `published` of a `Note` that isn't stored is 3 days or more before the `Update` arrived, it's
  ordered by its `published` instead of by when it arrived. Nobody here is notified of it, and a direct one is ignored.
  So editing an old post doesn't make it look new here. Mastodon ignores an `Update` of a status it doesn't have if its
  `published` is more than a day old.
- **Forwarded:** an `Update` is [fetched from its origin](#forwarded-activities) like any forwarded activity. Mastodon's
  `Update` IDs have a fragment, so the status is fetched from its own server instead. A forwarded `Update` of an actor
  is only accepted if its origin serves it.

#### Receiving deletes

A `Delete`'s `object` can be an ID, or an embedded object with an `id`, such as a `Tombstone`. It has to be an HTTPS URL on
the same host and port as the `actor`, and anything else is dropped. Its `type` isn't read.

- **Statuses:** a stored status is removed if its author is the `Delete`'s `actor`. A `Delete` of a status by someone else
  is ignored. Activities are processed in no order, so the `id` is remembered for 34 days, and a `Create` of it from the same
  actor that's processed later is ignored.
- **Quote approvals:** a `QuoteAuthorization` that approved a quote stored here
  [revokes it](#receiving-quotes). One that the check below finds gone is acted on with a `404` or `410` too, since the
  quote's `Note` names it.
- **Removed by an admin:** a status that an admin removes here is never stored again, whatever later sends it. No `Delete`
  is sent for it, but local accounts that boosted it send an `Undo` of their `Announce`, as when its author deletes it.
- **Actors:** a `Delete` whose `object` is its own `actor` deletes that actor, if it's stored, and removes its statuses,
  its follows in both directions, and its likes. Nothing is sent back. A `Delete` of an actor that isn't stored is
  ignored.

  This is for good. The actor's URI is refused from then on, with a `403` for deliveries signed with its key, even if
  its server later gives the URI to a new actor.

##### Checks with the object's server

When a `Delete` can't be shown to come from its actor, its `object` is fetched, signed as the
[instance actor](#instance-actor). This is done for:

- A forwarded `Delete` that its origin doesn't serve.
- A `Delete` of an actor by itself whose signature isn't accepted, because its key now answers `404` or `410`, as
  Mastodon's do, or because the actor is [suspended](#suspended-and-deleted-accounts) here. It's answered with a `202`,
  but only if the actor is stored here and not already deleted. Otherwise it gets the `401` or `403` it would have.

The `Delete` is only acted on if the server:

- serves a `Tombstone` with the same `id`, or
- answers `404` or `410` for an actor, or for a public or unlisted status that's stored here.

Servers give the same answer for a followers-only status they won't show the instance actor. So a `404` or `410` doesn't
remove one, or keep a status that isn't stored yet from being stored.

A server error or timeout is tried again later.

#### Looking up statuses

When a local user searches for a URL, and their app asks this server to look it up, the URL is fetched signed as the
[instance actor](#instance-actor), unless it's already stored here as a status's `id` or `url`, or as an actor's `id`.
Nothing is fetched from this server or a [blocked](#domain-blocks) one, and each user can make 30 of these lookups, and
lookups of accounts, a minute.

- What's served at the URL decides what it is. An [actor](#profiles-from-other-servers) is fetched again from its `id`,
  as for a profile page.
- A [status object](#receiving-statuses) can have an `id` other than the URL, as a status's page does on Mastodon. Unless that `id` is
  stored here, it's fetched from its `id` if it isn't the URL, and has to come back with that `id`, attributed to one
  actor on the same host and port. A page can name a status on another server that's stored here, and only finds that.
- Only a public or unlisted status with a `published` is stored, read [as for a `Create`](#receiving-statuses). As with
  [threads](#fetching-threads), it's sorted by its `published` time, and local accounts it mentions aren't notified.
  What it replies to, or quotes, isn't fetched then.
- A `404`, `410`, server error, or timeout finds nothing, and isn't tried again.

#### Fetching threads

When a local user views a status's thread, what it's missing is fetched in the background, signed as the
[instance actor](#instance-actor), each fetch once its host has a [turn](#forwarded-activities).

When a `Create` or `Update` stores a reply whose `inReplyTo` isn't stored here, its parents are fetched the same way,
but not its replies. A reply that isn't for anyone here can [wait for its parent](#receiving-statuses) first.

A status's thread is fetched at most every 15 minutes, and fetching a new reply's parents counts. Nothing is fetched
from this server or a [blocked](#domain-blocks) one.

- **Parents:** a status whose `inReplyTo` isn't stored has that fetched, and then that status's parent, and so on, until
  40 ancestors are stored. Each has to come back as a [status object](#receiving-statuses) with the `id` fetched, attributed to one actor on
  the same host and port. Fetching stops at the first that isn't stored.
- **Replies:** for a status from another server, its `id` is fetched again, and has to come back with that `id`,
  attributed to its author. If it has a `context` that could be fetched,
  [that's read](#threads-read-from-context), as FEP-f228 says. Otherwise, or if the `context` can't be read, its
  [`replies` are](#threads-read-from-replies).
- **Storing:** only a public or unlisted status with a `published` is stored, read [as for a `Create`](#receiving-statuses).
  As with [backfill](#backfill), it's sorted by its `published` time, and local accounts it mentions aren't notified.
- **Failures:** a `404`, `410`, or other refusal skips what was fetched, and what it would have led to. A server error or
  timeout is tried again later.

##### Threads read from `replies`

- `replies` can be embedded or an ID, and so can the collection's `first`. Each page's `next` is followed, up to 10
  pages, counting a collection fetched by its ID.
- The collection and its pages have to be on the same host and port as the status. One fetched by its ID has to be a
  `Collection`, `OrderedCollection`, `CollectionPage`, or `OrderedCollectionPage` with the `id` fetched.
- Up to 20 of each one's `orderedItems`, or `items`, are read, as IDs or objects with one. An embedded reply is only
  read for its `id`.
- Each reply is fetched from its `id`, checked as a parent is, and kept only if its `inReplyTo` is the status whose
  collection listed it.
- A reply's own `replies` are read the same way, down to 20 replies deep, including for a reply that was already stored.
- Fetching stops once 60 replies to the status, and replies to those, are stored.

##### Threads read from `context`

- The `context` is fetched by its ID, which can be on any server other than this one or a blocked one. It has to come
  back as an `OrderedCollection` or `Collection` with that `id`, or the status's `replies` are read instead.
- Its own items are read, then its `first` page, embedded or an ID, and each page's `next`, up to 10 pages, counting the
  collection.
- Pages fetched by their ID have to be on the same host and port as the collection, and be an `OrderedCollectionPage` or
  `CollectionPage` with the `id` fetched.
- Items can be IDs or objects with one, and only the `id` is read. Up to 100 posts that aren't stored here are fetched,
  each from its `id`, and checked as a parent is. The posts' own `replies` aren't read.
- A post is kept only if its own `context` is the collection's `id`, or if it's linked by `inReplyTo` to what's stored
  of the thread: it's the parent of a status there, or its `inReplyTo` is.
- A post whose `inReplyTo` isn't stored is fetched once more a minute later, in case the collection listed its parent
  after it.

### Local-only statuses

A local user can make a status local-only, alongside any visibility. Nothing about it is sent to other servers: no
`Create`, `Update`, or `Delete`, no `Announce` or `Add` of it by local users, no poll results, and no `QuoteRequest`, so
the actors it mentions and the author of the status it replies to aren't sent it either. A fetch of its `Note` gets a
404, with or without a signature, and so does a fetch once it's deleted, rather than a `410`. Outboxes and `featured`
collections leave it out, along with boosts of it.

Its ID is never sent, but if another server has it anyway, a `Like`, `EmojiReact`, `Announce`, or poll `Vote` of it is
ignored, and a `QuoteRequest` for it isn't answered. A reply to it or quote of it by a local user is local-only too.

### Likes

When a local user likes a status from another server, a `Like` signed as the user is sent to the author's `inbox`, and
addressed only to them. Its `id` is `{actor-uri}#likes/{uuid}`, which is new each time. Liking a local status sends
nothing.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#likes/5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f",
  "type": "Like",
  "actor": "https://elysium.example/users/alice",
  "object": "https://remote.example/users/bob/statuses/1",
  "to": ["https://remote.example/users/bob"]
}
```

Unliking cancels the `Like` if it hasn't been sent, and sends an `Undo` either way, with the `id` `{like-id}/undo` and the
`Like` embedded. It waits until any request with the `Like` to the same server has ended.

A `Like` is stored if its `object` is a local status that its actor can see: a public or unlisted one, a followers-only one
if they follow the author or are mentioned, or a direct one that addresses them. A `Like` of anything else is ignored, and
nothing is fetched for it. A repeated `Like` of the same status counts once.

An `Undo` removes a like if its `object` names the `Like` by `id`, embeds it, or embeds a `Like` with no `id` whose `object`
is the status. Only the actor that signed the `Like` can undo it. As with [follows](#follows), activities are ordered by
when they arrived here: an `Undo` covers that actor's likes of the status that arrived before it, but not a newer one, and
stops a `Like` it names from counting if that's processed later, for about 34 days.

A `Note`'s `likes` collection is an `OrderedCollection` with a `totalItems` and a `first` page, paged like [followers
and following](#followers-and-following), with up to 40 `Like` activities a page, newest first. Each has the `id` it was received with.
It's served with the same media types as the `Note`, and any origin can read it through CORS, but a request that
accepts HTML is redirected to the status's page, and any signature is ignored unless [signed fetches are
required](#authorized-fetch). Only public and unlisted statuses have one, and others get a 404, or a 403 if the author
is suspended.

Likes from suspended actors aren't counted or listed, and come back if the suspension ends.

### Emoji reactions

A local reaction to a remote status sends an `EmojiReact` signed by the user to the author’s `inbox`, addressed only
to the author, as on Pleroma and Akkoma. Each reaction has a new `id` of the form `{actor-uri}#reactions/{uuid}`.
Reacting to a local status sends no activity.

`content` contains a Unicode emoji or a custom shortcode between colons. A custom emoji also appears in `tag` [as it
does in a `Note`](#custom-emoji). The `@context` defines `EmojiReact` in LitePub’s namespace.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {
    "toot": "http://joinmastodon.org/ns#",
    "Emoji": "toot:Emoji",
    "EmojiReact": "http://litepub.social/ns#EmojiReact"
  }],
  "id": "https://elysium.example/users/alice#reactions/5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f",
  "type": "EmojiReact",
  "actor": "https://elysium.example/users/alice",
  "object": "https://remote.example/users/bob/statuses/1",
  "content": "👍",
  "to": ["https://remote.example/users/bob"]
}
```

A user can react to a status with up to 20 different emoji, each sent as an `EmojiReact` of its own. Removing a reaction
cancels its `EmojiReact` if it hasn't been sent, and sends an `Undo` either way, with the `id` `{reaction-id}/undo` and the
`EmojiReact` embedded. A reaction isn't a [like](#likes), and isn't sent as one.

These are accepted as reactions to a local status that their actor can see, as likes are:

- An `EmojiReact` whose `content` is one Unicode emoji, or a shortcode between colons with an `Emoji` for it in `tag`.
- A `Like` with an emoji in `content`, or in Misskey's `_misskey_reaction`, as Misskey sends every reaction, its default
  one included. It's taken as a reaction rather than a like, as Akkoma takes it. A `Like` with neither is a like.

A custom emoji belongs to the reacting actor's server, and is [downloaded](#receiving-custom-emoji) as one in a status is.
Misskey names one from a third server as `:shortcode@host:`, which is matched with the `Emoji` named by its shortcode. An
`EmojiReact` whose emoji can't be read is ignored, and so is a reaction to anything but a local status. An actor's 20 first
different emoji on a status are kept, and a repeat of one counts once.

An `Undo` removes a reaction if its `object` names the `EmojiReact` or `Like` by `id`, or embeds it with one. Only the
actor that signed it can undo it. An `Undo` that arrives first stops the reaction it names from counting if that's
processed later, for about 34 days. A reaction can't be undone without its `id`, which every server that sends
reactions includes.

Reactions aren't listed in any collection.

### Boosts

When a local user boosts a public or unlisted status they can see, or one of their own followers-only statuses, an `Announce`
signed as the user goes to their followers and to the status's author. Its `object` is only the status's ID:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000001/activity",
  "type": "Announce",
  "actor": "https://elysium.example/users/alice",
  "published": "2026-01-02T00:00:00Z",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers", "https://example.com/users/bob"],
  "object": "https://example.com/users/bob/statuses/1"
}
```

It's addressed like a status of the same visibility, with the author in `cc`. A boost can be public, unlisted, or
followers-only, and a boost of a followers-only status is always followers-only. Its `id` can't be fetched. Unboosting
cancels the `Announce` if it hasn't been sent, and sends an `Undo` that embeds it, after any request with the
`Announce` to the same server has ended.

Deleting the boosted status, here or on its server, sends an `Undo` too. It goes to the status's author and to whoever
follows the booster at the time, or for a followers-only boost, to the followers its `Announce` was sent to, including
any who have unfollowed since, or unfollowed and followed again. A local status's `Delete` also goes to the followers
of local users who boosted it.

#### Receiving boosts

An `Announce` is only read for its `object`'s ID, and an embedded copy is never used.

- A boost of a local public or unlisted status is always kept.
- A boost of another server's status is only kept if it's addressed to the booster's `followers` collection and a local
  user follows the booster. Naming a local user isn't enough, as on Mastodon.

If that status isn't stored here, it's fetched from its `id`, signed as the [instance actor](#instance-actor), once
its host has a [turn](#forwarded-activities). It has to come back as a `Note` with exactly that `id`, attributed to
one actor on the same host and port, and addressed to the public in `to` or `cc`. Anything else drops the boost, and a
server error or timeout is tried again later. The `Note` is then stored as that actor's status.

A followers-only or direct status can only be boosted by its author.

The `Announce`'s visibility comes from its own `to` and `cc`, read as for a `Note`, and a direct one is ignored. A boost
keeps the `Announce`'s `id`. A later `Announce` of the same status from the same actor takes it over, so an `Undo` of the
older one leaves the boost in place.

An `Undo` or a `Delete` of a boost has to name the `Announce`'s `id`, embedded or alone, and only the actor that sent it
can withdraw it. One that arrives before its `Announce` stops it from being stored, or what it boosts from being
fetched, for about 34 days.

#### Shares collections

A `Note`'s `shares` collection is served like its `likes`, and counts and lists only public and unlisted boosts, as embedded
`Announce`s whose only addressing is the public collection, in `to` for a public boost and in `cc` for an unlisted one.
Boosts from suspended actors, and of a suspended author's statuses, aren't counted or listed, and come back if the suspension
ends.

### Pinned statuses

A local user can pin up to 5 of their own public, unlisted, or followers-only statuses. Their actor's `featured` collection,
at `/users/{username}/collections/featured`, is an `OrderedCollection` that lists the public and unlisted ones, the most
recently pinned first. It isn't paged: each item is the status's `Note`, embedded in `orderedItems` as it's served on its
own, and `totalItems` counts them. It's served like the [outbox](#outbox), with the same media types, CORS, 403, and 410.

A signature is read if there is one, as for a [`Note`](#objects). A signer is also listed the followers-only pins it could
fetch as `Note`s, and that answer has `Cache-Control: no-store, private`. A signer that the user blocks,
or whose server they block, is listed nothing. A signature that can't be accepted gets the unsigned answer, unless
[signed fetches are required](#authorized-fetch).

Pinning a status sends an `Add`, signed as the user, to their followers. Its `object` is the status's ID, and its `target`
is the `featured` collection. It's addressed like the status, without its mentions, and goes to the followers who were sent
it, so pinning a followers-only status tells nobody else that it exists:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#pins/5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f",
  "type": "Add",
  "actor": "https://elysium.example/users/alice",
  "object": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000001",
  "target": "https://elysium.example/users/alice/collections/featured",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers"]
}
```

Its `id` is new for each pin, and can't be fetched. Unpinning cancels the `Add` if it hasn't been sent, and sends a
`Remove` with the `id` `{add-id}/remove` and the same `object` and `target`, after any request with the `Add` to the same
server has ended. Deleting a pinned status only sends its `Delete`, as on Mastodon.

#### Receiving pins

An `Add` or `Remove` from another server is acted on if:

- its `target` is the `featured` collection given in its actor's document, which is only used if it's an HTTPS URL on
  the same host and port as the actor
- its `object` is the ID of a status on the actor's host and port, alone or embedded as a
  [status object](#receiving-statuses)

An `Add` or `Remove` of a `Hashtag` is a change to the actor's [featured tags](#featured-tags), and anything else is
ignored, including Mastodon's `Add`s of its own collections. One without an `id`, as Mastodon and Misskey send them, is
only accepted from the actor that signed it, and can't be [forwarded](#forwarded-activities).

**An `Add`** pins the status if it's stored here and attributed to the actor. One that isn't stored is fetched from its
`id`, signed as the local account that has followed the actor the longest, once its host has a
[turn](#forwarded-activities). Nothing is fetched if no local account follows the actor.

It's pinned if it comes back as a public, unlisted, or followers-only `Note` with that `id`, attributed to the actor
alone, with a `published`. A followers-only one is shown to the actor's followers here. It's stored as
[backfill](#backfill) stores statuses.

**A `Remove`** unpins the status whether or not it's stored.

A repeat of either is processed again, since pinning a status a second time sends the same `Add` as the first time.
They're ordered by when they last arrived here: a `Remove` stops an `Add` that arrived before it from pinning the status
if that's processed later, for about 34 days. At most 40 pins are kept for an actor.

#### Reading `featured` collections

An actor's `featured` collection is fetched when a `Follow` from here is accepted, and when the actor sends an `Update`
of itself. What's listed replaces the actor's pins. This is how pins from before a follow are learned, and the only way
at all from servers that don't send `Add`s, such as GoToSocial.

The fetch is signed as the local account that has followed the actor the longest, as Mastodon signs it as one of its
followers, with a turn of its own. The collection is read like an outbox for [backfill](#backfill):

- It has to be an `OrderedCollection` or `Collection` with the `id` that was fetched, and its `first` page can be
  embedded or fetched.
- Up to 40 items of `orderedItems` or `items` are read, the first as the most recently pinned.
- An item can be an embedded `Note` attributed to the actor, which is stored if an `Add` could pin it.
- An item can also be the ID of a status on the actor's host and port. If it isn't stored, it's fetched like a status an
  `Add` names.
- Other items are skipped.

An actor whose document has no `featured` has no pins.

### Featured tags

A user can feature up to 10 hashtags on their profile. Their actor's `featuredTags` collection, at
`/users/{username}/collections/tags`, is an `OrderedCollection` that lists them all as `Hashtag`s, the most used first,
without pages, as Mastodon serves it. Its `@context` adds `Hashtag` (`as:Hashtag`). Each `Hashtag` has the tag's
normalized name with its `#` as its `name`, and the tag's page on this server as its `href`. A signer the user blocks,
or whose server they block, gets no items.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {"Hashtag": "as:Hashtag"}],
  "id": "https://elysium.example/users/alice/collections/tags",
  "type": "OrderedCollection",
  "totalItems": 1,
  "orderedItems": [
    {"type": "Hashtag", "href": "https://elysium.example/tags/caf%C3%A9", "name": "#café"}
  ]
}
```

Featuring a tag sends the user's followers an `Add` of its `Hashtag`, and no longer featuring it sends a `Remove`, as
Mastodon does. Their `target` is the `featured` collection rather than `featuredTags`, since that's what Mastodon sends
and reads. Unlike Mastodon's, they have an `id`, `{actor}#featured_tags/{id}` for the `Add` and `{add-id}/remove` for
the `Remove`, and are addressed to `as:Public`, with the followers in `cc`. A `Remove` is sent after any request with its
`Add` to the same server has ended, and an `Add` that hasn't been sent by then isn't.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {"Hashtag": "as:Hashtag"}],
  "id": "https://elysium.example/users/alice#featured_tags/0198f1f2-7c3a-7d2e-9a51-3f0c2b6d8e41",
  "type": "Add",
  "actor": "https://elysium.example/users/alice",
  "object": {"type": "Hashtag", "href": "https://elysium.example/tags/caf%C3%A9", "name": "#café"},
  "target": "https://elysium.example/users/alice/collections/featured",
  "to": ["https://www.w3.org/ns/activitystreams#Public"],
  "cc": ["https://elysium.example/users/alice/followers"]
}
```

#### Receiving featured tags

An actor from another server features the hashtags its `featuredTags` collection lists, as Mastodon serves them. The
collection is only used if it's an HTTPS URL on the same host and port as the actor. It's fetched when:

- A `Follow` from here is accepted.
- The actor sends an `Update` of itself.
- The actor sends an `Add` or `Remove` of a `Hashtag` whose `target` is its `featured` or `featuredTags` collection, as
  Mastodon sends one when a tag is featured or no longer is.

The `Add` or `Remove` only starts the fetch, so the collection decides which tags are featured, whatever order these
arrive in. It's fetched once more a minute later, in case a fetch that was already running read it from before the
change.

The fetch is signed as this server's [instance actor](#instance-actor), since featured tags are public, with a turn of
its own, so an actor nobody here follows can have them too. The collection is read as [pins](#reading-featured-collections)
are:

- It has to be an `OrderedCollection` or `Collection` with the `id` that was fetched, and its `first` page can be
  embedded or fetched.
- The first 10 items of `orderedItems` or `items` are read. Each `Hashtag` with a valid tag name in its `name`, with or
  without its `#`, is featured, and the others are skipped.
- What's listed replaces what was featured.
- A collection that can't be fetched, or isn't one, leaves the tags as they were. An actor whose document has no
  `featuredTags` features none.

### Quotes

Quotes follow [FEP-044f](https://codeberg.org/fediverse/fep/src/branch/main/fep/044f/fep-044f.md), as on Mastodon: someone
else's status is only shown in a quote once its author's server has approved the quote with a `QuoteAuthorization`. A
status quotes at most one other. A local user can change what a status quotes by editing it, or remove the quote.

#### Quoting a status

A local quote's `Note` has the quoted status's ID in `quote`, and, once the quote is approved or needs no approval, in
`quoteUri`, `quoteUrl`, and `_misskey_quote` too, along with a FEP-e232 `Link` tag:

```json
{
  "type": "Link",
  "mediaType": "application/ld+json; profile=\"https://www.w3.org/ns/activitystreams\"",
  "rel": "https://misskey-hub.net/ns#_misskey_quote",
  "href": "https://example.com/users/bob/statuses/1",
  "name": "RE: https://example.com/users/bob/statuses/1"
}
```

Servers that only read those can't tell an approved quote from one that isn't, so they're left out until it's approved.
An approved quote of someone else's status also has the approval in `quoteAuthorization`.

The `content` starts with Mastodon's fallback, `<p class="quote-inline">RE: <a href="…">…</a></p>`, unless the text
already links to the quoted status. So does each language in `contentMap`, unless its own text links to it.

The quoted status's author is addressed in `cc`, or in `to` for a direct status, without a `Mention` tag, so that their
server can see a followers-only quote.

##### Asking for approval

A quote of another server's status is pending until its author's server answers a `QuoteRequest`, signed as the quoting
user and sent to the quoted author's own `inbox`, with the quote embedded as its `instrument`:

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {
    "QuoteRequest": "https://w3id.org/fep/044f#QuoteRequest"
  }],
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000002#quote_request",
  "type": "QuoteRequest",
  "actor": "https://elysium.example/users/alice",
  "to": ["https://example.com/users/bob"],
  "object": "https://example.com/users/bob/statuses/1",
  "instrument": {
    "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000002",
    "type": "Note",
    "quote": "https://example.com/users/bob/statuses/1"
  }
}
```

The real `@context` and `instrument` have every term and property that a `Note` has. The `Create` is sent straight
away, as on Mastodon, rather than after the answer.

- **An `Accept`** has to be signed by the quoted author, and name the request by its `id`, alone or embedded. Its
  `result` has to be a `QuoteAuthorization` on the quoted author's host and port, which isn't fetched.
- **A `Reject`** from the quoted author rejects the quote. An `Accept` that follows it approves it.

Either way, an `Update` of the quote [follows](#updates-of-quotes), unless a rejection only changes a quote that was
never shown.

A request whose status is deleted first isn't sent. A request that's still unanswered a minute after it was delivered
is sent once more, under the same `id`, since Mastodon can drop one that it reads while it's still storing the
`Create`.

A local user can ask again for a quote that's pending, rejected, or revoked, at most once an hour. That sends a new
`QuoteRequest` under a new `id`, `{status-uri}#quote_request/{milliseconds}`, since a server answers a repeat of the
same request the same way. Only the newest request's answer counts.

##### Quotes that need no approval

A status on a server that doesn't say who can quote it, with an `interactionPolicy`, is taken to be from a server that
can't approve quotes. So a quote of it is shown, and sent with all of the [quote properties](#quoting-a-status), straight
away. Its `QuoteRequest` is still sent, and a `Reject` still rejects it.

A status that does say who can quote it can't be quoted by
anyone it leaves out, and is pending otherwise. A local user's quote of their own status needs no approval.

##### Updates of quotes

An edit that removes a quote sends an `Update` whose `Note` has none of the quote properties. One that quotes another
status sends an `Update` with the new quote. Approval is asked for as for a new quote, except that the `QuoteRequest` has
a new `id`, as when asking again, so an answer to an earlier request doesn't count. The quoted author of a quote that's
removed or replaced stays addressed in `cc`, or in `to` for a direct status, so their server gets the `Update`.

An `Update` of the `Note` also goes to everyone its `Create` went to when a local quote is approved, rejected, or has its
approval withdrawn, or when a local user changes who can quote a status. Its ID is
`{status-uri}#updates/{milliseconds}`, like an edit's. Its `updated` is when that happened, a second later than any
version sent before, so a server that applies edits by `updated` takes it as the newest. A fetched `Note`'s `updated` is
still only when it was last edited.

#### Quote policies

Each local `Note` says who can quote it in an `interactionPolicy`, as Mastodon sends it:

```json
"interactionPolicy": {
  "canQuote": {"automaticApproval": ["https://www.w3.org/ns/activitystreams#Public"]}
}
```

`automaticApproval` holds the public collection, the author's `followers` collection, or, when only the author's quotes
are approved automatically, the author. A followers-only or direct status, or one posted before this server supported
quotes, can only be quoted by its author.

A local user can choose, for each status or for all of their new ones, whether the quotes that aren't approved
automatically are rejected or wait for them to approve by hand. When they wait, `manualApproval` has the public
collection.

When nobody else's quotes are approved automatically:

```json
"interactionPolicy": {
  "canQuote": {
    "automaticApproval": ["https://elysium.example/users/bob"],
    "manualApproval": ["https://www.w3.org/ns/activitystreams#Public"]
  }
}
```

When their followers' quotes are approved automatically:

```json
"interactionPolicy": {
  "canQuote": {
    "automaticApproval": ["https://elysium.example/users/bob/followers"],
    "manualApproval": ["https://www.w3.org/ns/activitystreams#Public"]
  }
}
```

The policy is what decides, at the time of the request. Changing it doesn't change what's been approved, or what's
waiting for the author.

A remote `Note`'s `interactionPolicy.canQuote` is read as Mastodon reads it: `automaticApproval` and `manualApproval` can
each name the public collection, written in any of its three forms, the author's `followers`, or `{actor-uri}/following`,
and the author alone means nobody else. Anything else is shown to clients as an audience that can't be checked. One with
neither, or empty arrays, counts as none.

#### Answering a `QuoteRequest`

A `QuoteRequest` of a local status is answered by its author's policy. It has to have:

- An `object` that's a public or unlisted local status. A followers-only or direct status is only quoted by its author,
  so a request for one is ignored, as on Mastodon.
- An `instrument` that's the `actor`'s own `Note`, attributed to the `actor` alone, with an `id` on the same host and
  port, whose quote is that `object`. One sent as an ID is fetched.

Anything else is ignored. The answer depends on the policy:

| Request                                                                  | Answer                                       |
|--------------------------------------------------------------------------|----------------------------------------------|
| Refused by the policy, or from an actor the author has blocked           | A `Reject` that embeds it                    |
| Approved automatically                                                   | An `Accept`                                  |
| Approved by hand                                                         | Nothing until the author decides, at any time later. Then an `Accept` or a `Reject` |
| A repeat of one that's waiting                                           | Nothing                                      |

Nothing is stored for a refused request. One that the policy allows stores the `instrument` as the actor's status, if it
isn't stored already, as long as it's public or unlisted, or names the quoted author in `to` or `cc`.

The `Accept` is signed as the quoted author and sent to the actor's own `inbox`:

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {
    "QuoteRequest": "https://w3id.org/fep/044f#QuoteRequest"
  }],
  "id": "https://elysium.example/users/bob#accepts/quote_requests/{sha256-of-request-id}",
  "type": "Accept",
  "actor": "https://elysium.example/users/bob",
  "to": ["https://example.com/users/alice"],
  "object": {
    "id": "https://example.com/users/alice/statuses/1/quote",
    "type": "QuoteRequest",
    "actor": "https://example.com/users/alice",
    "object": "https://elysium.example/users/bob/statuses/019a0000-0000-7000-8000-000000000001",
    "instrument": "https://example.com/users/alice/statuses/1"
  },
  "result": "https://elysium.example/users/bob/quote_authorizations/019a0000-0000-7000-8000-000000000003"
}
```

A `Reject` has the same shape, with `#rejects/` in its `id` and no `result`. A repeated request gets the same answer,
with the same `id`. A quote that was rejected or revoked can be asked for again with a request under a new `id`, which
waits for the author to decide by hand, whatever the policy says, so that asking again can't undo their decision. It
can be asked for once an hour, and a request that comes sooner gets a `Reject`.

An author can also approve a quote they rejected, which sends an `Accept` of the request after its `Reject`.

#### Approvals

A local user's `QuoteAuthorization` is at `{actor-uri}/quote_authorizations/{id}`. It's served as `application/activity+json`
or `application/ld+json` with any profile, and has `Vary: Signature`. It names both statuses by ID and embeds neither:

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {
    "QuoteAuthorization": "https://w3id.org/fep/044f#QuoteAuthorization",
    "gts": "https://gotosocial.org/ns#",
    "interactingObject": {"@id": "gts:interactingObject", "@type": "@id"},
    "interactionTarget": {"@id": "gts:interactionTarget", "@type": "@id"}
  }],
  "id": "https://elysium.example/users/bob/quote_authorizations/019a0000-0000-7000-8000-000000000003",
  "type": "QuoteAuthorization",
  "attributedTo": "https://elysium.example/users/bob",
  "interactingObject": "https://example.com/users/alice/statuses/1",
  "interactionTarget": "https://elysium.example/users/bob/statuses/019a0000-0000-7000-8000-000000000001"
}
```

- One for a public or unlisted quote is served to anyone.
- One for a followers-only or direct quote is only served to a signer who can see the quote: its author, or an actor it
  mentions or was addressed to, and for a local quote, whoever its `Note` is served to.
- Everyone else gets a `404`, as does an approval that's been revoked, or whose statuses are gone.
- A suspended user's approvals get a `403`, and a deleted user's a `410`.

Each approval has its own `id`, which is never served again once it's revoked.

When a local user revokes an approval, a `Delete` of it, signed as the user, goes to the quote's author and to the
user's followers, with the `QuoteAuthorization`'s `id` and `type` embedded and neither status. A local quote also gets
an `Update`. A quote whose `QuoteRequest` is waiting for the user to review gets a `Reject` of it instead. Blocking
someone revokes their accepted and pending quotes of the user's statuses in the same way.

A remote actor's block of a local user doesn't change anything that was approved. A quote from a server that can't ask
for approval has no `QuoteAuthorization`, so revoking it only hides it here.

#### Receiving quotes

A remote `Note` quotes the first status named by one of these, in this order:

1. `quote`
2. `_misskey_quote`
3. `quoteUrl`
4. `quoteUri`
5. A `Link` tag whose `rel` is `https://misskey-hub.net/ns#_misskey_quote`, or Misskey's other spelling of it,
   `https://misskey-hub.net/ns/#_misskey_quote`

Each property can be an ID, an object with one, or an array, whose first item is read.

A `Note` that quotes something is stored if it would be anyway, or if it's public or unlisted and quotes a local user's
status, unless that user blocks its author. It's shown as a quote once it's been checked:

- **Its author's own:** a quote of a status by the same actor is approved.
- **A local status:** the quote is approved through a `QuoteRequest`, above. A quote with only the older properties, from a
  server that can't ask, is approved if the status's policy would allow it automatically, waits for the author if they
  approve quotes by hand, and is rejected otherwise. Nothing is sent to its server either way.
- **Older properties:** a quote of another server's status with none of FEP-044f's properties, only the older ones, is
  approved, since its server can't ask.
- **`quoteAuthorization`:** otherwise, it's fetched, signed as the [instance actor](#instance-actor), if it's on the quoted
  author's host and port. It's an approval if it's a `QuoteAuthorization` with that `id`, attributed to the quoted
  author alone, whose `interactingObject` is the quote and whose `interactionTarget` is the quoted status. Anything else
  leaves the quote pending, and it isn't shown. A server error or timeout is tried again later.

The quoted status is fetched if it isn't stored, signed as the instance actor, and stored if it's public or unlisted and
attributed to one actor on its own host and port. A status that's only stored because something quotes it doesn't have
what it quotes fetched in turn. Both fetches take [turns](#forwarded-activities) with the other fetches made on another
server's word. A quote that arrives before what it quotes is linked when that's stored.

An `Update` of a stored `Note` applies what it quotes, its `quoteAuthorization`, and its `interactionPolicy`, whatever its
`updated` says, since an approval is checked with the server that gave it. A changed approval is checked again, and a quote
that's gone from the `Note` is removed. An `Update` can't change whether a quote of a local status is approved.

A `Delete` of a `QuoteAuthorization` revokes the quotes it approved, if its `actor` is the quoted author. One that
arrives first is remembered for 34 days, like a status's, and a quote that names it then isn't approved.

#### Differences from FEP-044f and Mastodon

- The older properties are only sent once a quote is approved. Mastodon sends `_misskey_quote` and `quoteUri` while it's
  pending too, and doesn't send `quoteUrl` or the `Link` tag.
- A quote with only the older properties is shown, where FEP-044f has it treated as unapproved, and a status that doesn't
  say who can quote it can be quoted.
- When the quoted author's server revokes the approval of a local quote, the quote's `Update` goes to its audience, rather
  than a forwarded `Delete`, which FEP-044f asks for.
- Approvals aren't checked again later, so a revocation that isn't sent here isn't seen.
- A local user's block revokes the blocked actor's quotes of their statuses. Mastodon leaves them approved.
- A remote status's `manualApproval` is only shown to clients.
- A quote that was rejected or revoked can be asked for again, under a new request `id`. FEP-044f doesn't say whether
  it can.
- Mastodon only takes an `Accept` of a quote that's pending, so when a local user approves a Mastodon user's quote that
  they rejected, it's only shown here.
- A local user can change or remove what a status quotes by editing it, which Mastodon doesn't allow. Nothing withdraws
  a `QuoteRequest` that was waiting for the earlier quote, since FEP-044f has no way to, so its server can still show it
  to the quoted author until they answer.
- Servers that keep the quote a `Note` was created with, such as Pleroma, Akkoma, Iceshrimp.NET, and Misskey, go on
  showing the earlier quote after an edit changes or removes it. Mastodon applies the change, since the `Update` has a
  later `updated`.

### Polls

Polls are `Question` objects, as on Mastodon. A local status with a poll is a `Question` rather than a `Note`,
everywhere a `Note` is sent or served. Its other properties are a `Note`'s, and it adds:

- `oneOf`, its options, or `anyOf` when more than one can be chosen. Each option is an anonymous `Note` with the option
  in `name`, and its votes in `replies.totalItems`.
- `endTime`, when voting closes. `closed` is added once it has, with the same time.
- `votersCount`, how many actors have voted, as Mastodon has it.

```json
{
  "@context": ["https://www.w3.org/ns/activitystreams", {"toot": "http://joinmastodon.org/ns#",
    "votersCount": "toot:votersCount"}],
  "id": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000",
  "type": "Question",
  "attributedTo": "https://elysium.example/users/alice",
  "content": "<p>Tea or coffee?</p>",
  "endTime": "2026-01-02T00:00:00Z",
  "votersCount": 3,
  "oneOf": [
    {"type": "Note", "name": "Tea", "replies": {"type": "Collection", "totalItems": 2}},
    {"type": "Note", "name": "Coffee", "replies": {"type": "Collection", "totalItems": 1}}
  ]
}
```

A local poll has 2 to 4 options, of up to 50 characters, and is open for 5 minutes to a
month. Counts are always sent, even for a poll whose totals are hidden from local users until it ends.

#### Voting in a local poll

A vote is a `Create` of a `Note` whose `name` is the option chosen, exactly, and whose `inReplyTo` is the poll, with no
`content`, as Mastodon sends it:

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://example.com/users/bob#votes/1/activity",
  "type": "Create",
  "actor": "https://example.com/users/bob",
  "to": ["https://elysium.example/users/alice"],
  "object": {
    "id": "https://example.com/users/bob#votes/1",
    "type": "Note",
    "attributedTo": "https://example.com/users/bob",
    "to": ["https://elysium.example/users/alice"],
    "name": "Tea",
    "inReplyTo": "https://elysium.example/users/alice/statuses/019a0000-0000-7000-8000-000000000000"
  }
}
```

A vote has [the same checks as any `Create`](#receiving-statuses): the `Note` has to be attributed to the `actor` alone,
with an `id` on the same host and port. It's counted if:

- The voter is an actor that would be [served](#objects) the poll. A followers-only poll also takes votes from anyone on
  a server it was sent to, since that server can show it to accounts that don't follow its author.
- The poll is open.
- It's the voter's first for that option, or their first of all in a poll that allows one choice. Later votes, and a
  repeat of the same `id`, are ignored.

A vote that isn't counted is dropped, rather than stored as a reply, and nothing is sent back.

About 3 minutes after a vote, an `Update` of the `Question` with its new counts goes to everyone its
[`Create`](#statuses) went to, and to the servers of the actors that voted in it. Votes in those 3 minutes share one
`Update`. Another is sent when the poll ends, with `closed`. Neither changes `updated`, since the status wasn't
edited, and Mastodon reads them as new counts.

Each has its own `id`, starting with the status's ID and `#updates/`, as an edit's does.

#### Votes from here

A local user's vote in a poll from another server is sent to the poll's author only, at their `inbox`, in the same shape
as above: one `Create` for each option chosen, with IDs of the form
`https://elysium.example/users/alice#votes/{id}/activity` and `https://elysium.example/users/alice#votes/{id}`, which can't
be fetched. A user can vote once, as on Mastodon.

#### Receiving polls

A `Question` is stored as a status with a poll, everywhere a `Note` is: from a `Create` or an `Update`, a boost, a
quote, or backfill, with the same checks.

- **Options** are read from `oneOf`, or from `anyOf` when that has any, which makes it multiple choice. Each needs a
  `name`, or a `nameMap`, and options without one are left out. Up to 32 are kept, of up to 1000 characters each, and
  the rest are cut off. It's stored as a plain status if no option is left.
- **Votes** are each option's `replies.totalItems`, and `votersCount` is read too. Counts are what its server last sent,
  and a local vote adds to them until then.
- **Closing:** `endTime` is when it closes, `closed` as a time closes it then, and `closed: true` closes it now.

An `Update` of the `Question` replaces its counts, `endTime`, `closed`, and `votersCount` whatever its `updated` says, as
long as its options and whether it's multiple choice are the same. One that changes those is an edit, with the
[usual order](#receiving-updates), which drops the votes from here, as on Mastodon.

The `Question` is also fetched again, signed as the [instance actor](#instance-actor), when it ends, and when a local
user views it more than 5 minutes after it was last fetched, unless it had ended by then. What's fetched has to have
the same `id`, attributed to the status's author.

### Blocks

When a local user blocks an actor on another server, a `Block` signed as the user is sent to that actor's own `inbox`, never
a shared one, and addressed only to them. Its `id` is `{actor-uri}#blocks/{uuid}`, which is new each time. Admins can
[turn this off](docs/configuration.md#federation-settings) with `elysium.federation.send-blocks`.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#blocks/5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f",
  "type": "Block",
  "actor": "https://elysium.example/users/alice",
  "object": "https://remote.example/users/bob",
  "to": ["https://remote.example/users/bob"]
}
```

Whether or not the `Block` is sent, the follows between them end, as on Mastodon:

- The user's follow of the actor, or request to follow, is withdrawn with an `Undo` of the `Follow`, the same as
  [unfollowing](#following-other-actors).
- The actor's follow of the user gets a `Reject` of its `Follow`, accepted or not, shaped like the one in
  [follows](#follows).
- A later `Follow` from the blocked actor is answered with a `Reject` and not stored, so it can be sent again once the
  block is lifted.

A user can also block a whole server for themselves. That isn't sent anywhere, but each of their followers on that server
gets a `Reject`, and that server's `Follow`s of them are refused the same way.

Unblocking cancels the `Block` if it hasn't been sent, and sends an `Undo` either way, with the `id` `{block-id}/undo` and the
`Block` embedded, after any request with the `Block` to the same server has ended. Follows don't come back.

A user can set a block to expire. The `Block` doesn't say so, and the same `Undo` is sent within about a minute of when it
expires. Changing when a block ends sends nothing.

#### Receiving blocks

A `Block` from another server is stored if its `object` is a local user, and its actor's follow of the user is removed
without an answer. The user's follow of the actor, or request to follow, is withdrawn with an `Undo`. While it stands,
the user can't follow the actor.

An `Undo` lifts it if its `object` names the `Block` by `id`, embeds it, or embeds a `Block` with no `id` whose `object`
is the user. Only the actor that sent the `Block` can undo it, and activities are ordered by when they arrived here, as
for [likes](#likes).

#### Effects while a block stands

- **Deliveries:** while either blocks the other, nothing new by the user goes straight to the actor's inbox. A status's
  `Create` and `Update`s leave out a blocked actor it mentions or replies to. Its `Delete` doesn't, since the actor can
  have it from before.
- **What the actor sends:** a user who blocks an actor or its server isn't a recipient of anything that actor sends.
- **Fetches:** a signed fetch of the user's `Note` by an actor the user blocks, or by any actor on a server they block,
  gets a `404`.

A blocked actor's server can still get the user's public statuses through a shared inbox, for its other users who follow
them. Unless [signed fetches are required](#authorized-fetch), anyone can fetch public statuses without a signature.

### Reports

A local user can ask for their report of an account on another server to be sent there. It's sent as a `Flag` signed as the
[instance actor](#instance-actor), so that it doesn't say who reported it, to the account's own `inbox`. Its `object` is the
account followed by those of its statuses that the report includes, and its `content` is the reporter's comment, as plain
text, empty for none. As with Mastodon, it doesn't say which of this server's rules the report cites. Its `id` is
`{base-url}/reports/{uuid}`, which can't be fetched.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/reports/0193a4b2-7c1d-7e2f-9a3b-4c5d6e7f8091",
  "type": "Flag",
  "actor": "https://elysium.example/actor",
  "content": "Spam, please look",
  "object": ["https://remote.example/users/bob", "https://remote.example/users/bob/statuses/1"],
  "to": ["https://remote.example/users/bob"]
}
```

A `Flag` from another server is passed to this server's admins if its `object`, which can be one URI or an array of
them, or of objects with an `id`, names a local account or a local status. Only the first 110 are read. A status names
its author, so a `Flag` of statuses alone is a report of whoever wrote them, and a `Flag` naming several accounts here
makes a report of each, with only that account's statuses. Anything else it names is ignored, and nothing is fetched
for it except its `actor`, which can be any actor, such as an instance actor or a user.

Its `content` or `contentMap` is read as plain text, and cut to 1000 characters. A `Flag` that's sent again with the
same `id` is ignored. Nothing is sent back, and this server never says whether admins acted on it.

### Differences from Mastodon

- A report is only sent to the reported account's server, and never to the servers of other statuses it's about, as
  Mastodon's `forward_to_domains` does.
- Reports from a server aren't refused unless it's suspended: there's no `reject_reports` for a limited one.
- An `Update` from another server doesn't change who its status mentions, so an edit can't show a followers-only or
  direct status to more local users.
- A reply's `inReplyTo` is left out if its parent can't be shown, so it doesn't look like a reply.
- A followers-only status can't be fetched by an actor that started following after it was posted and wasn't sent it,
  though Mastodon would serve it to any current follower.
- A local user's boost of a status that's removed with its author's account, or with a blocked domain's statuses, goes
  without an `Undo`.
- Fetches need a signature [by default](#authorized-fetch), while Mastodon's `AUTHORIZED_FETCH` is off by default. If
  an admin turns that off, only fetches of `Note`s, `featured` collections, and quote approvals check one, and any signature on other fetches is ignored.
- Backfill only reads the first page of an outbox, and only its `Create`s.
- A `featured` collection lists followers-only pins only to a signer that could fetch them as `Note`s, and embeds them.
  Mastodon lists them by ID to any follower's signed fetch.
- Mastodon doesn't send `source`. A status written in Markdown here has one, as on Misskey and Pleroma, and its
  `content` uses the same tags as any other.
- Mastodon has no [local-only statuses](#local-only-statuses). They work like glitch-soc's, which aren't sent to other
  servers either.
- Once `elysium.federation.send-blocks` is turned off, lifting a block that was sent before then sends no `Undo`, so the
  other server keeps it.
- A local account that has [moved](#moving-accounts) keeps working, where Mastodon's can only be deleted or redirected
  back. Following a local account that approves followers by hand still waits for its approval when the follow is moved
  there, where Mastodon skips that for its own accounts.
- A `Move` from the new account, FEP-7628's pull mode, is ignored, as on Mastodon.

### Moving accounts

This follows FEP-7628's push mode, as Mastodon does: the account that moved sends the `Move`, and its followers' servers
move their followers. Only followers move. Posts and the accounts the user follows stay where they were.

**Receiving a `Move`:** its `object`, an ID or an object with one, has to be its `actor`, and its `target` an HTTPS URL of
another actor. Anything else is ignored, as Mastodon ignores it. Then:

- It's only acted on if a local user follows, blocks, or mutes the actor. Otherwise only the actor's document is fetched
  again, 5 minutes later, as for an [`Update`](#profiles-from-other-servers).
- The `target`'s document is fetched again, signed by the instance actor, and has to list the actor in `alsoKnownAs`, and
  not have a `movedTo` of its own. So the new account has to list the old one before the `Move` is sent. The old
  account's own `movedTo` isn't needed, since servers cache actor documents: the account is shown as moved from then on,
  and its document is fetched again 5 minutes later.
- A `Move` that fails those checks is dropped. Only one `Move` from an account is acted on each 7 days, as on Mastodon, and
  a repeat of the same `id` does nothing.
- Each local user who follows the old account is sent to follow the new one, with a new
  [`Follow`](#following-other-actors), and an `Undo` of their `Follow` of the old account is sent straight away. A user the
  new account blocks keeps following the old one. A user the new account's server hasn't accepted yet waits, as any
  follow does.
- Local users who block the old account, and don't follow the new one, block it too, and a [`Block`](#blocks) is sent. The new
  block expires when the old one does. Mutes are copied the same way, and aren't sent.

A `target` on this server is checked the same way, against the aliases its user has added. Local users who followed the
old account then follow it straight away, even if its user approves followers by hand, as on Mastodon.

**Moving to a local account:** the user adds their old account as an alias first, which sends an `Update` of their actor
with it in `alsoKnownAs`, and the old account's server then sends its `Move`.

**Moving a local account to another:**

- Its document has `movedTo`, the new account's URI, and its followers' servers get an `Update` of the actor with the ID
  `{actor-uri}#moved/{milliseconds}`, then a `Move`, both signed by the actor and delivered to the same inboxes as other
  activities to its followers.
- Local followers are moved as for a `Move` that's received, without anything being sent for them.
- The new account is fetched again just before, and has to list the old one in `alsoKnownAs`, and not have moved itself.
  An account can only move once each 30 days.

```json
{
  "@context": "https://www.w3.org/ns/activitystreams",
  "id": "https://elysium.example/users/alice#moves/1763380800000",
  "type": "Move",
  "actor": "https://elysium.example/users/alice",
  "object": "https://elysium.example/users/alice",
  "target": "https://remote.example/users/alice",
  "to": ["https://elysium.example/users/alice/followers"]
}
```

A local account that has moved keeps working: it can still post, follow, and receive activities. FEP-7628 asks for
`copiedTo` instead of `movedTo` in that case, but Mastodon, GoToSocial, and Misskey only read `movedTo`, so that's what's
sent, and other servers may treat the account as inactive. The user can stop it being shown as moved, which sends an
`Update` without `movedTo`. Followers who were moved stay with the new account.

### Suspended and deleted accounts

Admins can [suspend or delete an account](docs/accounts.md#suspending-and-deleting-accounts). Other servers get these answers
for a local account:

| Request                 | Suspended                                       | Deleted                                         |
|-------------------------|-------------------------------------------------|-------------------------------------------------|
| Actor document          | `200`, with `suspended: true` and the same key  | `410`, with a `Tombstone` (`formerType: Person`) |
| `Note`                  | `403`                                           | `410`, with a `Tombstone` (`formerType: Note`)  |
| Followers and following | `403`                                           | `410`                                           |
| WebFinger               | `200`                                           | `410`                                           |
| Personal inbox          | As usual                                        | `410`                                           |
| Profile and status page | `404`                                           | `404`                                           |

`suspended` is `toot:suspended` (`http://joinmastodon.org/ns#suspended`), and the `@context` only defines it on a document
that has it. A suspension isn't a `404` or `410`, so that other servers don't take it as the actor or its statuses being gone
for good. A deleted account's `Note`s all get the same answer, whatever their ID, so this doesn't say which ones existed.

A suspended account's actor document has no profile: no `name`, `summary`, `icon`, `image`, `attachment`, or `updated`.

#### Suspending a local account

Its followers' servers get an `Update` of the actor with `suspended: true`, and an `Update` without it if the suspension
ends, each signed by the actor, with its own ID. They aren't ordered, so if a server is down through a quick suspension
and its end, the older `Update` can arrive last. That server then has it wrong until it next refreshes the actor.

- Followers are kept. A `Follow` of a suspended account gets no answer, and an `Undo` of one works as usual.
- A status's `Create` or `Update` still queued is dropped, and isn't sent if the suspension ends.
- Other activities still queued, such as a status's `Delete` or a follow's `Accept`, wait and are sent within 10 minutes
  of the suspension ending, unless that takes more than 33 days.

#### Deleting a local account

Its followers' servers get a `Delete` signed by the actor, whose `object` is the actor's URI, with the ID
`{actor-uri}#delete`. No `Delete` is sent for each status. The actor document answers `410` straight away, so a server
has to verify the `Delete` with a key it already has. Deliveries can be retried for up to 34 days.

Who's told comes from who follows the account then, so a server whose followers have all left keeps its copy. Each
account on another server that it follows, or has asked to follow, also gets an `Undo` of the `Follow`, the same as for
[unfollowing](#following-other-actors).

#### Suspending a remote actor

Only an actor that's already stored can be suspended. Its own server isn't told.

- A delivery signed with its key gets a `403`, and its activities are refused, including any still queued. The exception
  is its own `Delete` of itself, which is [checked with its server](#checks-with-the-objects-server).
- Its document isn't fetched or refreshed.
- Its follows are removed, and aren't restored if the suspension ends, so it would have to follow again.
- Nothing more is sent to its personal inbox, but a shared inbox still gets activities for other followers.
- Its stored statuses stop being shown, and come back if the suspension ends.

#### Deleting a remote actor

This happens when its server [sends a `Delete`](#receiving-deletes) of it, and is treated like a suspension that can't
end, except that its statuses are removed too.

### Domain blocks

Admins can [block a domain](docs/accounts.md#domain-blocks), which also covers its subdomains and every port. Domains
are compared in lowercase ASCII, without a trailing dot. There are three kinds of block:

| Block      | Mastodon's name | Effect                                                                               |
|------------|-----------------|--------------------------------------------------------------------------------------|
| Suspension | `suspend`       | Stops federation, and removes data, as [Suspended servers](#suspended-servers) describes |
| Limit      | `silence`       | [Keeps the server's actors](#limited-servers) out of public timelines and trends     |
| No action  | `noop`          | Federates as usual, apart from [rejected media](#rejected-media)                     |

A block also covers a stored actor whose [verified address](#webfinger) is on the blocked domain, whatever server hosts
it, as Mastodon's blocks cover the domain in an account's `acct`.

These are an admin's blocks. A user's own block of a server [isn't federated](#blocks), apart from the `Reject`s it sends.

#### Limited servers

A limited server federates as usual, and nothing is removed. Its actors' `Follow`s of local users
[wait for approval](#follows), and their statuses are left out of public timelines and trends here, but they're
delivered, accepted, and served as before.

An admin can also limit a single actor, local or remote, with the same effects. Limits aren't sent to other servers.

#### Rejected media

If a server's media is rejected, its actors' attachments aren't downloaded, and are shown as links to their server,
whatever the file's host is. Its custom emoji aren't downloaded either. A suspension rejects media too.

An admin can also reject the media of one account on another server. That doesn't cover emoji, since they belong to the
server.

#### Suspended servers

- **Inbound:** A delivery signed with a key on a blocked domain gets a `403`, before any key is fetched, so it doesn't use up
  any limits. This also applies to keys this server has already cached. A signature that's malformed or out of date still
  gets its usual `400` or `401`, because those are checked first. Activities that were already queued are dropped without
  being processed.
- **Fetching:** Keys, actors, and boosted statuses are never fetched from a blocked domain, and a boost by one of its
  actors isn't stored.
- **Delivery:** Nothing is sent to an inbox on a blocked domain. Deliveries that were already queued finish without being
  sent, and that doesn't count as the server failing.
- **Existing data:** Follows to and from its actors are removed, and so are their likes, reactions, boosts, and statuses,
  boosts of their statuses, its custom emoji, and reports by or about them. Its actors are kept.
- **Removing a block:** Nothing that was removed comes back. A follower has to ask again, and what was dropped while it was
  blocked isn't delivered. Following again counts as a new follow, and that server isn't sent a `Delete` for a followers-only
  status it was sent before the block, so it keeps any copy it has.

For a stored actor that's only covered because its [verified address](#webfinger) is on the suspended domain:

- Its activities and signed fetches are refused, and its data is removed as for the blocked domain's own actors.
- Nothing new is sent to an inbox that only such actors use. Deliveries already queued to its inbox are still sent.
- It isn't fetched again while the block lasts, so that its server can't drop the address to get out from under the
  block.
- An actor that isn't stored yet is only checked by its host, and an address on a blocked domain isn't verified.

A suspension doesn't:

- stop a server's users from reading this server's public pages, or its documents unless
  [signed fetches are required](#authorized-fetch)
- recall a delivery that's already being sent
- apply to a server that moves to an unrelated domain, or that's reached by its IP address, since a domain block only
  covers names

#### Allowlist mode

An admin can also turn on [allowlist mode](docs/accounts.md#allowlist-mode), as Mastodon's limited federation mode does.
While it's on, every server that no allow covers is treated as [suspended](#suspended-servers), and
[signed fetches are required](#authorized-fetch).

- Allows cover subdomains and every port, as blocks do. A server reached by its IP address can't be allowed.
- Allowed servers' attachments and emoji are still downloaded from other hosts, and pages that profiles link to are still
  fetched to verify them, unless the host is suspended.
- Turning the mode on, or removing an allow while it's on, removes existing data as a new suspension does.

#### Finding out about a suspension

Admins can [publish the list of suspended and limited domains](docs/accounts.md#domain-blocks). Anyone can check whether a domain
is suspended even when the list is hidden. The `403` comes before the signature is checked, so a request naming a key
on that domain gets one regardless of where it came from. Mastodon and GoToSocial answer the same way.

### HTTP Signatures

The server supports two signature formats:

- [draft-cavage-http-signatures-12](https://datatracker.ietf.org/doc/html/draft-cavage-http-signatures-12)
- [RFC 9421](https://www.rfc-editor.org/rfc/rfc9421) HTTP Message Signatures, including ones made with Ed25519 or with
  post-quantum ML-DSA-44, as [httpsig-pq v1.0.1](https://c2sp.org/httpsig-pq@v1.0.1) defines it

Inboxes require signatures. Fetches of `Note`s check one if it's sent, and fetches of most documents
[require one](#authorized-fetch) unless an admin turns that off.

This server signs:

- its fetches of keys, actors, collections, activities, statuses, and quote approvals
- its deliveries of the activities that [Activity support](#activity-support) lists as sent

It doesn't sign its WebFinger lookups, its downloads of attachments, profile images, and custom emoji, or its
[checks of profile links](#profile-link-checks).

- **Signing:** Requests are signed with draft-cavage first, as Mastodon does. If the answer is a `400`, `401`, or
  `403`, the same request is sent once more, signed with RFC 9421 instead. Which format a server accepted isn't
  remembered, so every request starts with draft-cavage.
  - draft-cavage signatures use `rsa-sha256`, and cover `(request-target)`, `host`, and `date`. Requests with a method
    other than `GET` or `HEAD`, or with a body, also cover `digest`, sent as a SHA-256 `Digest` header.
  - RFC 9421 signatures are labeled `sig1`, use `rsa-v1_5-sha256`, and cover `@method` and `@target-uri`, with
    `created`, `keyid`, and `alg` parameters, and no `expires`. Requests that need a `digest` above cover
    `content-digest` instead, sent as a SHA-256 `Content-Digest` header. No `Date` header is sent.
- **Verifying.** Elysium reads requests with both `Signature-Input` and `Signature` as RFC 9421 and requests with only
  `Signature` as draft-cavage.
  - draft-cavage signatures have to cover `(request-target)`, `host`, and either `date` or `(created)`, plus `digest`
    in the same cases as above. Both `rsa-sha256` and `hs2019` are verified as RSA with SHA-256, whatever the key, so
    draft-cavage signatures can't use Ed25519 or ML-DSA-44 keys. Only `hs2019` supports `(created)`.
  - RFC 9421 signatures must cover `@method` and either `@target-uri` or `@authority` with `@request-target` or both
    `@path` and `@query`. They must cover `content-digest` under the same conditions as `digest` above and include
    `created` and `keyid`. If present, `alg` must be `rsa-v1_5-sha256`, `ed25519`, or `ml-dsa-44`.

    The key's type decides the algorithm, and `alg` has to agree with it. Without `alg`, an RSA key is checked as
    `rsa-v1_5-sha256`. RSA keys come from the actor's `publicKey`. Ed25519 and ML-DSA-44 keys come from `Multikey`s in
    its `assertionMethod`, read as they are for [integrity proofs](#integrity-proofs), so the `keyid` is the key's `id`,
    such as `{actor-uri}#mldsa44-key`. An ML-DSA-44 signature is pure ML-DSA with an empty context, and the `Signature`
    field holds its raw 2420 bytes.

    Every `sha-256` or `sha-512` value in `Content-Digest` must match. Elysium rejects components with parameters such
    as `;sf` or `;req`, as well as `@query-param` and `@status`.

    If a request has several signatures, the first one, in `Signature-Input` order, that meets all of this is checked,
    and the others are ignored.
  - In both formats, `host` and `@authority` are always this server's own name, whatever the `Host` header says.
    Signatures last 5 minutes unless they say otherwise, and at most 12 hours, with up to 1 hour of clock difference
    allowed.
- **Fetching keys:** Fetches are signed as the [instance actor](#instance-actor), and so are deliveries of `Flag`.

### Integrity proofs

Every activity this server sends has an integrity proof, as
[FEP-8b32](https://codeberg.org/fediverse/fep/src/branch/main/fep/8b32/fep-8b32.md) describes. A server that's sent an
activity by someone else can check it with the proof, without fetching it.

The proof is made with the `eddsa-jcs-2022` cryptosuite and the sender's Ed25519 key from
[`assertionMethod`](#actor-keys). Activities with no user behind them, such as forwarded reports, are signed by the
[instance actor](#instance-actor).

A server can also be [set](docs/configuration.md#ml-dsa-proofs) to add a second proof, made with the `mldsa44-jcs-2024`
cryptosuite and the sender's ML-DSA-44 key, which its actor documents then list. That's off by default.

- `https://w3id.org/security/data-integrity/v2` is added at the end of the activity's `@context`. It's protected, so it
  comes after the terms the activity defines.
- The proof's `@context` is the same as the activity's, `proofPurpose` is `assertionMethod`, `verificationMethod` is
  `{actor-uri}#ed25519-key`, and `created` is in whole seconds.
- Most activity IDs are fragments of the object's URI, such as `{status-uri}#create`, and FEP-8b32 says objects with
  fragment IDs shouldn't have proofs. These get one anyway, because each is sent as a document of its own. Fedify (and
  so Hollo), tootik, and Streams also sign activities with fragment IDs, such as `#create`, `#delete`, and `#update`.
- With the second proof, `proof` is an array, as a Data Integrity proof set: the Ed25519 proof first, then the ML-DSA-44
  one, with `verificationMethod` `{actor-uri}#mldsa44-key` and a base64url (`u`) `proofValue`. Each proof covers the
  activity without `proof`, so either can be checked alone.
- Objects that are fetched, such as `Note`s and actor documents, don't have proofs, and neither do the objects embedded in
  an activity, which the activity's proof covers.

```json
"proof": {
  "type": "DataIntegrityProof",
  "cryptosuite": "eddsa-jcs-2022",
  "created": "2026-11-21T17:31:01Z",
  "verificationMethod": "https://elysium.example/users/alice#ed25519-key",
  "proofPurpose": "assertionMethod",
  "@context": ["https://www.w3.org/ns/activitystreams", "https://w3id.org/security/data-integrity/v2"],
  "proofValue": "z63Fp59nkR9M2PdEpNKz..."
}
```

#### Proofs on activities that arrive

Elysium verifies integrity proofs on [forwarded activities](#forwarded-activities). For a direct delivery from the
`actor`, the HTTP signature decides whether Elysium accepts it. If a proof fails any of the following checks, Elysium
fetches the activity from the origin.

- `type` is `DataIntegrityProof`, `cryptosuite` is `eddsa-jcs-2022` or `mldsa44-jcs-2024`, and `proofPurpose` is
  `assertionMethod`.
- `proofValue` is base58btc (`z`) for `eddsa-jcs-2022`, and base64url without padding (`u`) for `mldsa44-jcs-2024`.
- `verificationMethod` is a `Multikey` in the `assertionMethod` of the `actor`'s document, as FEP-521a describes, with
  the `actor` as its `controller`.
  - It's an Ed25519 key for `eddsa-jcs-2022`, and an ML-DSA-44 key in base64url for `mldsa44-jcs-2024`.
  - It's looked up as an HTTP signature's key is, so it has to be on the `actor`'s host, and the key has to be in the
    document, rather than only its ID.
  - A key that's only in `assertionMethod` isn't accepted for draft-cavage signatures, and a key in `publicKey` isn't
    accepted for proofs.
- `created` is there, no more than an hour ahead of this server's clock, and less than about 34 days old, since a repeat
  of an older activity, such as a deleted post's `Create`, might no longer be recognized. `expires`, if it's there, is no
  more than an hour behind the clock.
- If the proof has a `@context`, the activity's `@context` starts with the same entries. A `mldsa44-jcs-2024` proof
  without one is checked with the activity's, as the Data Integrity spec says.
- The signature matches the activity, without its `proof`, and without any `signature`, which FEP-8b32 has made after the
  proof.

Fetching the key counts against the sending address's [limit on key fetches](#inbox-limits), as an HTTP signature's key
does. If `proof` is an array, only the first two proofs with a `verificationMethod` on the `actor`'s host are checked,
since FEP-8b32 says an object shouldn't have more than one.

### Linked Data Signatures

Elysium neither adds nor verifies Linked Data Signatures and has no plans to support them. For relays, use an
[integrity proof](#integrity-proofs). Elysium fetches [forwarded activities](#forwarded-activities) from their origin
when it cannot verify a proof.

### Authorized fetch

Signed fetches are required by default, as they are on Mastodon when `AUTHORIZED_FETCH` is on. An admin can
[turn this off](docs/configuration.md#authorized-fetch), except in [allowlist mode](#allowlist-mode), where it's always
on.

When it's on, a `GET` or `HEAD` of these needs a signature, in either [format](#http-signatures):

- A user's actor document, and their `followers`, `following`, `outbox`, `featured`, and `featuredTags` collections and
  their pages.
- `Note`s and their `Tombstone`s, a `Note`'s `likes`, `shares`, and [thread](#threads), and `QuoteAuthorization`s.

An unsigned request for a user’s actor document gets a shorter document so peers can fetch its signing keys. It
includes only `@context`, `id`, `type`, `preferredUsername`, `webfinger`, `inbox`, `outbox`, `followers`, `following`, `endpoints`,
`publicKey`, and `assertionMethod`, plus `suspended` for a suspended user.

Requests with an invalid or unverifiable signature get the same document. Requests signed by a suspended or deleted
actor, or a key on a blocked domain, get `403`. Other requests for a deleted user get its `Tombstone`.

The [instance actor](#instance-actor) and its outbox, custom emoji, WebFinger, NodeInfo, and web pages, including those at
the same URLs as the documents above, never need a signature.

| Status | Meaning                                                                                                      |
|--------|--------------------------------------------------------------------------------------------------------------|
| `400`  | The signature header can't be read                                                                           |
| `401`  | There's no signature in a supported format, or it isn't valid                                                |
| `403`  | The signature's key is on a [blocked domain](#domain-blocks), or the signer is suspended or deleted          |
| `429`  | This address has caused too many key fetches, and `Retry-After` says when to try again                       |
| `503`  | The signer's key can't be fetched right now                                                                  |

An actor document only answers with the `403`.

These are checked before the document is looked up, so a refusal doesn't say whether it exists. Key fetches count toward
the same [limits](#inbox-limits) as for inboxes.

Any other valid signature is accepted, including an instance actor's, or one from an actor this server hasn't seen
before. It gets what an unsigned request gets when this is off, apart from followers-only and direct
[`Note`s](#objects), and followers-only [pins](#pinned-statuses).

Answers from these URLs vary by `Signature` whether or not this is on. When it's on, a signed answer has
`Cache-Control: no-store, private`. Browsers can't send a `Signature` header to these URLs from another origin, so what
other sites can read through CORS is the unsigned answer: a `401`, or the shorter actor document.

## WebFinger

`/.well-known/webfinger` accepts `acct:{username}@{domain}` and actor URLs as the `resource`, including
`acct:instance.actor@{domain}` and `/actor` for the instance actor, whose profile page link is the front page. Responses
are served as `application/jrd+json` or `application/json`, include a `self` link to the actor document and a
`http://webfinger.net/rel/profile-page` link to the user's profile page, and can be read from any origin through CORS.

An instance can use a separate account domain, as Mastodon does with `LOCAL_DOMAIN`. For example, the actor at
`https://elysium.social.example/users/alice` may use the address `alice@social.example`. The account domain must
redirect `/.well-known/webfinger` to Elysium. See [Account domain](docs/configuration.md#account-domain) for setup.

Elysium answers for `acct:` addresses on both domains and always puts the account domain in `subject`. Looking up
`acct:alice@elysium.social.example` returns `acct:alice@social.example`, which a peer can confirm through WebFinger on
`social.example`. Mention `name` values and displayed account addresses also use the account domain.

Local users and the instance actor publish their canonical address as `webfinger`, a `username@domain` string, with
the `https://purl.archive.org/socialweb/webfinger` context. The address uses the account domain and its WebFinger
`self` link gives the exact actor `id`.

Elysium accepts `webfinger` from a remote actor document fetched from its `id`, as either `username@domain` or
`acct:username@domain`. It uses the address when WebFinger returns an ActivityPub `self` link whose URL matches
the actor `id` verbatim. WebFinger requests are unsigned and follow up to three HTTPS redirects. Without a verified
address, Elysium uses the actor's `preferredUsername` and host for its displayed address.

A timeout, `408`, `429`, or `5xx` doesn't remove an address that was verified before. If nothing was verified yet and
the actor has no `preferredUsername`, the actor is tried again later. Nothing is sent to a
[blocked domain](#domain-blocks), including by redirect. When an address is verified for another actor, the previous
actor loses it.

For users, WebFinger includes two remote-follow templates, as in Mastodon. The
`http://ostatus.org/schema/1.0/subscribe` template is `{base-url}/authorize_interaction?uri={uri}`. The
[FEP-3b86](https://codeberg.org/fediverse/fep/src/branch/main/fep/3b86/fep-3b86.md) `https://w3id.org/fep/3b86/Follow`
template is `{base-url}/authorize_interaction?uri={object}`. The instance actor omits both.

The page accepts an account address with or without `acct:`, or an HTTPS actor URL. After signing in, the visitor can
follow the account. Status URLs are rejected.

### Remote follow from profile pages

A visitor can enter their own `username@domain` on a user's profile page to follow from their own server. This server
makes the same unsigned WebFinger request as [for following](#following-other-actors), and reads the template of the
first `https://w3id.org/fep/3b86/Follow` link, or else of the first `http://ostatus.org/schema/1.0/subscribe` link. It
fills `{object}` or `{uri}` with the user's actor URI, percent-encoded, and sends the visitor's browser there. The
visitor's server is then expected to send the `Follow`.

A template that doesn't give an `https` URL with a host is ignored. Servers whose domain is suspended aren't asked.

## NodeInfo

`/.well-known/nodeinfo` links to `/nodeinfo/2.1` and `/nodeinfo/2.0`. Each document is also at Pleroma's path, with a
`.json` suffix, which Pleroma frontends such as akkoma-fe read. All five URLs allow CORS from any origin. The documents
have the same fields except for the software repository, which only 2.1 includes. Both report `activitypub` as the
protocol.

Usage statistics include the total local user count and `localPosts`, which includes replies and excludes direct
messages. Elysium omits `localComments`. `activeMonth` and `activeHalfyear` count local users active through an app or
login session in the last 30 and 180 days. The counts can be up to an hour old and are omitted when
`elysium.usage.publish` is off.

`openRegistrations` is `true` when anyone can request an account, including when approval is required.

`metadata.nodeName` is the server's name or, without one, its domain. `metadata.nodeDescription` is a plain-text excerpt
of the server's description, up to 200 characters including an ellipsis when shortened, or empty if no description is
set.

`metadata.features` advertises features for clients that check before offering them:

- Pleroma’s `pleroma_emoji_reactions` and `custom_emoji_reactions`, for [emoji reactions](#emoji-reactions)
- `polls`, `editing`, `quote_posting`, `pleroma:bookmark_folders`, and `pleroma:block_expiration`
- Akkoma's `bubble_timeline`, while `localBubbleInstances` isn't empty

The rest of `metadata` is Pleroma's, for Pleroma frontends such as akkoma-fe, which doesn't start without it:

- `uploadLimits` has the largest attachment as `general`, and the largest avatar, header, and background as `avatar`,
  `banner`, and `background`, in bytes.
- `pollLimits`, `fieldsLimits`, and `postFormats` are the limits and formats that the client API's instance endpoint
  gives.
- `publicTimelineVisibility` says the local, federated, and bubble timelines can be read without logging in, and
  `federatedTimelineAvailable` is `true`.
- `federation.enabled` is `true`, as in the client API's instance endpoint. Without it, pleroma-fe treats the server
  as not federating and hides the federated and bubble timelines.
- `accountActivationRequired` is `true` when anyone can sign up without an invite, since they confirm an email address,
  so the sign-up form asks for one.
- `mailerEnabled` is `true` when the server can send email, so that pleroma-fe offers to reset a forgotten password.
- `localBubbleInstances` has the domains of the servers that admins have chosen for the [bubble
  timeline](docs/accounts.md#bubble-timeline), without this server's own. Each is only that domain, not its subdomains.
- `staffAccounts` is empty, and `suggestions.enabled` is `false`.

## Additional documentation

- [README](README.md)
