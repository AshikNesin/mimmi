# Mimmi

A private, end-to-end encrypted diary. You write on an Android phone or in a browser; your own server stores only ciphertext.

<table>
  <tr>
    <td><img src="docs/screenshots/journal.png" width="200" alt="Journal timeline with a prompt of the day and entries grouped by month"></td>
    <td><img src="docs/screenshots/entry.png" width="200" alt="An open entry with a photo, formatted text, a checklist, tags and a place"></td>
    <td><img src="docs/screenshots/editor.png" width="200" alt="The editor with a formatting toolbar"></td>
    <td><img src="docs/screenshots/search.png" width="200" alt="Search results with matches highlighted"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/calendar.png" width="200" alt="Calendar month with days that have entries marked"></td>
    <td><img src="docs/screenshots/journal_dark.png" width="200" alt="Journal timeline in the dark theme"></td>
    <td><img src="docs/screenshots/entry_dark.png" width="200" alt="An open entry in the dark theme"></td>
  </tr>
</table>

<sub>Screenshots are of the Android app with made-up sample entries. They are rendered by [`ReadmeScreenshotsTest`](mobile/android/app/src/test/kotlin/groot/mobile/ReadmeScreenshotsTest.kt).</sub>

## Features

- **Fast capture.** Two taps from opening the app to typing, taking a photo or video, or recording a voice note.
- **Entries with media.** Text plus any number of photos, videos and voice notes, placed inline or at the top. A place label, and an editable date and time zone.
- **Rich text stored as Markdown.** Headings, lists, checklists, quotes, links and code, applied from a toolbar. The reading view renders it, and checklist boxes can be ticked there.
- **Several journals.** Each has a name and a colour. Look at one journal or at all entries together.
- **Tags, templates and prompts.** Tag suggestions and a tag list with counts. Templates for recurring entries (daily note, gratitude, weekly review to start with). A writing prompt each day, with an optional reminder on Android.
- **Browse.** A timeline grouped by month, a calendar, a media grid, and "looking back" at this day in earlier years.
- **Search.** Full text over titles, bodies, tags and places, combinable with a journal, a tag and a date range. It runs on the device, because the server cannot read anything.
- **Offline on the phone.** Everything is saved locally first and syncs in the background. Any number of phones, tablets and browsers share one diary.
- **Android and web.** The Android app has light and dark themes and a two-pane layout on tablets. The web app is served by the same server and has a desktop layout with keyboard shortcuts.
- **Day One import and export.** The web app imports a Day One JSON export, including media and multiple journals, and can export the whole diary as Markdown plus media.

## How it works

Mimmi has three parts: a small Go server, an Android app and a web app. The server keeps encrypted records and encrypted files on disk and serves the web app. The apps do all the reading and writing.

**Privacy model**

- **End-to-end encrypted.** Entries, journals, tags, templates, photos, videos, voice notes and thumbnails are encrypted on your device before they are sent. The server never receives the key or any plaintext.
- **One key, made on your first device.** It is shown once as a recovery key, and setup does not continue until you confirm you saved it. You can view it again in the Android settings. There is no password and nothing to reset: without the recovery key, nobody can open the diary, including the server.
- **Access token.** The server checks a long random token on every request. The token gets a device in; the recovery key decrypts.
- **Tailscale only.** The server joins your tailnet as its own machine and publishes no port, so it cannot be reached from your LAN or the internet.
- **No third parties.** No analytics, crash reporting or ads. Each app talks only to your server.
- **What the server can see.** How many records there are, their sizes, when they changed, and which files belong to which record. Not text, titles, tags, places, dates written, or what a file contains.
- **On the phone.** Optional app lock (fingerprint, face or screen lock), contents hidden from the recents screen while it is on, captured media kept out of the gallery, and no cloud backup.

The web app's code is delivered by the server each time, so whoever controls the server could serve a version that leaks the key. On a NAS you run, that is you. The Android app does not have this property.

Records use AES-256-GCM. Media uses the Tink AES-256-GCM-HKDF streaming format, so large videos are encrypted in constant memory. The details are in [`DESIGN.md`](DESIGN.md) §4 and [`spec/`](spec/README.md).

## Run it on your NAS

The server is published as a multi-arch image, `ghcr.io/ashiknesin/mimmi-server`. [`server/compose.yaml`](server/compose.yaml) is a single Portainer stack with one container. The server has Tailscale built in (`tsnet`): it joins your tailnet as its own machine, `mimmi`, and serves HTTPS at `https://mimmi.<tailnet>.ts.net` with a Tailscale certificate. No port is published to your LAN or the internet.

1. In the Tailscale admin console, turn on MagicDNS and HTTPS certificates. Create an auth key tagged `tag:mimmi`, and a server token:

   ```bash
   openssl rand -base64 32
   ```

2. Create the data folder (`/volume1/docker/mimmi`) and the Tailscale state folder (`/volume1/docker/mimmi-tailscale`), both owned by the user set in `user:` in the compose file.
3. Deploy the stack with `TS_AUTHKEY` and `MIMMI_TOKEN` set as stack environment variables.
4. Open `https://mimmi.<tailnet>.ts.net` from a device on your tailnet, paste the token, and create your diary. **Write down the recovery key.** Nobody, including the server, can open the diary without it.
5. On the phone, install the APK, enter the same server address and token, then the recovery key.

To update, pull the new image and redeploy the stack.

### Server settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `MIMMI_TOKEN` | (required) | Shared bearer token, at least 32 characters. |
| `MIMMI_DATA_DIR` | `/data` | Where records, blobs and the change log live. Back this folder up; it is ciphertext only. |
| `MIMMI_ADDR` | `127.0.0.1:8484` | Plain-HTTP listen address, on loopback for local checks. |
| `TS_AUTHKEY` | (none) | Tailscale auth key, used once to join. Without it, the log prints a sign-in link instead. |
| `MIMMI_TS_STATE_DIR` | `$MIMMI_DATA_DIR/tailscale` | The machine's tailnet identity. Keep it across restarts; keep it out of backups you store elsewhere. |
| `MIMMI_TAILSCALE` | `1` | `0` runs without Tailscale, for local development only. |
| `MIMMI_MAX_BLOB_BYTES` | `2147483648` | Largest attachment, in bytes. |

## Develop

Requirements: Go (version in `server/go.mod`), Node 22 with pnpm, and JDK 21 plus the Android SDK for the app.

Web app tests and build:

```bash
cd web && pnpm install && pnpm test && pnpm build
```

Server, without Tailscale:

```bash
cd server && MIMMI_TAILSCALE=0 MIMMI_TOKEN=$(openssl rand -base64 32) MIMMI_DATA_DIR=./data go run .
```

Web app with hot reload (proxies `/v1` to the server on port 8484):

```bash
cd web && pnpm dev
```

Android repo checks, then a debug APK:

```bash
cd mobile && pnpm install && pnpm check
```

```bash
cd mobile/android && ./gradlew assembleDebug
```

Server image, built locally (the build context is the repository root):

```bash
docker build -f server/Dockerfile -t mimmi-server .
```

### Cross-client tests

`spec/vectors/` holds encrypted records, blobs and recovery keys written by the Android code. The web tests (`web/src/crypto/crypto.test.ts`) and the Android `VectorsTest` both decrypt them, so a format change on either side fails CI. To regenerate them after an intended format change, run the Android tests with `MIMMI_WRITE_VECTORS=1`.

`LiveServerTest` (Android) runs against a real server when `MIMMI_E2E_URL`, `MIMMI_E2E_TOKEN` and `MIMMI_E2E_KEY` are set, and is skipped otherwise.

### Screenshots

The images above come from `ReadmeScreenshotsTest`, a Roborazzi (Robolectric) test that seeds the app's local store with sample entries and renders the screens. It runs only when recording:

```bash
cd mobile && pnpm screenshots
```

The PNGs are written to `mobile/android/app/build/outputs/roborazzi/readme/`. Copy the ones you want into `docs/screenshots/`.

## CI and releases

Workflows run on the self-hosted `tiny-ci` runners.

- [`ci.yml`](.github/workflows/ci.yml) runs on pull requests and on `main`:
  - the server tests (with and without the embedded web app), the web tests, and the web build;
  - the Android repo checks, lint, unit tests, and the debug APK.

  On `main` and on `v*` tags it also builds the server image for amd64 and arm64 and pushes it to `ghcr.io/ashiknesin/mimmi-server` (`latest` from `main`, the version from a tag).
- [`mobile-release-hub.yml`](.github/workflows/mobile-release-hub.yml) builds the signed release APK and publishes it to the release hub's direct channel. It signs in with the job's GitHub OIDC token, so the repo stores no secret.
  - One-time setup is in the comment at the top of the workflow: register the app, add the keyless grant, and set the `RELEASE_HUB_URL` repo variable.
  - To release, bump `VERSION_CODE` in `mobile/android/version.properties` and merge to `main`. You can also run it by hand from the Actions tab.

## Repository layout

| Folder | What it is |
| --- | --- |
| `server/` | Go server. Keeps encrypted records and blobs on disk and serves the web app, which is embedded in the binary. |
| `web/` | React + TypeScript web app, built into `server/webdist`. Includes Day One import and export. |
| `mobile/` | Android app (Kotlin, Jetpack Compose), app id `io.nesin.mimmi`. Built on the groot-mobile-app boilerplate. |
| `spec/` | Shared contract and test vectors: crypto, API, prompts, Markdown. Both clients test against them. |
| `docs/screenshots/` | The images in this README. |

More detail:

- What and why: [`PRD.md`](PRD.md)
- How: [`DESIGN.md`](DESIGN.md)
- The formats both clients must agree on (crypto, API, prompts, markdown, test vectors): [`spec/`](spec/README.md)
