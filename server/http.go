package main

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"
)

const maxRecordBody = 1 << 20 // 1 MiB

type Server struct {
	store   *Store
	token   []byte
	maxBlob int64
	web     http.Handler
	logger  *log.Logger
}

func (s *Server) Routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { w.Write([]byte("ok\n")) })

	api := http.NewServeMux()
	api.HandleFunc("GET /v1/vault", s.getVault)
	api.HandleFunc("PUT /v1/vault", s.putVault)
	api.HandleFunc("GET /v1/changes", s.getChanges)
	api.HandleFunc("PUT /v1/records/{id}", s.putRecord)
	api.HandleFunc("DELETE /v1/records/{id}", s.deleteRecord)
	api.HandleFunc("PUT /v1/blobs/{id}", s.putBlob)
	api.HandleFunc("HEAD /v1/blobs/{id}", s.headBlob)
	api.HandleFunc("GET /v1/blobs/{id}", s.getBlob)
	api.HandleFunc("/v1/", func(w http.ResponseWriter, r *http.Request) { jsonError(w, http.StatusNotFound, "not_found") })
	mux.Handle("/v1/", s.auth(api))
	mux.Handle("/", s.web)
	return s.logRequests(securityHeaders(mux))
}

// --- middleware ---

func (s *Server) auth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := r.Header.Get("Authorization")
		got, ok := strings.CutPrefix(h, "Bearer ")
		if !ok || subtle.ConstantTimeCompare([]byte(got), s.token) != 1 {
			jsonError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		next.ServeHTTP(w, r)
	})
}

// 'wasm-unsafe-eval' lets the page run its own WebAssembly (the lossless photo codec, web/src/jxl). It does not allow
// JavaScript eval, and the .wasm file still has to come from this server (connect-src).
const csp = "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; " +
	"connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; worker-src 'self' blob:"

func securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("Content-Security-Policy", csp)
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Cross-Origin-Opener-Policy", "same-origin")
		h.Set("Permissions-Policy", "camera=(), geolocation=(), microphone=(self)")
		next.ServeHTTP(w, r)
	})
}

type statusWriter struct {
	http.ResponseWriter
	status int
	bytes  int64
}

func (w *statusWriter) WriteHeader(code int) {
	if w.status == 0 {
		w.status = code
	}
	w.ResponseWriter.WriteHeader(code)
}

func (w *statusWriter) Write(b []byte) (int, error) {
	if w.status == 0 {
		w.status = http.StatusOK
	}
	n, err := w.ResponseWriter.Write(b)
	w.bytes += int64(n)
	return n, err
}

// ReadFrom keeps sendfile for blob downloads.
func (w *statusWriter) ReadFrom(r io.Reader) (int64, error) {
	if w.status == 0 {
		w.status = http.StatusOK
	}
	n, err := io.Copy(w.ResponseWriter, r)
	w.bytes += n
	return n, err
}

func (w *statusWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }

// logRequests writes one line per request: method, path, status, bytes, duration. Never bodies or headers (P10).
func (s *Server) logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		sw := &statusWriter{ResponseWriter: w}
		next.ServeHTTP(sw, r)
		if sw.status == 0 {
			sw.status = http.StatusOK
		}
		s.logger.Printf("%s %s %d %d %s", r.Method, r.URL.Path, sw.status, sw.bytes, time.Since(start).Round(time.Millisecond))
	})
}

// --- helpers ---

func jsonError(w http.ResponseWriter, status int, code string) {
	writeJSON(w, status, map[string]string{"error": code})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func readJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	r.Body = http.MaxBytesReader(w, r.Body, maxRecordBody)
	if err := json.NewDecoder(r.Body).Decode(v); err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			jsonError(w, http.StatusRequestEntityTooLarge, "too_large")
		} else {
			jsonError(w, http.StatusBadRequest, "bad_json")
		}
		return false
	}
	return true
}

func (s *Server) fail(w http.ResponseWriter, err error) {
	s.logger.Printf("error: %v", err)
	jsonError(w, http.StatusInternalServerError, "internal")
}

func pathID(w http.ResponseWriter, r *http.Request) (string, bool) {
	id := r.PathValue("id")
	if !validID(id) {
		jsonError(w, http.StatusBadRequest, "bad_id")
		return "", false
	}
	return id, true
}

// --- handlers ---

func (s *Server) getVault(w http.ResponseWriter, r *http.Request) {
	kc, err := s.store.Keycheck()
	if errors.Is(err, errNotFound) {
		jsonError(w, http.StatusNotFound, "no_vault")
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string][]byte{"keycheck": kc})
}

func (s *Server) putVault(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Keycheck []byte `json:"keycheck"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	if len(body.Keycheck) < 29 || len(body.Keycheck) > 256 {
		jsonError(w, http.StatusBadRequest, "bad_keycheck")
		return
	}
	err := s.store.SetKeycheck(body.Keycheck)
	if errors.Is(err, errExists) {
		jsonError(w, http.StatusConflict, "vault_exists")
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) getChanges(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	since, _ := strconv.ParseInt(q.Get("since"), 10, 64)
	limit, err := strconv.Atoi(q.Get("limit"))
	if err != nil || limit <= 0 {
		limit = 200
	}
	if limit > 1000 {
		limit = 1000
	}
	changes, cursor, more, err := s.store.Changes(since, limit)
	if err != nil {
		s.fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"changes": changes, "cursor": cursor, "more": more})
}

func (s *Server) putRecord(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(w, r)
	if !ok {
		return
	}
	var body struct {
		BaseRev int64    `json:"base_rev"`
		Data    []byte   `json:"data"`
		BlobIDs []string `json:"blob_ids"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	if len(body.Data) == 0 {
		jsonError(w, http.StatusBadRequest, "no_data")
		return
	}
	for _, b := range body.BlobIDs {
		if !validID(b) {
			jsonError(w, http.StatusBadRequest, "bad_blob_id")
			return
		}
	}
	rev, seq, conflict, err := s.store.PutRecord(id, body.BaseRev, body.Data, body.BlobIDs)
	if err != nil {
		s.fail(w, err)
		return
	}
	if conflict != nil {
		writeJSON(w, http.StatusConflict, conflict)
		return
	}
	writeJSON(w, http.StatusOK, map[string]int64{"rev": rev, "seq": seq})
}

func (s *Server) deleteRecord(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(w, r)
	if !ok {
		return
	}
	baseRev, err := strconv.ParseInt(r.URL.Query().Get("base_rev"), 10, 64)
	if err != nil {
		jsonError(w, http.StatusBadRequest, "bad_base_rev")
		return
	}
	rev, seq, conflict, err := s.store.DeleteRecord(id, baseRev)
	if errors.Is(err, errNotFound) {
		jsonError(w, http.StatusNotFound, "not_found")
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	if conflict != nil {
		writeJSON(w, http.StatusConflict, conflict)
		return
	}
	writeJSON(w, http.StatusOK, map[string]int64{"rev": rev, "seq": seq})
}

func (s *Server) putBlob(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(w, r)
	if !ok {
		return
	}
	if r.ContentLength > s.maxBlob {
		jsonError(w, http.StatusRequestEntityTooLarge, "too_large")
		return
	}
	body := http.MaxBytesReader(w, r.Body, s.maxBlob)
	created, err := s.store.PutBlob(id, body)
	if errors.Is(err, errTooLarge) {
		jsonError(w, http.StatusRequestEntityTooLarge, "too_large")
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	writeJSON(w, status, map[string]bool{"ok": true})
}

func (s *Server) headBlob(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(w, r)
	if !ok {
		return
	}
	n, err := s.store.BlobSize(id)
	if errors.Is(err, errNotFound) {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	w.Header().Set("Content-Length", strconv.FormatInt(n, 10))
	w.Header().Set("Content-Type", "application/octet-stream")
	w.WriteHeader(http.StatusOK)
}

func (s *Server) getBlob(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(w, r)
	if !ok {
		return
	}
	f, err := s.store.OpenBlob(id)
	if errors.Is(err, errNotFound) {
		jsonError(w, http.StatusNotFound, "not_found")
		return
	}
	if err != nil {
		s.fail(w, err)
		return
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		s.fail(w, err)
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	// Blob ids never change content, so clients may cache freely (they are ciphertext anyway).
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	http.ServeContent(w, r, "", fi.ModTime(), f)
}
