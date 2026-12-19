# Build context is the repo root: docker build -f server/Dockerfile .
# Stage 1 builds the web app into server/webdist; stage 2 builds a static Go binary with it embedded.
FROM --platform=$BUILDPLATFORM node:22-alpine AS web
WORKDIR /src/web
RUN corepack enable
COPY web/package.json web/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY web/ ./
COPY spec/ /src/spec/
RUN pnpm build

FROM --platform=$BUILDPLATFORM golang:1.27-alpine AS server
ARG TARGETOS TARGETARCH
WORKDIR /src/server
COPY server/go.mod server/go.sum ./
RUN go mod download
COPY server/ ./
COPY --from=web /src/server/webdist ./webdist
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags="-s -w" -o /mimmi-server . && mkdir /data

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=server /mimmi-server /mimmi-server
# An empty /data owned by nonroot, so a fresh named volume is writable too.
COPY --from=server --chown=65532:65532 /data /data
USER nonroot
ENV MIMMI_DATA_DIR=/data MIMMI_ADDR=127.0.0.1:8484
VOLUME /data
ENTRYPOINT ["/mimmi-server"]
