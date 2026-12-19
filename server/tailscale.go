package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"tailscale.com/tsnet"
)

// tsConfig is the embedded Tailscale node's configuration (DESIGN.md §4.6).
// With it on, mimmi-server joins the tailnet as its own machine and serves
// HTTPS on https://<hostname>.<tailnet>.ts.net: no sidecar container, no
// published port.
type tsConfig struct {
	On       bool
	Hostname string // the machine name in the tailnet
	Dir      string // node state: its identity on the tailnet
	AuthKey  string // used once, to join; ignored once Dir holds a node
	Verbose  bool   // pass tsnet's own logs through
}

func tsConfigFromEnv(getenv func(string) string, dataDir string) (tsConfig, error) {
	c := tsConfig{
		Hostname: getenv("MIMMI_TS_HOSTNAME"),
		Dir:      getenv("MIMMI_TS_STATE_DIR"),
		AuthKey:  getenv("TS_AUTHKEY"),
	}
	on, err := envBool(getenv("MIMMI_TAILSCALE"))
	if err != nil {
		return c, fmt.Errorf("MIMMI_TAILSCALE: %w", err)
	}
	c.On = on
	if c.Verbose, err = envBool(getenv("MIMMI_TS_VERBOSE")); err != nil {
		return c, fmt.Errorf("MIMMI_TS_VERBOSE: %w", err)
	}
	if c.Hostname == "" {
		c.Hostname = "mimmi"
	}
	if c.Dir == "" {
		c.Dir = filepath.Join(dataDir, "tailscale")
	}
	return c, nil
}

func envBool(v string) (bool, error) {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "", "0", "false", "off", "no":
		return false, nil
	case "1", "true", "on", "yes":
		return true, nil
	}
	return false, fmt.Errorf("%q is not on or off", v)
}

// tailnetNode runs the embedded node and the HTTPS server on it.
type tailnetNode struct {
	ts     *tsnet.Server
	logger *log.Logger

	mu      sync.Mutex
	servers []*http.Server
}

// startTailnet starts the node and serves handler on :443 (HTTPS with the
// tailnet's certificate) and a redirect to it on :80. It returns at once;
// joining, which may wait for a login, happens in the background, and the
// login link is logged.
func startTailnet(ctx context.Context, c tsConfig, handler http.Handler, logger *log.Logger) (*tailnetNode, error) {
	ts := &tsnet.Server{
		Hostname: c.Hostname,
		Dir:      c.Dir,
		AuthKey:  c.AuthKey,
		UserLogf: func(format string, args ...any) { logger.Printf("tailscale: "+format, args...) },
		Logf:     func(string, ...any) {},
	}
	if c.Verbose {
		ts.Logf = func(format string, args ...any) { logger.Printf("tsnet: "+format, args...) }
	}
	if err := ts.Start(); err != nil {
		return nil, fmt.Errorf("start tailscale: %w", err)
	}
	n := &tailnetNode{ts: ts, logger: logger}

	go func() {
		st, err := ts.Up(ctx)
		if err != nil {
			if ctx.Err() == nil {
				logger.Printf("tailscale: could not join the tailnet: %v", err)
			}
			return
		}
		domain := strings.TrimSuffix(st.Self.DNSName, ".")
		if len(st.CertDomains) > 0 {
			domain = st.CertDomains[0]
		}
		// ListenTLS needs MagicDNS and HTTPS turned on for the tailnet.
		// The apps need HTTPS (the browser runs the cryptography only in
		// a secure context), so without it Mimmi is not usable on the tailnet.
		tlsLn, err := ts.ListenTLS("tcp", ":443")
		if err != nil {
			logger.Printf("tailscale: cannot serve HTTPS on the tailnet: %v", err)
			return
		}
		plainLn, err := ts.Listen("tcp", ":80")
		if err != nil {
			tlsLn.Close()
			logger.Printf("tailscale: cannot listen on port 80: %v", err)
			return
		}
		n.serve(tlsLn, handler)
		n.serve(plainLn, redirectToHTTPS(domain))
		logger.Printf("tailscale: serving https://%s", domain)
	}()
	return n, nil
}

func (n *tailnetNode) serve(ln net.Listener, h http.Handler) {
	srv := &http.Server{
		Handler:           h,
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       2 * time.Minute,
		ErrorLog:          n.logger,
	}
	n.mu.Lock()
	n.servers = append(n.servers, srv)
	n.mu.Unlock()
	go func() {
		if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			n.logger.Printf("tailscale: serve: %v", err)
		}
	}()
}

// Shutdown stops the tailnet servers, then the node.
func (n *tailnetNode) Shutdown(ctx context.Context) {
	n.mu.Lock()
	servers := n.servers
	n.mu.Unlock()
	for _, s := range servers {
		s.Shutdown(ctx)
	}
	n.ts.Close()
}

// redirectToHTTPS sends plain-HTTP requests on the tailnet to the HTTPS name.
func redirectToHTTPS(domain string) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, "https://"+domain+r.URL.RequestURI(), http.StatusMovedPermanently)
	})
}
