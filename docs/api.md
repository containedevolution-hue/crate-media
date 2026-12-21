# Crate media API v1

Base: `https://your-server/api/v1`. JSON requests use `Content-Type: application/json`. Errors are JSON `{ "error": "message" }` with a non-success HTTP status. No CORS access is granted to arbitrary websites. A future standalone or Contained Evolution player must pair as a device and send `Authorization: Bearer <device token>`; Crate media does not use a Contained Evolution account.

## Pairing

Android QR payloads are local JSON with crate=1, server, access (media or owner) and ticket. Media uses the ordinary invitation below. An unlocked Windows owner creates a separate owner ticket at POST /admin/owner-invitation. POST /pairing/owner-request takes ticket and name, optionally with an existing media bearer credential for the same server. A one-time poll secret and request ID identify the claim. Only POST /admin/pending/{id}/approve-owner approves that request. After approval, POST /pairing/claim returns owner_code for the existing Sessions exchange and a media token only for a new device. Replacing, declining, claiming or expiring the ticket ends its use.

The owner creates a five-minute, single-use invitation from the local Server page. `POST /pairing/request` with `{ "code": "...", "name": "My phone" }` returns an `id`, a secret `poll` value, and `verification` text to compare with the computer. A pending request grants no library access.

After the owner approves it locally, `POST /pairing/claim` with `{ "id": "...", "poll": "..." }` returns `token` and `device_id` once. Until then it returns `{ "pending": true }`. The browser receives a Secure, HttpOnly, SameSite=Strict device cookie. Native clients protect their bearer token in device storage. The server stores a hash of active device tokens; the short-lived approved claim retains its token only until claim or expiration. Codes, claims and device access can expire or be revoked.

`GET /status` is public and returns the name and version. All library and playback endpoints below require a paired device or the locally unlocked owner.

## Library and playlists

| Request | Result |
|---|---|
| `GET /library` | `{ "items": [...] }`; metadata and technical stream information, never file paths |
| `GET /items/{id}` | One item |
| `PUT /items/{id}` | Edit title, description, series/season/episode or artist/album/track |
| `DELETE /items/{id}` | Remove the index entry only; a later scan can re-add a file still present |
| `GET /items/{id}/artwork` | Image bytes |
| `PUT /items/{id}/artwork` | Raw JPEG, PNG or WebP bytes, at most 8 MB |
| `GET /playlists` | Array of `{id,name,items:[opaque item IDs]}` |
| `POST /playlists` | Create/update `{id?,name,items}`; music IDs only |
| `DELETE /playlists/{id}` | Delete playlist, preserve songs |

IDs are opaque. Clients must not construct IDs from paths. Missing drives mark items unavailable while retaining their metadata. Clients may edit library details and shared playlists; only the local owner can select or disconnect source folders.

## Playback

`POST /playback` accepts:

```json
{"item_id":"opaque ID","position":0,"native":false,"codecs":["h264","aac"],"quality":"auto","audio_index":null,"subtitle_index":null}
```

Report codecs the client can decode. `native` indicates native container support; it is not an authorization flag. Quality is `auto`, `original`, `1080p` or `720p`. Audio and subtitle indices come from the item's technical stream lists. The response includes `id`, `item`, `mode` (`direct`, `remux`, `convert`), `url`, `offset`, `position` and optional `subtitle_url`.

Request the returned relative URL with the device credential. Direct files support a single HTTP byte range, including suffix ranges. HLS playlists and parts use the same session and authorization; do not strip credentials from segment requests. The stream belongs to the device that opened it. Text subtitles are WebVTT; image subtitles require conversion into the picture.

For a direct file, seek to the desired media time. For a prepared stream, stop the old session and create a new one at the desired position. Display `offset + player position` on the full-title seek bar. Prepared streams use a rolling window rather than retaining a whole converted movie.

`PUT /progress` takes `{ "item_id": "...", "position": 123.4, "session_id": "..." }`. Send it about every ten seconds and on pause. Position is clamped to the title's duration. It keeps the session active while a player is paused. Progress is shared across the owner's devices.

`DELETE /playback/{id}` stops that device's session. Unused sessions expire after three minutes. Revoking a device stops its sessions; direct response bodies check revocation while sending. Already buffered bytes cannot be recalled. Only two simultaneous preparation jobs are allowed. Cache limits can also end prepared streams.

## Optional connected displays

A client such as Buddies can propose a paired Crate media source for a personal screen, virtual TV or speaker. This is a client design constraint. It introduces no new server route, account dependency, public casting service or broadcast permission.

Keep credentials and playback requests on the paired client. A virtual surface on that client displays the existing player. A different physical client must use its own authorization and playback session. Never embed credentials in an invitation or share the library, stream URL, files or progress with other viewers. Leave the server usable independently of any integration. Games use the authenticated file path and local player described below.

## Proposed program guide

A future optional network feed could list a publisher’s programs, schedules and authorized replay or offline options. Following a network would add a guide entry. Downloading an episode would be a separate choice. A public video link opens its provider and is not a downloadable source. Only offer files supplied with offline permission. Existing personal playback credentials never authorize venue broadcasting. This proposal adds no endpoint, third-party account requirement or automatic download.

## Local administration

Games use the ordinary authenticated original-file download endpoint. Games uploads accept only `.gb` and `.gbc` files from 336 through 16,000,000 bytes. ZIP expansion happens on the client with size and integrity checks; archive paths never become server destinations. Games are indexed with kind `games` and container `gb` or `gbc`. The audio/video playback-session endpoint rejects games. Emulation and per-device progress storage belong to the game player.

`/admin/*` is unavailable through the public HTTPS listener. On loopback it requires the private owner credential. Browser writes require the local Origin. The Start menu shortcut exchanges the locally stored key for an HttpOnly owner cookie; its URL fragment is immediately cleared from the page. Native players must not request or store the owner key.

Local administration covers status, directories, roots, scan, settings, invitations, pending approval and devices. These endpoints are for the included management interface, not remote player setup. A proxy forwarding localhost headers does not grant owner access.

## Phone copies and uploads

All these endpoints require normal device authentication. `GET /connection` returns `public_url` and private IPv4 interface `{name,address}` entries. A native client may route the same HTTPS hostname to one of these addresses while retaining normal certificate validation and Host/SNI. Never disable TLS verification. The local administration port is not a phone endpoint.

`GET /items/{id}/download` returns `{name,size,revision,url}` for the original file. Request `url` using one byte range and `If-Match: "revision"`. A changed source returns 412; discard that file's partial download and fetch fresh metadata. Downloads check device revocation while sending. Downloaded copies are outside server revocation control.

`POST /transfers/uploads` accepts `{request_id,name,kind,size,sha256}`. Kinds are `music`, `movies`, `tv`, `games`; supported extensions match the scanner. Each file is limited to 100 GB. `request_id` is a client-generated identifier, stable across retries. It returns `{id,offset,complete,item_id,name}`. A different explicit addition must get a different request ID, even if the name matches.

`GET /transfers/uploads/{id}` returns the current offset. `PUT /transfers/uploads/{id}?offset=N` appends raw chunks of at most 4 MiB. A mismatched offset returns 409: query the status and resume. Only the device that began a transfer can access it.

`POST /transfers/uploads/{id}/complete` checks size, SHA-256 and media streams, then atomically creates a non-overwriting file in the managed incoming library. Name collisions receive `(1)`, `(2)` and so on. Completion is idempotent. The returned item ID becomes visible after indexing. Partial transfers expire after seven days of inactivity; completed originals do not expire. At most 128 incomplete uploads exist at once, and every write leaves a disk-space reserve.

Phone selections, queued transfers and catalog records are scoped to the paired server. Android downloads original files only; offline conversion is not included. Android background work uses unmetered networks and checks Wi-Fi; an explicitly configured private address also permits manual USB-tether sync without public fallback.
