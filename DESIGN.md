# Mimmi: design

How Mimmi is built: architecture, encryption, sync, the server API, Markdown, Day One import, and the UI of the
Android and web apps. Requirements are in [PRD.md](PRD.md); numbers like E4, W5 or P2 refer to it.

Build order: server and Android first, web after, import last (PRD §9).

Prototype (Android, first-draft scope; no tags, templates, prompts or formatting yet):
https://claude.ai/artifact/XZA5C5vuyyDDhCkikF6rez

## 1. Overview

```
 Android (phone, tablet)                              Synology NAS, reachable on the tailnet only
┌───────────────────────────────┐                  ┌──────────────────────────────────────┐
│ UI ─ local SQLite (plaintext, │                  │ tailnet node, tsnet (HTTPS, mimmi.*) │
│      app-private, searchable) │    HTTPS over    │        │ in the same process         │
│ crypto ─ outbox (ciphertext)  │ ◀─ Tailscale ──▶ │ mimmi-server (Go)                    │
└───────────────────────────────┘    bearer token  │  ├ SQLite: ciphertext records + log  │
 Web app (browser)                   ciphertext    │  ├ files:  encrypted blobs           │
┌───────────────────────────────┐    only          │  └ embedded web app (static files)   │
│ UI ─ decrypted in memory      │ ◀──────────────▶ │                                      │
│ WebCrypto ─ IndexedDB cache   │                  │ one container, one /data             │
│            (ciphertext)       │                  └──────────────────────────────────────┘
└───────────────────────────────┘                     never holds a key
```

Clients hold the key and all the intelligence: rendering, search, thumbnails, import. The server is an
authenticated store of opaque records and opaque files with a change log, plus a static file server for the web
app. It cannot search, render or inspect anything, so it stays small.

## 2. Stack

### Server

| Choice | Why |
|---|---|
| Go, `net/http` with the standard `ServeMux` | Method and path patterns are built in; no router needed. |
| `modernc.org/sqlite` | Pure Go, so the binary cross-compiles to the NAS without cgo. |
| `tailscale.com/tsnet` | The server is its own tailnet machine, with HTTPS from Tailscale, in one container (§4.6, §5). |
| Blobs as files on disk | Videos do not belong in SQLite; files are streamable and easy to back up. |
| `embed` for the web app | The built web files ship inside the binary: one artifact, no web server to configure. |
| Docker image from `scratch` or distroless, non-root | Runs in Synology Container Manager; amd64 and arm64. |

No framework, ORM, migration tool, config library or logging library. Migrations are a numbered list of SQL
strings applied at startup.

### Android

Created with groot-mobile-app's `scripts/new-app.sh ../mimmi/mobile --platforms android`, then
`pnpm groot:setup` with app name **Mimmi** and application id **`io.nesin.mimmi`**. Kit code (`android/kit/`)
stays unedited; everything below lives in `android/app/`.

| Added dependency | Why it is needed |
|---|---|
| OkHttp | HTTP with streaming upload and download. Same choice as tiny-agents. |
| Tink (`tink-android`) | Streaming AEAD for media files. Chunked file encryption is the one piece not to write by hand. |
| `androidx.work` (WorkManager) | Background sync that survives process death, with network constraints. |
| `androidx.biometric` | App lock prompt with screen-lock fallback. |
| `org.commonmark:commonmark` with its strikethrough and task-list extensions | Parsing Markdown correctly, including whatever Day One exported. Rendering to Compose is app code. |

Deliberately not added: Room (platform `SQLiteOpenHelper` is enough), an image loader (thumbnails are local
files decoded with `BitmapFactory`), Media3/ExoPlayer (platform `MediaPlayer` and `VideoView` play local
files), CameraX (the system camera does capture), a Markdown UI library (the renderer is about 300 lines over
commonmark's tree), a DI framework (an `AppContainer` wired by hand, as in tiny-agents), a JSON library
(`org.json`), Firebase of any kind.

Photos are packed by **libjxl** (`native/jxl/`): a two-function C wrapper, compiled for arm64 and 32-bit ARM and
committed as `libmimmijxl.so`, so app builds and CI need no NDK. It adds about 1 MB to the download, which is why
the budget is 4 MB rather than the boilerplate's 3 MB. Each addition needs a size note against it
(`pnpm size:android`).

### Web

| Choice | Why |
|---|---|
| TypeScript, React, Vite | Familiar from tiny-agents' web app; builds to static files. |
| WebCrypto (`crypto.subtle`) | AES-GCM and HKDF are built into the browser. No crypto library. |
| `markdown-it`, HTML left off | CommonMark with strikethrough built in; with raw HTML disabled its output is safe without a sanitizer. Checklists are a 30-line rule of our own. |
| `@zip.js/zip.js`, loaded only on the import screen | Reads a multi-gigabyte Day One export from disk by byte range instead of loading it into memory. |

Deliberately not added: a router (five views switched on the URL hash), a state library, a UI kit (CSS custom
properties carrying the same tokens as the Android kit), a rich-text editor framework, a search library (see
§8.5), a service worker.

### Repo layout

```
mimmi/
  PRD.md  DESIGN.md
  spec/              the written formats and shared test vectors (§11); both clients test against these
  server/            Go module: main.go, store.go, http.go, migrate.go, web.go (embed), Dockerfile, compose.yaml
  web/               Vite app; `pnpm build` writes to server/webdist/
    src/crypto/      vault.ts, record.ts, blob.ts (Tink streaming format on WebCrypto)
    src/data/        api.ts, cache.ts (IndexedDB), sync.ts, search.ts
    src/import/      dayone.ts
    src/ui/          journal, entry, editor, calendar, media, templates, settings
  mobile/            child of groot-mobile-app
    android/app/src/main/kotlin/groot/mobile/
      data/crypto/   Vault (keys), RecordCipher, BlobCipher
      data/db/       DiaryDb (SQLiteOpenHelper), EntryDao, Fts
      data/sync/     SyncEngine, SyncWorker, BlobTransfer
      data/api/      ApiClient, wire types
      data/media/    Capture, VoiceRecorder, Thumbnails
      data/markdown/ MarkdownParser, EditorStyling, Prompts
      feature/       onboarding, journal, editor, entry, calendar, media, search, tags, templates, settings, lock
      ui/brand/      accent colour, icons, reading type
```

## 3. Data model

### 3.1 Records

Everything that syncs is a **record**: an id, a server revision, and one encrypted JSON document. The server
does not know what kind of record it holds. Three kinds exist in v1.

**Entry**

```json
{
  "v": 1,
  "type": "entry",
  "id": "uuid-v4",
  "journal": "uuid-v4",
  "created_at": "2026-12-18T21:14:00+05:30",
  "edited_at": "2026-12-18T21:20:11+05:30",
  "tz": "Asia/Kolkata",
  "text": "First line is the title\n\nThe rest is **Markdown**.\n\n![](mimmi:5b0c…)",
  "tags": ["family", "travel"],
  "place": "Home",
  "attachments": [
    { "blob": "uuid-v4", "thumb": "uuid-v4", "display": "uuid-v4 or null",
      "kind": "photo|video|voice", "mime": "image/jpeg", "name": "IMG_2041.jpg",
      "bytes": 2481133, "duration_ms": 0, "width": 4000, "height": 3000,
      "key": "base64 32 bytes", "thumb_key": "base64", "display_key": "base64 or null",
      "packed": { "codec": "jxl-jpeg", "bytes": 2002274, "sha256": "hex, of the original" } }
  ],
  "source": { "app": "dayone", "uuid": "…", "journal": "Journal", "extra": { } }
}
```

**Template**

```json
{ "v": 1, "type": "template", "id": "uuid-v4", "name": "Daily note",
  "text": "## Today\n\n## Grateful for\n\n- [ ] ", "tags": ["daily"],
  "journal": "uuid-v4 or null", "order": 0 }
```

**Journal**

```json
{ "v": 1, "type": "journal", "id": "uuid-v4", "name": "Travel", "color": "green", "order": 1 }
```

- Ids are random UUIDv4 generated on the client. Version 4, not 7, so an id carries no timestamp.
- `text` is Markdown (§8). The title is the first line with any leading `#` removed.
- `display` is a JPEG copy made when the original is HEIC, so every browser can show it.
- `source` is set only by an import. `extra` keeps what Mimmi has no field for (PRD I6).
- A client that meets a `type` or field it does not know keeps it untouched when saving, so an older app
  never destroys what a newer one wrote.
- Journals share the one master key. A journal is an organising label, not a security boundary.
- An entry whose `journal` names a journal the client does not have (not synced yet, or deleted on another
  device while this entry was being written elsewhere) is shown in the first journal and keeps its field, so
  nothing disappears. Deleting a journal moves or deletes its entries first, as ordinary edits, then
  tombstones the journal record.
- `color` is one of eight named colours (§10.1), not a hex value, so both apps draw it from their own tokens.
- Tags have no record of their own: the tag list is the set of tags across entries. Renaming a tag rewrites
  the entries that carry it.

### 3.2 Android database (`DiaryDb`, app-private)

| Table | Columns |
|---|---|
| `journals` | `id`, `name`, `color`, `ord`, `json`, `server_rev`, `dirty`, `deleted` |
| `entries` | `id`, `journal_id`, `created_at`, `tz`, `title`, `body`, `place`, `json`, `server_rev`, `dirty`, `deleted` |
| `entry_tags` | `entry_id`, `tag` |
| `templates` | `id`, `name`, `json`, `ord`, `server_rev`, `dirty`, `deleted` |
| `attachments` | `blob_id`, `entry_id`, `kind`, `local_path`, `thumb_path`, `upload_state`, `download_state` |
| `entries_fts` | FTS4 virtual table over `title`, `body` (Markdown markers stripped), `tags`, `place` |
| `sync_state` | `cursor` (last server `seq` applied), `last_sync_at`, `last_error` |

FTS4 because it is present in every Android SQLite build; FTS5 is not guaranteed.

### 3.3 Web cache (IndexedDB)

| Store | Holds |
|---|---|
| `records` | Ciphertext exactly as the server sent it, keyed by id, plus `rev` |
| `blobs` | Encrypted thumbnails, keyed by blob id |
| `state` | Sync cursor, the access token, and (if "Remember this browser") the non-extractable key handle |

Plaintext is never written to disk by the web app. Decrypted entries live in memory for the life of the tab.

### 3.4 Server database

| Table | Columns |
|---|---|
| `records` | `id` PK, `rev`, `seq` UNIQUE, `deleted`, `data` BLOB (ciphertext), `updated_at` |
| `record_blobs` | `record_id`, `blob_id` |
| `blobs` | `id` PK, `bytes`, `sha256`, `created_at` |
| `meta` | `key`, `value`: `keycheck`, `seq` counter, `schema` |

`seq` is one counter for the whole server, bumped on every write. It is the sync cursor.

## 4. Encryption

One written specification in `spec/`, two implementations (Kotlin, TypeScript), one set of test vectors.

### 4.1 Keys

```
master key MK      32 random bytes, made on the first device at setup
 ├─ HKDF-SHA256(MK, "mimmi/v1/record")   → K_record    encrypts record JSON
 └─ HKDF-SHA256(MK, "mimmi/v1/keycheck") → K_check     proves a typed key is the right one
per-blob key       32 random bytes per file, stored inside the entry JSON (so under K_record)
```

- **Recovery key.** MK shown as Crockford base32 in groups of four with a `MIMI-` prefix and a 4-character
  checksum, so a typo is caught before any network call. It is the only way to add a device or restore. There
  is no password and nothing to reset.
- **Why no password KDF.** A random key has full entropy, so there is nothing to stretch and no Argon2
  dependency on either platform. Day One works the same way: a device-generated key the user stores.

### 4.2 Records

`0x01 ‖ nonce(12, random) ‖ AES-256-GCM(K_record, nonce, JSON, aad = "record" ‖ id)`

Platform `javax.crypto` on Android, `crypto.subtle` on web. Binding the id as associated data stops the server
from serving one record in place of another. Random 96-bit nonces under one key are safe far past any diary's
size.

### 4.3 Media

Each file (original, thumbnail, display copy) is encrypted in the **Tink AES-256-GCM-HKDF streaming format**
with 1 MB segments, under its own random key, with `aad = "blob" ‖ blob id`. A 2 GB video is processed in
constant memory, and a truncated or reordered file fails authentication.

- Android uses Tink itself.
- The browser has no maintained Tink, so `web/src/crypto/blob.ts` implements the same published wire format
  on WebCrypto (HKDF and AES-GCM are both native). It is accepted only when it decrypts files produced by
  Tink and Tink decrypts files it produced, across sizes around the segment boundaries. Nothing about the
  format is ours.

Thumbnails (longest side 512 px, JPEG) are made by the client that adds the media, because the server cannot.
A voice note has no thumbnail.

A JPEG is stored as JPEG XL that unpacks to exactly the same file (spec/README.md, "Packed photos"), which saves
about 19%. The client does it before encryption, because the server only ever has ciphertext, and it checks every
byte first. Other formats are stored as they are: HEIC, WebP and video are already compressed, and re-encoding
them without loss makes them several times larger.

### 4.4 Key check

On first setup the device uploads `AES-GCM(K_check, "mimmi-keycheck")` once. A new device or browser fetches it
and verifies the typed recovery key locally before downloading anything, so a wrong key gives a clear error
instead of a screen of undecryptable entries.

### 4.5 Where the key lives

| Client | Storage |
|---|---|
| Android | MK wrapped by a non-exportable AES-GCM key in Android Keystore (hardware backed where available), in app-private files. Disconnecting the device deletes both. |
| Web, default | `K_record` and `K_check` as non-extractable `CryptoKey` objects in memory. Closing the tab or the inactivity timer forgets them; the recovery key is pasted again next time. |
| Web, "Remember this browser" | The same non-extractable key handles stored in IndexedDB. Script on the page can use them but cannot read the key bytes. Lock keeps them; "Forget this browser" deletes them and the cache. |

### 4.6 Network, access and threat model

**Tailscale only.** mimmi-server has Tailscale built in (`tsnet`), so it joins the tailnet as its own
machine: `https://mimmi.<tailnet>.ts.net`, with a real certificate from Tailscale. The stack publishes no ports, so nothing listens on the NAS's LAN address or the internet; the only
way in is the tailnet. Every device that uses Mimmi must be signed in to it. Because Mimmi is its own machine,
tailnet access rules can also limit which devices may reach it, independently of the NAS (§5).

- Every request also carries `Authorization: Bearer <MIMMI_TOKEN>`: 32 random bytes set by the owner as an
  environment variable. The server refuses to start with a shorter one and compares in constant time. This is
  a second gate behind Tailscale, so another device on the tailnet cannot write to the diary.
- Both apps use HTTPS only. There is no plain-HTTP exception, and the browser would refuse to run the
  cryptography without it.
- When the phone cannot reach the server, the status line says so and suggests checking Tailscale; writing
  continues offline.
- The token protects availability and integrity. Confidentiality never depends on it or on Tailscale: a leak
  of either exposes ciphertext only.

| Attacker | Outcome |
|---|---|
| Reads the NAS disk, its backups, or the database | Sees ciphertext and the metadata listed in PRD §5.7. No content. |
| Is on the LAN or the internet, not the tailnet | Cannot connect at all. |
| Is on the tailnet without the token | Gets 401 and the static web app, which contains nothing of the owner's. |
| Has the token and tailnet access | Can delete or overwrite records and fill the disk. Cannot read. Tampered records fail authentication on the client and are reported, not shown. |
| Controls the server process or its files | Same as above for Android. **For the web app, can serve altered JavaScript that sends the key out** the next time the owner unlocks in a browser. This is inherent to any web client served by the server it distrusts. |
| A malicious server replaying an old version of a record | Not detected in v1 (no rollback protection). Accepted for a server the owner runs. |
| Has the unlocked phone or an unlocked browser tab | Sees the diary. App lock and the web inactivity lock raise the bar. Android's local data relies on the system's file-based encryption. |
| Has a locked or wiped phone | Nothing. |

Mitigations for the web row: the server sends a strict content security policy (`default-src 'self'`,
`connect-src 'self'`, `img-src 'self' blob:`, `media-src blob:`, no inline script, no third-party origin). Its one
allowance, `'wasm-unsafe-eval'`, lets the page run its own WebAssembly photo codec, not JavaScript `eval`. So
an injected string cannot run or phone home; the app loads nothing from other hosts; and the Android app
remains the client to trust if the NAS itself is ever in doubt.

Android also sets `android:allowBackup="false"` with data-extraction rules excluding everything (P9), uses
`FLAG_SECURE` while app lock is on (P5), and captures into app-private storage through a `FileProvider` URI (P7).

### 4.7 Why search is not on the server

A web app does not require server-side search. Both clients already hold every entry's text after sync (a
decade of daily entries is a few megabytes), so search runs where the plaintext is: SQLite FTS on Android, an
in-memory scan in the browser (§8.5). Thumbnails are made by clients for the same reason.

The alternative is for the server to hold the key: it could then index, thumbnail and transcode, the web app
would be simpler, and the recovery key could be replaced by a password. The cost is the property this project
exists for: anyone who gets the NAS, its container or an unencrypted backup gets the diary. Not chosen. If
that trade ever looks right, it is a change to §4 and §5 only; the record format and both UIs stay.

## 5. Server API

JSON unless noted. All under `/v1`, all authenticated except `/healthz` and the static web files. Errors are
`{ "error": "code" }`.

| Method and path | Purpose |
|---|---|
| `GET /` and static assets | The embedded web app, with the content security policy and long-lived caching on hashed files. |
| `GET /healthz` | Liveness for the container. |
| `GET /v1/vault` | `{ keycheck }`, or 404 on a fresh server. Tells onboarding whether to create or ask for a key. |
| `PUT /v1/vault` | Set `keycheck` once. 409 if already set. |
| `GET /v1/changes?since=<seq>&limit=200` | `{ changes: [{ id, rev, seq, deleted, updated_at, data }], cursor, more }` ordered by `seq`. |
| `PUT /v1/records/{id}` | Body `{ base_rev, data, blob_ids }`. 200 `{ rev, seq }`, or 409 `{ rev, data }` if `base_rev` is stale. |
| `DELETE /v1/records/{id}?base_rev=` | Leaves a tombstone (so other devices learn of it) and deletes the record's blobs. |
| `PUT /v1/blobs/{id}` | Raw encrypted bytes, streamed to a temp file, fsynced, renamed. Idempotent: an existing id returns 200 without rewriting. |
| `HEAD /v1/blobs/{id}` | Exists and size, so a retry can skip a finished upload. |
| `GET /v1/blobs/{id}` | Raw bytes via `http.ServeContent`, so `Range` works. |

`blob_ids` is sent in the clear so the server can delete blobs a record no longer references. It reveals only
which files belong to which record. A daily sweep removes blobs older than 7 days that no record references
(an interrupted import or a discarded draft).

Limits: record body 1 MiB, blob 2 GiB (`MIMMI_MAX_BLOB_BYTES`), `http.MaxBytesReader` on both. Logs are one
line per request: method, path, status, bytes, duration. No bodies, no headers.

### Configuration and deployment

| Variable | Default | |
|---|---|---|
| `MIMMI_TOKEN` | required | At least 32 characters. `openssl rand -base64 32`. |
| `MIMMI_DATA_DIR` | `/data` | Holds `mimmi.db` and `blobs/ab/<id>`. |
| `MIMMI_ADDR` | `127.0.0.1:8484` | Plain HTTP on loopback inside the container, for local checks; nothing outside can reach it. |
| `MIMMI_MAX_BLOB_BYTES` | `2147483648` | 2 GB. |
| `TS_AUTHKEY` | none | Joins the tailnet as `mimmi` on first start. Without it the log prints a sign-in link. Ignored once the node exists. |
| `MIMMI_TS_STATE_DIR` | `$MIMMI_DATA_DIR/tailscale` | The node's state, including its private key. The stack mounts its own folder here so data-folder backups stay ciphertext only. |
| `MIMMI_TAILSCALE` | `1` | `0` skips the tailnet node, for local development (the web dev server proxies to `MIMMI_ADDR`). |

The server always runs its own tailnet node, `mimmi`, and serves the same handler on it: HTTPS on 443 with the
tailnet's certificate, and a redirect to it on 80. Only the sign-in link and errors are logged from it.

The NAS already runs Portainer. Mimmi deploys as **one Portainer stack with one container**: paste the compose
file below, set two variables, deploy. No SSH, no DSM configuration, no files to place by hand. The NAS's own
Tailscale is not involved.

```yaml
services:
  mimmi:
    image: ghcr.io/<owner>/mimmi-server:latest
    restart: unless-stopped
    user: "1026:100"                           # a NAS user that owns both folders below
    environment:
      MIMMI_TOKEN: ${MIMMI_TOKEN}
      TS_AUTHKEY: ${TS_AUTHKEY}                # used once, to join; tag it tag:mimmi
      MIMMI_TS_STATE_DIR: /tailscale
    volumes:
      - /volume1/docker/mimmi:/data            # ciphertext only; back this up
      - /volume1/docker/mimmi-tailscale:/tailscale  # the machine's tailnet identity
```

One-time setup, all in a browser:

1. Tailscale admin console: make sure MagicDNS and HTTPS certificates are on (the server cannot serve HTTPS
   without them and logs why). Define `tag:mimmi` in the access rules and generate an auth key with that tag.
   A tagged machine's sign-in does not expire, and the key is only needed for the first start; after that the
   state folder keeps it signed in.
2. DSM File Station: create `/volume1/docker/mimmi` and `/volume1/docker/mimmi-tailscale`, owned by the user in
   `user:`.
3. Portainer: Stacks, Add stack, paste the file, add `TS_AUTHKEY` and `MIMMI_TOKEN`
   (`openssl rand -base64 32`, or any password manager's generator) as stack environment variables, deploy.
4. Open `https://mimmi.<tailnet>.ts.net` from any device on the tailnet. The first request takes a few seconds
   while the certificate is issued.

Why Tailscale is built into the server:

| Option | Friction | Verdict |
|---|---|---|
| **Tailscale built into the server (`tsnet`)** | One container, one stack, no network sharing or Serve config to get right. Its own name and access rules, as with a sidecar. Costs a large dependency and a bigger binary. | Chosen. |
| Tailscale sidecar in the stack | Two containers sharing a network namespace, plus a Serve config file; depends on Portainer's inline `configs` support and the container's userspace mode. | Rejected: tsnet does the same job with fewer moving parts. |
| The NAS's Tailscale with `tailscale serve` | Needs SSH to the NAS and depends on how the Synology package handles Serve and certificates; shares the NAS's name, so Mimmi lives on a port or path. | Rejected. |
| Binding the port to the NAS's tailnet address | No setup at all, but plain HTTP, and browsers refuse to run the web app's cryptography without HTTPS. | Rejected. |

**Image and updates.** A GitHub Actions workflow builds the multi-arch image (amd64, arm64) on each tagged
release and pushes it to GHCR. If the package is private, add the registry once in Portainer with a read-only
token. Updating is "Pull and redeploy" on the stack; a Portainer stack webhook can make that automatic later.
Schema migrations run at startup, so an update needs nothing else.

Backup is the data folder: SQLite in WAL mode plus files, so Hyper Backup or a snapshot is enough. Backups are
ciphertext and can be stored anywhere. They are useless without the recovery key, which the owner backs up
separately in a password manager.

## 6. Sync

Any number of devices: a phone, a tablet, several browsers. Each is the same kind of client with its own
cursor. Nothing on the server is per-device.

### Android

Local first: every write goes to `DiaryDb` and returns. Sync is a single-flight `SyncEngine`, run by a
`SyncWorker` (WorkManager, unique work, periodic) and directly while the app is in the foreground (on open,
after each save, and every 30 seconds).

1. **Push records.** For each `dirty` row: build the JSON, encrypt, `PUT` with `base_rev = server_rev`. On 200
   store the new `rev` and clear `dirty`. On 409 decrypt the server copy; if the content differs, keep the
   local edit as the entry and insert the server copy as a new entry tagged `conflicted-copy` (S6).
2. **Pull.** `GET /changes?since=cursor` until `more` is false. Decrypt each record, upsert or delete locally,
   update tags and FTS, advance the cursor in the same transaction. A record that fails authentication is
   skipped and counted in `last_error`.
3. **Push blobs.** Attachments are encrypted to `cache/outbox/<blobId>` at capture time, so the worker
   uploads without touching keys. `HEAD` first, then `PUT`, then delete the outbox file. One at a time,
   exponential backoff, unmetered network by default (S3). The entry itself syncs without waiting, so another
   device may briefly show "media still uploading".
4. **Pull blobs.** Thumbnails eagerly after a pull; originals on demand when an entry is opened, decrypted to
   app-private storage.
5. **Free phone space.** When full-size files take more than 2 GB, the ones opened longest ago are deleted, but
   only if `HEAD` says the server has the whole file. Thumbnails, files still to upload and files opened in the
   last hour always stay. "Keep everything on this phone" in Settings turns this off.

Restore (S4) is the same loop from cursor 0 after the key check.

### Web

Online only. On unlock: load ciphertext from IndexedDB, pull changes since the stored cursor, decrypt
everything into memory. While the tab is visible it pulls every 30 seconds and on focus (S7). A save encrypts
and `PUT`s immediately; a 409 is resolved the same way as on Android. An unsent draft is kept (encrypted) in
IndexedDB until the save succeeds (E7).

## 7. Media pipeline

### Android

| Kind | Capture | Stored as | Playback |
|---|---|---|---|
| Photo | `ActivityResultContracts.TakePicture` into an app-private file, or `PickVisualMedia` (copied in) | Original, packed if JPEG (§4.3); plus a JPEG display copy if HEIC. The phone's own copy stays a plain JPEG | `BitmapFactory` with downsampling; pinch-zoom viewer |
| Video | `CaptureVideo`, or `PickVisualMedia` | Original MP4, no transcoding, up to 2 GB | `VideoView`; poster from `MediaMetadataRetriever` |
| Voice | In-app `MediaRecorder`, AAC in `.m4a`, mono, 64 kbps | As recorded | `MediaPlayer` with a seek bar |

Using the system camera means no camera permission and no camera UI to build. The only runtime permissions are
`RECORD_AUDIO`, asked the first time Voice note is tapped, and notifications, asked when the reminder is turned
on. Recording runs in the foreground only, so no foreground service: leaving the screen stops and keeps the
recording.

### Web

| Step | How |
|---|---|
| Add | File picker or drag and drop. Thumbnail from a canvas (image) or a seeked `<video>` frame. |
| Pack | A JPEG goes through libjxl (WebAssembly, loaded on first use) in a worker (§4.3). |
| Encrypt and upload | Read the file in 1 MB slices, encrypt each, collect into a `Blob` (which the browser may keep on disk), `PUT` it. |
| View | Thumbnails decrypt to object URLs. Originals download, decrypt segment by segment into a `Blob`, and play from an object URL. |
| Limits | Inline play up to 500 MB; larger files offer "Download decrypted". A format the browser cannot play shows the poster and the same button. |
| Voice (P1) | `MediaRecorder` in the browser. |

## 8. Writing features

### 8.1 Markdown

Stored text is CommonMark plus two extensions: `~~strikethrough~~` and `- [ ]` checklists. Raw HTML is never
rendered, on either client. Images in the text are only ever attachment references, `![](mimmi:<blob id>)`;
any other image URL renders as a plain link, so opening an entry can never fetch from another host.

| | Android | Web |
|---|---|---|
| Parse | commonmark-java | markdown-it |
| Render | The node tree mapped to Compose: block nodes to composables, inline nodes to `AnnotatedString` spans | HTML from markdown-it into the reading pane |
| Checklists in reading view | Tapping a box rewrites that line in `text` and saves | Same |

`spec/markdown/` holds sample documents with the structure each must produce; both test suites check them, so
the two renderers cannot drift.

### 8.2 Editor

The editor edits Markdown source; the toolbar is how formatting is applied.

- **Toolbar:** bold, italic, strikethrough, heading (cycles H1 to H3 to none), bullet list, numbered list,
  checklist, quote, link, code. Each acts on the selection or the current line. Enter continues a list;
  Enter on an empty item ends it.
- **Android:** a row above the keyboard. P1: styling while typing through a text transformation over the same
  parse (bold shown bold, headings larger, markers dimmed but present).
- **Web:** a plain `<textarea>` with the toolbar above it and a Preview toggle that shows the rendered entry.
  Shortcuts: Ctrl/Cmd+B, I, K, and Ctrl/Cmd+Enter to save. No rich-text framework.
- **Inline media (W4):** "Place here" on an attachment inserts its `![](mimmi:…)` reference at the cursor.

### 8.3 Tags

Lowercase, trimmed, no `#` stored. The editor's tag row suggests existing tags by prefix, most used first.
The journal can be filtered by one tag; search can combine a tag with text and dates. The Tags screen lists
tags with counts and offers Rename and Delete, each of which rewrites the affected entries as ordinary edits
(so they sync and can conflict like any other edit).

### 8.4 Templates and prompts

- **Templates** are records (§3.1), so they sync and are encrypted like entries. "New from template" copies the
  template's text and tags into a new draft. Three starter templates are created on first setup as normal,
  deletable records.
- **Prompts** are a list of about 150 questions in the app's resources, identical in both apps
  (`spec/prompts.json`). The prompt of the day is chosen by `day-of-year mod count`, so phone and browser show
  the same one with nothing to sync. Tapping it starts a draft whose first line is the prompt as a quote.
- **Reminder (Android, P1):** an exact-enough daily alarm through WorkManager's periodic work, posting a local
  notification with the day's prompt. No push service.

### 8.5 Search

| | How |
|---|---|
| Android | FTS4 `MATCH` with prefix matching on the last word, joined to `entry_tags` and a date range. |
| Web | Each decrypted entry keeps a lowercased, marker-stripped copy of its text. A query is split into words; an entry matches when every word appears. A linear scan of 10,000 entries is a few milliseconds, so there is no index and no library. |

Results highlight the matched words in a one-line snippet.

### 8.6 Journals

- **Selection** is a client-side setting, per device: one journal id or "all". It is not synced. Journal,
  Calendar and Media read it; Search ignores it unless a journal chip is added.
- **New entry:** the selected journal, or from "All entries" the journal of the most recently created entry.
  A template with a default journal overrides both.
- **Queries:** on Android the selection is a `WHERE journal_id = ?` on the same queries; on web it is a filter
  over the in-memory list. Tags are global across journals; the Tags screen counts within the selection.
- **Setup** creates one journal record named "Journal". The last remaining journal cannot be deleted.
- **Reorder** rewrites `order` on the journals that moved.

## 9. Day One import

Runs in the web app (I1), where the export file already is and large files are comfortable. Input is Day One's
**JSON export**: a zip with one `<Journal name>.json` per journal and `photos/`, `videos/`, `audios/` folders.
The mapping below is from the format as documented and commonly seen; **the first task of M5 is to check it
against the owner's real export** and adjust.

| Day One | Mimmi |
|---|---|
| `uuid` (32 hex) | Record `id`: the same value written as a UUID, so a second import addresses the same record (I3) |
| `creationDate`, `timeZone` | `created_at`, `tz` |
| `modifiedDate` | `edited_at` |
| `text` (Markdown) | `text`, with Day One's backslash escapes left for CommonMark to resolve |
| `![](dayone-moment://<id>)`, `dayone-moment:/video/<id>`, `dayone-moment:/audio/<id>` in the text | `![](mimmi:<blob id>)` at the same position (I2) |
| `photos[]`, `videos[]`, `audios[]` (`identifier`, `md5`, `type`) | Attachments; the file is `photos/<md5>.<type>` and so on. Thumbnail and, for HEIC, display copy made in the browser |
| `tags[]` | `tags`, lowercased |
| The journal's file name | The entry's `journal`: an existing Mimmi journal with that name, or a new one created at the start of the run (I4). Also kept in `source.journal` |
| `location.placeName` (or `localityName`) | `place` |
| `starred`, `weather`, `userActivity`, coordinates, anything else | `source.extra`, untouched (I6) |

Flow:

1. Open the zip with zip.js through a `BlobReader`, which reads byte ranges from disk. List entries and show
   the summary: journals, entries, media counts, total size, and how many already exist on the server.
2. For each entry, in date order: extract each media file to a `Blob`, make its thumbnail, encrypt, `PUT` the
   blobs, then `PUT` the record with `base_rev: 0`.
3. A 409 on the record means it was imported before: skip it (default) or overwrite (option).
4. Keep a per-entry result. Missing media files, oversized files (over 2 GB) and unreadable entries are listed
   in a report that can be saved; nothing stops the run (I5).

The run can be cancelled and started again: finished entries are skipped by step 3, and blobs left behind by a
half-done entry are removed by the server's sweep (§5). Two entries are in flight at a time to bound memory.

Export (I7) is the reverse and far simpler: one `.md` file per entry with a small front-matter block, media
alongside, zipped with zip.js.

## 10. UI

### 10.1 Look (both apps)

- **Light and dark on Android, light on web.** Settings → Appearance → Theme offers System default, Light and
  Dark (the kit's `ThemeModeStore`, applied from the first frame). Light is the kit's monochrome tokens, as
  below. Dark is Mimmi's own palette in `ui/brand/`, after Day One's night look rather than the kit's true-black
  AMOLED one: a blue-black page `#0F1417`, slate cards `#171C1F`/`#222629`, `#262C30` hairlines, off-white
  text `#E3E6E8` and `#A0A7AC` secondary text. The web app has one stylesheet.
- **Base: the kit's light monochrome tokens, unchanged** (`docs/design/DESIGN.md` in the boilerplate): white
  background, black text, `#F2F2F2` cards, `#DADADA` hairlines, `#666666` secondary text, `#E0E0E0` secondary
  buttons. Spacing is `S` (2, 4, 8, 12, 16, 24, 32), corner radius 16. The web app carries the same values as
  CSS custom properties.
- **One accent: Day One's blue,** defined in `ui/brand/` as Material 3 tones of one sky-blue seed, the same
  steps Day One's Android app uses. Light: `#00658D` (6.5:1 on white, white on it); dark: `#8ECFF2` with
  `#00344C` on it. It marks the things that create or play: Done, the record button, today's ring on the
  calendar, the play button, and small labels such as the prompt card's heading. The + button and the Write tile
  use the softer container tone instead, like Day One's "New entry" button: `#C5E7FF` with `#001E2D` in light,
  `#004C6B` with `#C5E7FF` in dark. A pale tint (`#E6F4FD` light, `#173447` dark) marks a selected row or a
  highlighted search match. Everything else stays neutral. Red (`#C62828`, `#FF8A80` in dark) stays reserved
  for delete and disconnect.
- **Two type voices, both system fonts** (no bundled fonts, per the kit; no web fonts, per P8). Interface: the
  default sans. Diary content (screen titles, entry titles, entry body, the editor) uses the system serif
  (`FontFamily.Serif`; `ui-serif, Georgia, serif` on web), so what you wrote looks different from the app
  around it.

| Role | Font | Size / line | Weight |
|---|---|---|---|
| Screen title | Serif | 30 / 36 | 600 |
| Entry title (view), Markdown H1 | Serif | 28 / 35 | 600 |
| Markdown H2 / H3 | Serif | 22 / 30, 18 / 28 | 600 |
| Entry title (list) | Serif | 17 / 24 | 600 |
| Entry body, editor | Serif | 18 / 30 | 400 |
| List preview | Sans | 14 / 20 | 400 |
| Section label, date line | Sans, caps, +0.08 em | 12 | 400 |
| Tag chip | Sans | 12 | 500 |
| Day number in timeline | Sans | 24 / 28 | 500 |
| Inline code, code block | Monospace | 15 / 24 | 400 |

- **Markdown in the reading view:** quotes get a 2 dp black rule on the left and grey text; code sits on
  `#F2F2F2`; links are black and underlined; checklist boxes are 24 dp squares, filled black when ticked.
- **Tag chips:** `#F2F2F2` pills with black text; the active filter is a black pill with white text.
- **Journal colours:** eight named colours (blue, teal, green, olive, orange, red, pink, violet), each dark
  enough to carry white text. They appear only as an 8 dp dot beside a journal's name and as the small
  journal label on an entry in "All entries". They never replace the accent: buttons and controls stay blue
  whichever journal is open.
- **Icons:** 24 dp stroke icons in `AppIcons`, the same construction as tiny-agents (2 px round strokes); the
  web app uses the same paths as inline SVG.
- **Motion:** Material's default transitions on Android, none beyond hover and focus states on web. The
  recording waveform is the only continuous animation and holds still under Reduce Motion.

### 10.2 Android navigation

A bottom bar with four destinations and the + button in the centre: **Journal · Calendar · + · Media ·
Settings**. Search and the tag filter open from the Journal header. Editor, voice recorder, entry view and
search are full screen and hide the bar. Tags and Templates are reached from Settings.

```
Onboarding ─▶ Recovery key ─▶ Journal ◀──▶ Calendar ◀──▶ Media ◀──▶ Settings ─▶ Recovery key, Tags, Templates
                                │  ▲
                  + sheet ──────┤  └── Entry view ─▶ Editor (edit)
                   ├ Write ─────▶ Editor ─▶ Journal
                   ├ a template ▶ Editor (prefilled)
                   ├ Photo/Video ▶ system camera ─▶ Editor
                   └ Voice note ─▶ Recorder ─▶ Editor
                  Prompt card ──▶ Editor (prompt as first line)
```

**Tablets** run the same app. At widths of 840 dp and above, Journal shows the list and the open entry side
by side and the bottom bar becomes a side rail (P1; until then the phone layout is centred at a readable
width). This is decided from the window width in app code, with no adaptive-layout library.

### 10.3 Android screens

| Screen | Route | What it holds |
|---|---|---|
| Onboarding | (no session) | Server address (`…ts.net`), access token, Connect. A fresh server leads to a new key; an existing vault asks for the recovery key. |
| Recovery key | `key` | The key in monospace groups, Copy, and a checkbox that enables "Open my diary". From Settings it is view-only behind the app lock prompt. |
| Journal | `journal?tag=` | The title is the selected journal's name (or "All entries") with a chevron; tapping it opens the journal switcher sheet: All entries, each journal with its colour dot and entry count, and "Manage journals". Under it a quiet status line ("Encrypted · synced just now" / "3 waiting to upload" / "Can't reach your server. Is Tailscale on?"). Search and tag-filter buttons. Prompt-of-the-day card, then the looking-back card. Entries under month labels: day column, serif title, two-line preview, time and place, tag chips, 64 dp thumbnail. |
| New-entry sheet | (sheet) | Four tiles: Write (accent), Voice note, Photo, Video. Below them a horizontal row of templates. |
| Editor | `editor?id=&template=&prompt=` | Close, date line (tap to change), Done. Full-height text; the first line is the title. Attachment rows. A row for journal, tags and place; tapping the journal opens the same switcher sheet. The formatting toolbar sits above the keyboard, with Photo, Video and Voice at its end. |
| Recorder | `record` | Large timer, waveform, one 88 dp stop button, Discard. |
| Entry | `entry/{id}` | Media not placed inline, date line, rendered Markdown, tag chips, place. Edit and Delete in the top bar. Voice plays in a row with a waveform; video plays in place. |
| Calendar | `calendar` | Month grid, Monday first; days with entries are filled, today is ringed. Swipe between months. The month's entries listed below. |
| Media | `media` | Filter chips (All, Photos, Videos, Voice) over a three-column grid with date and duration badges. |
| Search | `search` | A field, optional tag and date-range chips, live results with highlighted snippets, and a line saying search runs on the device. |
| Journals | `journals` | Journals with colour, name and count; drag to reorder; add; a row menu with Rename, Colour and Delete. Delete opens a sheet: move the entries to another journal, or delete them too. |
| Tags | `tags` | Tags with counts; tap to filter the journal; Rename and Delete in a row menu. |
| Templates | `templates`, `template/{id}` | List with reorder; the template editor is the entry editor plus a name field. |
| Settings | `settings` | Built from the kit's settings components. Server (address, last sync, waiting to upload), Privacy (encryption key, app lock), Writing (Journals, Tags, Templates, daily reminder and its time), Appearance (theme: System default, Light, Dark), Sync (Wi-Fi only), Disconnect this device (red, confirms). |
| Lock | (overlay) | Shown over everything when app lock is on and the app returns from the background. |

### 10.4 Web layout

Three columns at desk width, collapsing to one at phone width (list, then entry, with a back button).

```
┌────────────┬───────────────────────────┬────────────────────────────────────────────┐
│ Mimmi      │ [ Search…            ] ⌘K │  FRI 18 DECEMBER 2026 · 9:14 PM     Edit ⋯ │
│            │ December 2026             │                                            │
│ + New  ▾   │ 18 FRI  Title of entry    │  Title of the entry                        │
│            │         Two lines of…     │                                            │
│ Journal    │         #family    [img]  │  Body in the reading serif, at a           │
│ Calendar   │ 17 THU  Another entry     │  measure of about 68 characters,           │
│ Media      │         …                 │  with media inline or above.               │
│            │ November 2026             │                                            │
│ TAGS       │ 28 SAT  …                 │  #family  #travel · Home                   │
│ family  12 │                           │                                            │
│ travel   7 │                           │                                            │
│            │                           │                                            │
│ Templates  │                           │                                            │
│ Import     │                           │                                            │
│ Settings   │                           │                                            │
│ Lock       │                           │                                            │
└────────────┴───────────────────────────┴────────────────────────────────────────────┘
   220 px          360 px                     fills, text column max 680 px
```

- The sidebar lists **journals** above the tags: "All entries", then each journal with its colour dot and
  count. Clicking one is the journal switcher; the middle column header shows its name. Managing journals
  (add, rename, colour, reorder, delete) happens in place through a row menu.
- **New ▾** opens the same choices as the phone's sheet: blank, a template, or today's prompt.
- The editor replaces the reading pane: toolbar, textarea, Preview toggle, attachments and tags below. Dropping
  files anywhere on it attaches them.
- Calendar and Media replace the middle and right columns with a full-width grid.
- **Sign in** is two steps on one centred card: access token, then recovery key with a "Remember this browser"
  checkbox. **Import** is a drop zone, the summary, a progress list and the report.
- Keyboard: `N` new entry, `/` or Ctrl/Cmd+K search, `J`/`K` next and previous entry, `E` edit, Esc back.

### 10.5 Rules

- Android screens are stateless composables with a `...Route` wrapper and a ViewModel; colours come from
  `MaterialTheme.colorScheme` / `GrootTheme.colors`, spacing from `S`. No hardcoded values outside `ui/brand/`
  (`pnpm check:tokens`).
- Picking one of several options (lock timeout, reminder time) opens a bottom sheet, never a dropdown (kit rule).
- Touch targets are at least 48 dp on Android and 32 px with visible focus rings on web. Every icon-only
  button has a label. Every text and background pair meets WCAG AA.
- Empty states say what to do next in one line. Errors say what happened and what will be retried.
- Destructive actions (delete entry, delete tag, disconnect) confirm once. Nothing else confirms.
- The same words for the same things in both apps: Journal, Entry, Tags, Templates, Recovery key, Lock.

## 11. Testing

- **Shared vectors (`spec/vectors/`):** records and blobs encrypted by the Android implementation with fixed
  keys and nonces. The Kotlin tests and the TypeScript tests both decrypt them and both must fail the tampered
  ones (a flipped byte, a truncated file, a swapped id). Blob vectors include sizes just under, at and over
  one segment. `packed/` holds JPEGs with their packed form, checked by the web tests and, on a phone or
  emulator, by `./gradlew :app:connectedDebugAndroidTest`.
- **Markdown (`spec/markdown/`):** sample documents and expected structure, checked by both renderers.
- **Server:** `httptest` against a temp directory and real SQLite: revision conflicts, change-log ordering,
  blob idempotency, range requests, auth failures, size limits, the orphan sweep, the security headers.
- **Sync:** `SyncEngine` against an in-process fake of the API: offline edits, 409 handling, a record that
  fails authentication, restore from zero, two clients interleaving. The web sync gets the same cases.
- **Import:** a small synthetic Day One export in the repo (entries with inline photo, video, audio, tags,
  two journals, a missing file) imported twice into a test server; plus a manual run on the real export.
- **UI:** Roborazzi screenshots of each Android screen in the light theme, as the boilerplate already does.

## 12. Later

Tablet two-pane layout if it slips from v1; resumable uploads for very large videos; decrypt-while-streaming
playback; a QR code for moving the key to a new device; key rotation (the `0x01` version byte leaves room);
rollback protection with a signed manifest; a separate lock or key per journal; hiding a journal from "All
entries"; custom prompts; import on Android; voice recording on web; a dark
theme on web; GPS coordinates and a map; offline web app.
