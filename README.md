# Mimmi

A private, end-to-end encrypted diary. You write on an Android phone or in a browser; your own server stores only ciphertext.

- What and why: [`PRD.md`](PRD.md)
- How: [`DESIGN.md`](DESIGN.md)
- The formats both clients must agree on (crypto, API, prompts, markdown, test vectors): [`spec/`](spec/README.md)

| Folder | What it is |
| --- | --- |
| `server/` | Go server. Keeps encrypted records and blobs on disk and serves the web app, which is embedded in the binary. |
| `web/` | React + TypeScript web app, built into `server/webdist`. Includes Day One import and export. |
| `mobile/` | Android app (Kotlin, Jetpack Compose), app id `io.nesin.mimmi`. Built on the groot-mobile-app boilerplate. |
| `spec/` | Shared contract and test vectors. Both clients test against them. |

## Run it on your NAS

The server is published as a multi-arch image, `ghcr.io/ashiknesin/mimmi-server`. [`server/compose.yaml`](server/compose.yaml) is a single Portainer stack: a Tailscale sidecar gives the server an HTTPS name on your tailnet (`https://mimmi.<tailnet>.ts.net`), and no port is published to your LAN or the internet.

1. Create a Tailscale auth key, tagged `tag:mimmi`, and a server token:

   ```bash
   openssl rand -base64 32
   ```

2. Create the data folder (for example `/volume1/docker/mimmi`), owned by the user set in `user:` in the compose file.
3. Deploy the stack with `TS_AUTHKEY` and `MIMMI_TOKEN` set as stack environment variables.
4. Open `https://mimmi.<tailnet>.ts.net` from a device on your tailnet, paste the token, and create your diary. **Write down the recovery key.** Nobody, including the server, can open the diary without it.
5. On the phone, install the APK, enter the same server address and token, then the recovery key.

Server settings:

| Variable | Default | Meaning |
| --- | --- | --- |
| `MIMMI_TOKEN` | (required) | Shared bearer token, at least 32 characters. |
| `MIMMI_DATA_DIR` | `/data` | Where records, blobs and the change log live. Back this folder up; it is ciphertext only. |
| `MIMMI_ADDR` | `127.0.0.1:8484` | Listen address. Tailscale serve proxies to it. |
| `MIMMI_MAX_BLOB_BYTES` | `2147483648` | Largest attachment, in bytes. |

## Develop

Requirements: Go (version in `server/go.mod`), Node 22 with pnpm, and JDK 21 plus the Android SDK for the app.

```bash
cd web && pnpm install && pnpm test && pnpm build
```

```bash
cd server && MIMMI_TOKEN=$(openssl rand -base64 32) MIMMI_DATA_DIR=./data go run .
```

```bash
cd web && pnpm dev
```

`pnpm dev` serves the web app with hot reload and proxies `/v1` to the server on port 8484.

```bash
cd mobile && pnpm install && pnpm check
```

```bash
cd mobile/android && ./gradlew assembleDebug
```

To build the server image locally (the build context is the repository root):

```bash
docker build -f server/Dockerfile -t mimmi-server .
```

CI has no Docker engine, so it builds the same image with `server/build-image.sh` (Go and [crane](https://github.com/google/go-containerregistry/tree/main/cmd/crane), no Docker):

```bash
server/build-image.sh ghcr.io/ashiknesin/mimmi-server dev
```

### Cross-client tests

`spec/vectors/` holds encrypted records, blobs and recovery keys written by the Android code. The web tests (`web/src/crypto/crypto.test.ts`) and the Android `VectorsTest` both decrypt them, so a format change on either side fails CI. To regenerate them after an intended format change, run the Android tests with `MIMMI_WRITE_VECTORS=1`.

`LiveServerTest` (Android) runs against a real server when `MIMMI_E2E_URL`, `MIMMI_E2E_TOKEN` and `MIMMI_E2E_KEY` are set, and is skipped otherwise.

## CI and releases

Workflows run on the self-hosted `tiny-ci` runners.

- [`ci.yml`](.github/workflows/ci.yml) runs on pull requests and on `main`:
  - the server tests (with and without the embedded web app), the web tests, and the web build;
  - the Android repo checks, lint, unit tests, and the debug APK.

  On `main` and on `v*` tags it also builds the server image for amd64 and arm64 and pushes it to `ghcr.io/ashiknesin/mimmi-server` (`latest` from `main`, the version from a tag).
- [`mobile-release-hub.yml`](.github/workflows/mobile-release-hub.yml) builds the signed release APK and publishes it to the release hub's direct channel. It signs in with the job's GitHub OIDC token, so the repo stores no secret.
  - One-time setup is in the comment at the top of the workflow: register the app, add the keyless grant, and set the `RELEASE_HUB_URL` repo variable.
  - To release, bump `VERSION_CODE` in `mobile/android/version.properties` and merge to `main`. You can also run it by hand from the Actions tab.
