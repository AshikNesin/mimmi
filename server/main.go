// Command mimmi-server stores Mimmi's encrypted records and media and serves the web app.
// It never holds a key: everything it stores is ciphertext. See DESIGN.md §5.
package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"
)

func env(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}

func main() {
	logger := log.New(os.Stdout, "", log.LstdFlags|log.LUTC)

	token := os.Getenv("MIMMI_TOKEN")
	if len(token) < 32 {
		logger.Fatal("MIMMI_TOKEN must be set to at least 32 characters (openssl rand -base64 32)")
	}
	maxBlob, err := strconv.ParseInt(env("MIMMI_MAX_BLOB_BYTES", "2147483648"), 10, 64)
	if err != nil || maxBlob <= 0 {
		logger.Fatal("MIMMI_MAX_BLOB_BYTES must be a positive number of bytes")
	}
	dir := env("MIMMI_DATA_DIR", "/data")
	addr := env("MIMMI_ADDR", "127.0.0.1:8484")

	tsc, err := tsConfigFromEnv(os.Getenv, dir)
	if err != nil {
		logger.Fatal(err)
	}

	store, err := OpenStore(dir)
	if err != nil {
		logger.Fatalf("open data dir: %v", err)
	}
	defer store.Close()

	srv := &Server{store: store, token: []byte(token), maxBlob: maxBlob, web: webHandler(), logger: logger}
	httpServer := &http.Server{
		Addr:              addr,
		Handler:           srv.Routes(),
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       2 * time.Minute,
		ErrorLog:          logger,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go func() {
		sweep := func() {
			if n, err := store.Sweep(7 * 24 * time.Hour); err != nil {
				logger.Printf("sweep: %v", err)
			} else if n > 0 {
				logger.Printf("sweep: removed %d unreferenced blobs", n)
			}
		}
		sweep()
		t := time.NewTicker(24 * time.Hour)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				sweep()
			}
		}
	}()

	var node *tailnetNode
	if tsc.On {
		node, err = startTailnet(ctx, tsc, httpServer.Handler, logger)
		if err != nil {
			logger.Fatal(err)
		}
		logger.Printf("tailscale: joining the tailnet as %q, state in %s", tsc.Hostname, tsc.Dir)
	}

	go func() {
		logger.Printf("mimmi-server listening on %s, data in %s", addr, dir)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			logger.Fatalf("listen: %v", err)
		}
	}()
	<-ctx.Done()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	httpServer.Shutdown(shutdownCtx)
	if node != nil {
		node.Shutdown(shutdownCtx)
	}
}
