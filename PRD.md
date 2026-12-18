# Mimmi: product requirements

A private diary for one person. An Android app and a web app for writing and reading, and a small Go server on
a Synology NAS that stores only ciphertext. The name is **Mimmi**; the Android application id is
`io.nesin.mimmi`.

- Status: draft 5, 18 Dec 2026
- Build order: the Android app and server first, then the web app, then Day One import
- Companion docs: [DESIGN.md](DESIGN.md) (architecture, encryption, sync, UI)
- Prototype (Android, first-draft scope): https://claude.ai/artifact/XZA5C5vuyyDDhCkikF6rez

## 1. Problem

I want to journal the way Day One lets me (quick text, a photo, a video clip, a voice note, on the phone or at
a desk), but I do not want my diary on someone else's servers. Existing self-hosted options are either note
apps without a real journal experience, or they store plaintext on the server, so a NAS compromise or a stolen
backup exposes everything. And my existing entries are in Day One.

## 2. Goals

1. **Capture is fast.** From app open to typing, or to a recording voice note, in two taps.
2. **Nothing readable leaves my devices.** Entries and media are end-to-end encrypted. The NAS, its backups and
   the network only ever see ciphertext.
3. **It runs on my NAS with no upkeep.** One container, one data folder, one environment variable. The web app
   is served by the same container.
4. **It feels good.** A journal I want to open: a calm timeline, a clean editor, good typography, formatting
   when I want it.
5. **It works offline on the phone.** Writing never waits for the network; sync catches up later.
6. **Phone and browser.** The same diary on Android and in a desktop browser.
7. **My Day One history comes with me.**

## 3. Non-goals (v1)

- iOS or native desktop clients.
- Multiple users or shared journals.
- A separate key or lock per journal. All journals are protected by the one recovery key.
- Streaks and AI features.
- A dark theme on web. The web app is light only for now; Android has light and dark.
- Offline use of the web app. It needs the server; the phone is the offline client.
- Video transcoding. Videos are stored and played as recorded.
- Importing from anything other than Day One.
- Password-based account recovery. There is a recovery key and nothing else.

**Search and thumbnails exist, but not on the server.** Because the server cannot read anything, search runs
on the phone and in the browser over decrypted entries, and thumbnails are made by whichever client adds the
media. The features are the same as in a normal app; only where they run differs. See DESIGN.md §4.7 for the
alternative (server-side search by giving up end-to-end encryption) and why it is not chosen.

## 4. User

One person: the owner of the NAS. Technical enough to run a container and keep a recovery key in a password
manager. Writes mostly on one Android phone, also uses an Android tablet, and reads, searches and writes
longer entries in a desktop browser. Every device is on the owner's Tailscale network.

## 5. Scope

Priorities: **P0** ships in v1, **P1** ships in v1 if cheap, **P2** is later. "Both" means Android and web.

### 5.1 Entries

| # | Requirement | Where | Pri |
|---|---|---|---|
| E1 | Create, edit and delete an entry. The first line is the title; the rest is the body. | Both | P0 |
| E2 | Attach photos: the system camera or the photo picker on Android, a file picker or drag and drop on web. | Both | P0 |
| E3 | Attach a video: record or pick on Android, pick a file on web. | Both | P0 |
| E4 | Record a voice note in the app with a timer and a stop button. | Android P0, web P1 | |
| E5 | An entry can hold text plus any number of attachments. A media-only entry is valid. | Both | P0 |
| E6 | Each entry records when it was written and the time zone. The date and time can be changed. | Both | P0 |
| E7 | A draft survives the app being killed or the tab being closed. | Both | P0 |
| E8 | A free-text place label on an entry ("Home"), with recent labels offered. No GPS, no geocoding. | Both | P1 |
| E9 | Deleting asks once, then removes the entry and its media everywhere. | Both | P0 |
| E10 | Every entry belongs to exactly one journal, and can be moved to another. | Both | P0 |

### 5.1a Journals

| # | Requirement | Where | Pri |
|---|---|---|---|
| J1 | **More than one journal.** Create, rename, reorder and delete journals. Each has a name and a colour. | Both | P0 |
| J2 | One journal, "Journal", exists after setup. There is always at least one. | Both | P0 |
| J3 | A journal switcher: one journal at a time, or "All entries". The journal timeline, calendar and media grid follow it. | Both | P0 |
| J4 | A new entry goes into the journal being viewed (from "All entries", the last one written in). The editor shows the journal and lets it be changed. | Both | P0 |
| J5 | In "All entries", each entry shows which journal it is in (a colour dot and name). | Both | P0 |
| J6 | Deleting a journal asks whether to move its entries to another journal or delete them with it, and says how many there are. | Both | P0 |
| J7 | Journals, their names and which entry is in which are encrypted like everything else and sync across devices. | Both | P0 |
| J8 | Hide a journal from "All entries", looking back and the prompt reminder (for one I rarely want to see). | Both | P2 |

### 5.2 Writing: rich text, tags, templates, prompts

| # | Requirement | Where | Pri |
|---|---|---|---|
| W1 | **Rich text stored as Markdown.** Headings, bold, italic, strikethrough, bulleted and numbered lists, checklists, quotes, links, inline code, code blocks, dividers. | Both | P0 |
| W2 | **Formatting toolbar** in the editor that applies formatting to the selection, so Markdown never has to be typed by hand. | Both | P0 |
| W2a | The editor styles formatting as you type (bold looks bold, headings look larger) while keeping the markers visible. The web editor has a Preview toggle instead. | Android | P1 |
| W3 | **Rendered view.** Reading an entry shows formatted text, never raw Markdown. Checklist boxes can be ticked from the reading view. | Both | P0 |
| W4 | Attachments can sit inline at a chosen point in the text; those not placed inline appear at the top. | Both | P1 |
| W5 | **Tags.** Add and remove tags on an entry, with existing tags suggested. Filter the journal by tag. A tag list with counts. Rename or delete a tag across all entries. | Both | P0 |
| W6 | **Templates.** Save a named template (Markdown body plus default tags and an optional default journal). Start a new entry from a template. Create, edit and delete templates. Templates sync between phone and web. | Both | P0 |
| W7 | Three starter templates on first run: Daily note, Gratitude, Weekly review. Deletable. | Both | P1 |
| W8 | **Prompts.** A built-in set of writing prompts, shipped in the app. The journal shows one prompt a day; tapping it starts an entry with the prompt as its opening line. Shuffle for another. | Both | P0 |
| W9 | A daily reminder notification at a chosen time, showing that day's prompt. Local only, no push service. | Android | P1 |
| W10 | Add my own prompts, synced like templates. | Both | P2 |

### 5.3 Browse

| # | Requirement | Where | Pri |
|---|---|---|---|
| B1 | Journal: a timeline of entries, newest first, grouped by month, with day, title, preview, tags and a thumbnail, for the selected journal or all of them. | Both | P0 |
| B2 | Entry view: media, title and formatted body in a reading typeface. Photos open full size; video and voice play inline. | Both | P0 |
| B3 | Calendar: a month grid marking days that have entries; tap a day to open it. | Both | P0 |
| B4 | Media: a grid of all photos, videos and voice notes, filterable by kind. | Both | P1 |
| B5 | Search: full-text search over titles, bodies, tags and places, across all journals by default, combinable with a journal, a tag and a date range. | Both | P0 |
| B6 | Looking back: a card for entries from this day in earlier years. | Both | P1 |

### 5.4 Web app

| # | Requirement | Pri |
|---|---|---|
| A1 | Served by the Mimmi server at its own address. No separate hosting, no build step for the owner. | P0 |
| A2 | Sign in with the access token, then unlock with the recovery key. The browser remembers both on that computer until "Lock" or "Forget this browser". | P0 |
| A3 | Everything in §5.1 to §5.3 marked Both: read, search, write, edit, tag, attach, templates, prompts. | P0 |
| A4 | A desktop layout: sidebar, entry list and reading pane side by side, with keyboard shortcuts for new entry, search and formatting. Usable on a phone-width browser too. | P0 |
| A5 | Decryption happens in the browser. The server never receives the key or any plaintext from the web app either. | P0 |
| A6 | Served over HTTPS on the tailnet address (browsers only allow the needed cryptography on secure pages). | P0 |

### 5.5 Import and export

| # | Requirement | Pri |
|---|---|---|
| I1 | **Import from Day One** in the web app: drop a Day One JSON export (`.zip`), see a summary (journals, entries, photos, videos, audio), then import. | P0 |
| I2 | Imported entries keep their text and formatting, original date and time zone, tags, place name, photos, videos and audio, and inline media positions. | P0 |
| I3 | Importing the same export twice does not duplicate entries. | P0 |
| I4 | An export with several journals imports all of them; each becomes a Mimmi journal of the same name (reusing one that already has that name). | P0 |
| I5 | The import reports anything it could not bring over (missing media files, unsupported items) per entry. | P0 |
| I6 | Day One data Mimmi has no place for (weather, step count, coordinates, starred) is kept inside the encrypted entry so nothing is lost and a later version can use it. | P1 |
| I7 | Export: write the whole diary, decrypted, as a zip of Markdown files plus media, from the web app. | P1 |
| I8 | Import on Android. | P2 |

### 5.6 Sync and server

| # | Requirement | Pri |
|---|---|---|
| S1 | On Android everything is saved locally first. The app is fully usable with no network. | P0 |
| S2 | Text syncs in the background as soon as there is a connection. | P0 |
| S3 | Media uploads in the background, on Wi-Fi only by default (switchable). | P0 |
| S4 | A fresh install or a new browser restores the whole diary with the address, the access token and the recovery key. Text and thumbnails first; full media when opened. | P0 |
| S5 | Both apps show sync state plainly: synced, how many items are waiting, or what went wrong. | P0 |
| S6 | **Any number of devices** (phone, tablet, browsers) share one diary. Two of them editing the same entry never lose text: the later save wins and the other version is kept as a separate entry. | P0 |
| S7 | An edit made in the browser shows up on the phone at its next sync, and the other way round, without a manual refresh. | P0 |
| S8 | The server is one Go binary in one container, configured by environment variables, storing everything under one folder, with the web app built in. | P0 |
| S8a | **One Portainer stack.** Deploying is pasting one compose file into the existing Portainer and filling in two values (the access token and a Tailscale auth key). No SSH, no DSM settings, no reverse proxy, no files to place on the NAS. Updating is "pull and redeploy" in Portainer. | P0 |
| S9 | **Tailscale only.** The server is reachable only from the owner's tailnet: not from the LAN, not from the internet. | P0 |
| S10 | The Android app runs on tablets. A two-pane layout (list beside the open entry) on wide screens. | P1 |

### 5.7 Security and privacy

| # | Requirement | Pri |
|---|---|---|
| P1 | Entries, journals, tags, templates, attachments and thumbnails are encrypted on the device with a key the server never receives. | P0 |
| P2 | The encryption key is generated on the first device. Onboarding shows it once as a recovery key and will not continue until the user confirms they saved it. It can be viewed again in Settings on Android. | P0 |
| P3 | The server authenticates every request with a long random access token, entered once per device. There is no username or password: the token is the sign-in, and the recovery key is what decrypts. | P0 |
| P4 | Both apps use HTTPS only, to the server's tailnet address. | P0 |
| P5 | App lock on Android: fingerprint, face or screen lock to open; contents hidden from the recents screen and screenshots while it is on. | P0 |
| P6 | Web: a Lock button, automatic lock after a period of inactivity, and "Forget this browser" which removes the key and the cached data. | P0 |
| P7 | Captured media on Android is written to app-private storage and never appears in the gallery unless exported. | P0 |
| P8 | No analytics, crash reporting, ads or third-party network calls. Each app talks to one host: the user's server. The web app loads no script, font or image from anywhere else. | P0 |
| P9 | The Android app is excluded from cloud backup and device transfer. | P0 |
| P10 | Server logs never contain request bodies or the token. | P0 |

What the server can still see, stated honestly: how many records exist, how big each one and each attachment
is, when each was uploaded or changed, and which attachments belong to which record. It cannot see text,
titles, tags, places, dates written, media content or media type, and it cannot tell an entry from a template or a journal, so it does not know how many journals there
are or what is in them.

The web app is the weaker of the two clients by nature: its code is delivered by the server each time, so
whoever controls the server could serve a version that leaks the key. On a NAS the owner runs, that is the
owner. The Android app does not have this property. DESIGN.md §4.6 covers it.

## 6. Experience requirements

- **Two taps to capture** on the phone: the + button opens a sheet with Write, Voice note, Photo and Video,
  and a row of templates.
- **The editor is a blank page.** A date, Done, the text, one formatting row above the keyboard, and one row for
  attachments, tags and place.
- **Saving never blocks.** Done returns to the journal at once; upload happens behind it.
- **Light theme only**, on both apps.
- **One look across both apps:** the same colours, type and wording, so the web app reads as the same product
  at desk size, not a different one.
- **Accessible.** Touch targets of 48 dp on Android, full keyboard operation on web, AA contrast, screen reader
  labels on every control, font scaling honoured.
- **Small.** The Android download stays within the boilerplate's 3 MB budget; the web app's first load stays
  under 300 KB compressed, with the importer loaded only when used.

## 7. Platform and constraints

- **Android app:** Kotlin and Jetpack Compose, created from the groot-mobile-app boilerplate (the same base as
  the tiny-agents Android app), Android only. The kit's theme, tokens and settings components are used as is.
- **Web app:** TypeScript and React, built to static files and embedded in the server binary. Recent Chrome,
  Edge, Firefox and Safari.
- **Server:** Go, standard library HTTP, SQLite for metadata, plain files for encrypted media. Runs in Synology
  Container Manager on amd64 or arm64.
- **Dependencies are added only when needed.** The planned list and the reason for each is in DESIGN.md §2.
- **Network: Tailscale only.** Mimmi joins the tailnet as its own machine, `https://mimmi.<tailnet>.ts.net`, with
  Tailscale's own HTTPS certificate. It publishes no port on the NAS, so it cannot be reached from the LAN. Every device needs Tailscale signed in to sync; the phone keeps working
  offline without it. Mimmi ships no TLS or tunnelling of its own.
- **Single video cap: 2 GB.**

## 8. Success criteria

- I write in it at least five days a week for a month after v1, and stop using Day One.
- My full Day One export imports with every entry, and a spot check of 20 entries (including ones with inline
  photos, video and audio) matches the originals.
- Wiping the phone and restoring from the NAS with the recovery key brings back every entry and attachment.
- Reading the server's data folder and database shows no plaintext: no titles, no text, no tags, no playable media.
- An entry written in the browser is on the phone within a minute when both are online.
- Search over the whole diary answers in under 200 ms on both apps.
- The server runs for a month on the NAS without being touched.

## 9. Milestones

| # | Deliverable | Done when |
|---|---|---|
| M1 | Server, Android onboarding, key, text entries, sync | A text entry written offline appears on a second install after restore |
| M2 | Photos, voice notes, video on Android | Each kind can be captured, viewed, synced and restored |
| M3 | Journals, Markdown editor and rendering, tags, calendar, media grid, search, app lock on Android | §5.1a, §5.2 W1 to W5 and §5.3 work on the phone |
| M4 | Templates, prompts, reminder, looking back, tablet layout, polish on Android | **The Android app is complete**: every Android P0 and P1 item is done, and it syncs between a phone and a tablet |
| M5 | Web app: sign in, unlock, read, search, write, attach, tags, templates, prompts | An entry round-trips phone to browser and back, media included |
| M6 | Day One import, export | My real export imports cleanly, twice, with no duplicates |

The Android app is finished before the web app starts. The formats both will share (§4 and `spec/` in
DESIGN.md) are fixed during M1 to M3, so the web app is a second client of something already proven.

## 10. Risks

| Risk | Mitigation |
|---|---|
| Recovery key lost along with every signed-in device: the diary is gone for good. | Forced confirmation at onboarding; key viewable in Android Settings; a reminder card until an export exists. |
| Two clients must encrypt and decrypt identically (Kotlin and TypeScript). | One written format, one shared set of test vectors that both test suites must pass, generated by the Android implementation. |
| The web app's code comes from the server. | Stated above; strict content security policy, no third-party code at runtime, and the phone stays the trusted client. |
| Some media will not play in every browser (HEVC video, HEIC photos from a phone or from Day One). | The client that adds a HEIC photo also stores a JPEG display copy. Unplayable video shows its poster with a download button. No server transcoding. |
| Very large videos in the browser (memory, slow encryption). | The browser encrypts and decrypts in 1 MB pieces; above a size limit it offers download instead of inline play. |
| Day One's export has shapes I have not seen (old entries, odd attachments). | The importer never fails the whole run: per-entry report, unknown fields preserved, safe to re-run after a fix. |
| Markdown renders differently on phone and web. | Both follow CommonMark plus the same two extensions (strikethrough, checklists); a shared set of sample entries is rendered and compared in both test suites. |
| Large videos on a slow uplink stall the phone's upload queue. | Media uploads are independent of text and of each other, Wi-Fi only by default, retried with backoff. |
| A bug in hand-written crypto. | Entries use the platforms' own AES-GCM. Media uses Tink's streaming format on Android; the browser implements that same published format on WebCrypto and must pass Tink-generated vectors. |
| The NAS dies. | The data folder is plain files plus one SQLite file: back it up with Hyper Backup. Backups are ciphertext. |

## 11. Open questions

1. **Search and end-to-end encryption.** This draft keeps end-to-end encryption and runs search in the phone
   and the browser. If you meant real server-side search and thumbnails, that means the server holds the key
   and the diary is no longer end-to-end encrypted. Say so and I will rewrite §5.7 and DESIGN.md §4 that way.
2. Roughly how large is your Day One export (entries, and gigabytes of media)? It sets how much care the
   importer's progress and resume need.
