package main

import (
	"bytes"
	"encoding/json"
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

const testToken = "0123456789abcdef0123456789abcdef-test"

type harness struct {
	t     *testing.T
	srv   *httptest.Server
	store *Store
	logs  *bytes.Buffer
}

func newHarness(t *testing.T) *harness {
	t.Helper()
	dir := t.TempDir()
	st, err := OpenStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	logs := &bytes.Buffer{}
	s := &Server{store: st, token: []byte(testToken), maxBlob: 1 << 20, web: webHandler(), logger: log.New(logs, "", 0)}
	hs := httptest.NewServer(s.Routes())
	t.Cleanup(hs.Close)
	return &harness{t: t, srv: hs, store: st, logs: logs}
}

func (h *harness) do(method, path string, body any, headers ...string) (*http.Response, []byte) {
	h.t.Helper()
	var r io.Reader
	switch b := body.(type) {
	case nil:
	case []byte:
		r = bytes.NewReader(b)
	default:
		j, _ := json.Marshal(b)
		r = bytes.NewReader(j)
	}
	req, _ := http.NewRequest(method, h.srv.URL+path, r)
	req.Header.Set("Authorization", "Bearer "+testToken)
	for i := 0; i+1 < len(headers); i += 2 {
		req.Header.Set(headers[i], headers[i+1])
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		h.t.Fatal(err)
	}
	defer res.Body.Close()
	out, _ := io.ReadAll(res.Body)
	return res, out
}

const (
	id1 = "11111111-1111-4111-8111-111111111111"
	id2 = "22222222-2222-4222-8222-222222222222"
	b1  = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
	b2  = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
)

func put(h *harness, id string, base int64, data string, blobs ...string) (*http.Response, map[string]any) {
	if blobs == nil {
		blobs = []string{}
	}
	res, body := h.do("PUT", "/v1/records/"+id, map[string]any{"base_rev": base, "data": []byte(data), "blob_ids": blobs})
	var m map[string]any
	json.Unmarshal(body, &m)
	return res, m
}

func TestAuth(t *testing.T) {
	h := newHarness(t)
	for _, auth := range []string{"", "Bearer wrong", "Basic " + testToken, testToken} {
		req, _ := http.NewRequest("GET", h.srv.URL+"/v1/changes", nil)
		if auth != "" {
			req.Header.Set("Authorization", auth)
		}
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		if res.StatusCode != 401 {
			t.Errorf("auth %q: got %d", auth, res.StatusCode)
		}
	}
	// Health and the web app need no token.
	for _, p := range []string{"/healthz", "/"} {
		res, err := http.Get(h.srv.URL + p)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		// "/" is 404 "web app not built" when web/ has not been built into webdist; never 401.
		if res.StatusCode != 200 && !(p == "/" && res.StatusCode == 404) {
			t.Errorf("%s: got %d", p, res.StatusCode)
		}
	}
	if strings.Contains(h.logs.String(), testToken) {
		t.Error("token appears in logs")
	}
}

func TestVault(t *testing.T) {
	h := newHarness(t)
	if res, _ := h.do("GET", "/v1/vault", nil); res.StatusCode != 404 {
		t.Fatalf("fresh vault: %d", res.StatusCode)
	}
	kc := bytes.Repeat([]byte{7}, 43)
	if res, _ := h.do("PUT", "/v1/vault", map[string]any{"keycheck": kc}); res.StatusCode != 200 {
		t.Fatalf("set: %d", res.StatusCode)
	}
	if res, _ := h.do("PUT", "/v1/vault", map[string]any{"keycheck": kc}); res.StatusCode != 409 {
		t.Fatalf("second set: %d", res.StatusCode)
	}
	res, body := h.do("GET", "/v1/vault", nil)
	var v struct{ Keycheck []byte }
	json.Unmarshal(body, &v)
	if res.StatusCode != 200 || !bytes.Equal(v.Keycheck, kc) {
		t.Fatalf("get: %d %s", res.StatusCode, body)
	}
}

func TestRecordRevisionsAndConflicts(t *testing.T) {
	h := newHarness(t)
	res, m := put(h, id1, 0, "v1")
	if res.StatusCode != 200 || m["rev"].(float64) != 1 {
		t.Fatalf("create: %d %v", res.StatusCode, m)
	}
	res, m = put(h, id1, 1, "v2")
	if res.StatusCode != 200 || m["rev"].(float64) != 2 {
		t.Fatalf("update: %d %v", res.StatusCode, m)
	}
	// A second client still at rev 1 gets the current copy back.
	res, body := h.do("PUT", "/v1/records/"+id1, map[string]any{"base_rev": 1, "data": []byte("other"), "blob_ids": []string{}})
	var c Conflict
	json.Unmarshal(body, &c)
	if res.StatusCode != 409 || c.Rev != 2 || string(c.Data) != "v2" {
		t.Fatalf("conflict: %d %s", res.StatusCode, body)
	}
	// Re-importing a record that exists (base_rev 0) conflicts too.
	if res, _ := put(h, id1, 0, "again"); res.StatusCode != 409 {
		t.Fatalf("reimport: %d", res.StatusCode)
	}
	// Delete with a stale rev conflicts; with the right one leaves a tombstone.
	if res, _ := h.do("DELETE", "/v1/records/"+id1+"?base_rev=1", nil); res.StatusCode != 409 {
		t.Fatalf("stale delete: %d", res.StatusCode)
	}
	if res, _ := h.do("DELETE", "/v1/records/"+id1+"?base_rev=2", nil); res.StatusCode != 200 {
		t.Fatalf("delete: %d", res.StatusCode)
	}
	if res, _ := h.do("DELETE", "/v1/records/"+id2+"?base_rev=0", nil); res.StatusCode != 404 {
		t.Fatalf("delete missing: %d", res.StatusCode)
	}
	// Writing over a tombstone needs its rev.
	if res, _ := put(h, id1, 2, "x"); res.StatusCode != 409 {
		t.Fatalf("write over tombstone with old rev: %d", res.StatusCode)
	}
	if res, m := put(h, id1, 3, "back"); res.StatusCode != 200 || m["rev"].(float64) != 4 {
		t.Fatalf("resurrect: %d %v", res.StatusCode, m)
	}
	if res, _ := h.do("PUT", "/v1/records/not-an-id", map[string]any{"base_rev": 0, "data": []byte("x")}); res.StatusCode != 400 {
		t.Fatalf("bad id: %d", res.StatusCode)
	}
}

func TestChangesOrderingAndPaging(t *testing.T) {
	h := newHarness(t)
	put(h, id1, 0, "a")
	put(h, id2, 0, "b")
	put(h, id1, 1, "a2")
	h.do("DELETE", "/v1/records/"+id2+"?base_rev=1", nil)

	type page struct {
		Changes []Change
		Cursor  int64
		More    bool
	}
	get := func(since int64, limit int) page {
		_, body := h.do("GET", "/v1/changes?since="+itoa(since)+"&limit="+itoa(int64(limit)), nil)
		var p page
		if err := json.Unmarshal(body, &p); err != nil {
			t.Fatal(err, string(body))
		}
		return p
	}
	// One row per record, at its latest seq: id1 (3), then id2's tombstone (4).
	all := get(0, 100)
	if len(all.Changes) != 2 || all.More {
		t.Fatalf("all: %+v", all)
	}
	if all.Changes[0].ID != id1 || all.Changes[0].Seq != 3 || string(all.Changes[0].Data) != "a2" {
		t.Fatalf("first: %+v", all.Changes[0])
	}
	if all.Changes[1].ID != id2 || !all.Changes[1].Deleted || all.Changes[1].Data != nil {
		t.Fatalf("tombstone: %+v", all.Changes[1])
	}
	if all.Cursor != 4 {
		t.Fatalf("cursor %d", all.Cursor)
	}
	p := get(0, 1)
	if len(p.Changes) != 1 || !p.More || p.Cursor != 3 {
		t.Fatalf("page 1: %+v", p)
	}
	p = get(p.Cursor, 1)
	if len(p.Changes) != 1 || p.More || p.Changes[0].ID != id2 {
		t.Fatalf("page 2: %+v", p)
	}
	if p = get(4, 10); len(p.Changes) != 0 || p.Cursor != 4 {
		t.Fatalf("empty page: %+v", p)
	}
}

func itoa(n int64) string { return strconv.FormatInt(n, 10) }

func TestBlobs(t *testing.T) {
	h := newHarness(t)
	data := bytes.Repeat([]byte("ciphertext"), 1000)
	if res, _ := h.do("HEAD", "/v1/blobs/"+b1, nil); res.StatusCode != 404 {
		t.Fatalf("head missing: %d", res.StatusCode)
	}
	if res, _ := h.do("PUT", "/v1/blobs/"+b1, data); res.StatusCode != 201 {
		t.Fatalf("put: %d", res.StatusCode)
	}
	// Idempotent: a retry does not rewrite.
	if res, _ := h.do("PUT", "/v1/blobs/"+b1, []byte("different")); res.StatusCode != 200 {
		t.Fatalf("put again: %d", res.StatusCode)
	}
	res, _ := h.do("HEAD", "/v1/blobs/"+b1, nil)
	if res.StatusCode != 200 || res.ContentLength != int64(len(data)) {
		t.Fatalf("head: %d %d", res.StatusCode, res.ContentLength)
	}
	res, body := h.do("GET", "/v1/blobs/"+b1, nil)
	if res.StatusCode != 200 || !bytes.Equal(body, data) {
		t.Fatalf("get: %d", res.StatusCode)
	}
	res, body = h.do("GET", "/v1/blobs/"+b1, nil, "Range", "bytes=10-19")
	if res.StatusCode != 206 || string(body) != "ciphertext" {
		t.Fatalf("range: %d %q", res.StatusCode, body)
	}
	// Over the size limit.
	if res, _ := h.do("PUT", "/v1/blobs/"+b2, bytes.Repeat([]byte{1}, (1<<20)+1)); res.StatusCode != 413 {
		t.Fatalf("too large: %d", res.StatusCode)
	}
	if _, err := h.store.BlobSize(b2); err == nil {
		t.Fatal("oversized blob was stored")
	}
	if m, _ := filepath.Glob(filepath.Join(h.store.dir, "blobs", "bb", "*")); len(m) != 0 {
		t.Fatalf("temp files left: %v", m)
	}
}

func TestRecordBodyLimit(t *testing.T) {
	h := newHarness(t)
	res, _ := put(h, id1, 0, strings.Repeat("x", maxRecordBody))
	if res.StatusCode != 413 {
		t.Fatalf("got %d", res.StatusCode)
	}
}

func TestDeleteRemovesOnlyItsBlobs(t *testing.T) {
	h := newHarness(t)
	h.do("PUT", "/v1/blobs/"+b1, []byte("one"))
	h.do("PUT", "/v1/blobs/"+b2, []byte("two"))
	put(h, id1, 0, "a", b1, b2)
	put(h, id2, 0, "copy", b2) // a conflicted copy sharing b2
	if res, _ := h.do("DELETE", "/v1/records/"+id1+"?base_rev=1", nil); res.StatusCode != 200 {
		t.Fatal(res.StatusCode)
	}
	if res, _ := h.do("GET", "/v1/blobs/"+b1, nil); res.StatusCode != 404 {
		t.Fatalf("b1 should be gone: %d", res.StatusCode)
	}
	if res, _ := h.do("GET", "/v1/blobs/"+b2, nil); res.StatusCode != 200 {
		t.Fatalf("b2 is still referenced: %d", res.StatusCode)
	}
	if _, err := os.Stat(h.store.blobPath(b1)); !os.IsNotExist(err) {
		t.Fatal("b1 file still on disk")
	}
}

func TestSweep(t *testing.T) {
	h := newHarness(t)
	h.do("PUT", "/v1/blobs/"+b1, []byte("orphan"))
	h.do("PUT", "/v1/blobs/"+b2, []byte("kept"))
	put(h, id1, 0, "a", b2)
	if n, _ := h.store.Sweep(7 * 24 * time.Hour); n != 0 {
		t.Fatalf("young orphan swept: %d", n)
	}
	h.store.now = func() time.Time { return time.Now().Add(8 * 24 * time.Hour) }
	if n, err := h.store.Sweep(7 * 24 * time.Hour); n != 1 || err != nil {
		t.Fatalf("sweep: %d %v", n, err)
	}
	if _, err := h.store.BlobSize(b1); err == nil {
		t.Fatal("orphan survived")
	}
	if _, err := h.store.BlobSize(b2); err != nil {
		t.Fatal("referenced blob swept")
	}
}

func TestSecurityHeadersAndLogs(t *testing.T) {
	h := newHarness(t)
	put(h, id1, 0, "secret-ciphertext-marker")
	res, _ := h.do("GET", "/", nil)
	csp := res.Header.Get("Content-Security-Policy")
	for _, want := range []string{"default-src 'self'", "connect-src 'self'", "media-src 'self' blob:", "frame-ancestors 'none'"} {
		if !strings.Contains(csp, want) {
			t.Errorf("CSP missing %q: %s", want, csp)
		}
	}
	// WebAssembly is the one exception; inline script and eval stay forbidden.
	if !strings.Contains(csp, "script-src 'self' 'wasm-unsafe-eval';") || strings.Contains(strings.ReplaceAll(csp, "'wasm-unsafe-eval'", ""), "unsafe") {
		t.Errorf("CSP allows unsafe: %s", csp)
	}
	if res.Header.Get("X-Content-Type-Options") != "nosniff" || res.Header.Get("Referrer-Policy") != "no-referrer" {
		t.Error("missing headers")
	}
	logs := h.logs.String()
	if strings.Contains(logs, "secret-ciphertext-marker") || strings.Contains(logs, "c2VjcmV0") {
		t.Error("request body in logs")
	}
	if !strings.Contains(logs, "PUT /v1/records/"+id1+" 200") {
		t.Errorf("expected a request line, got:\n%s", logs)
	}
}

func TestPersistsAcrossRestart(t *testing.T) {
	dir := t.TempDir()
	st, err := OpenStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	st.PutRecord(id1, 0, []byte("x"), nil)
	st.Close()
	st, err = OpenStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	ch, _, _, _ := st.Changes(0, 10)
	if len(ch) != 1 || ch[0].Rev != 1 {
		t.Fatalf("%+v", ch)
	}
	if _, _, c, _ := st.PutRecord(id2, 0, []byte("y"), nil); c != nil {
		t.Fatal("unexpected conflict")
	}
	ch, _, _, _ = st.Changes(1, 10)
	if len(ch) != 1 || ch[0].Seq != 2 {
		t.Fatalf("seq did not continue: %+v", ch)
	}
}

func TestTSConfigFromEnv(t *testing.T) {
	env := func(m map[string]string) func(string) string { return func(k string) string { return m[k] } }

	c, err := tsConfigFromEnv(env(nil), "/data")
	if err != nil || !c.On || c.Dir != "/data/tailscale" {
		t.Fatalf("defaults: %+v %v", c, err)
	}
	c, err = tsConfigFromEnv(env(map[string]string{"MIMMI_TS_STATE_DIR": "/ts", "TS_AUTHKEY": "tskey-x"}), "/data")
	if err != nil || c.Dir != "/ts" || c.AuthKey != "tskey-x" {
		t.Fatalf("set: %+v %v", c, err)
	}
	if c, err = tsConfigFromEnv(env(map[string]string{"MIMMI_TAILSCALE": "0"}), "/data"); err != nil || c.On {
		t.Fatalf("off: %+v %v", c, err)
	}
	if _, err := tsConfigFromEnv(env(map[string]string{"MIMMI_TAILSCALE": "off"}), "/data"); err == nil {
		t.Fatal("MIMMI_TAILSCALE=off: want an error")
	}
}

func TestRedirectToHTTPS(t *testing.T) {
	w := httptest.NewRecorder()
	redirectToHTTPS("mimmi.tail1234.ts.net").ServeHTTP(w, httptest.NewRequest("GET", "http://mimmi/entries?x=1", nil))
	if w.Code != http.StatusMovedPermanently || w.Header().Get("Location") != "https://mimmi.tail1234.ts.net/entries?x=1" {
		t.Fatalf("got %d %q", w.Code, w.Header().Get("Location"))
	}
}
