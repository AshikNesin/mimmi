package main

import (
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"time"

	_ "modernc.org/sqlite"
)

var (
	errExists   = errors.New("exists")
	errNotFound = errors.New("not found")
	errTooLarge = errors.New("too large")
)

var idPattern = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)

func validID(id string) bool { return idPattern.MatchString(id) }

// Store is the server's only state: one SQLite file of ciphertext records and a folder of ciphertext blobs.
// It never sees a key and never interprets what it stores.
type Store struct {
	db  *sql.DB
	dir string
	now func() time.Time
}

type Change struct {
	ID        string `json:"id"`
	Rev       int64  `json:"rev"`
	Seq       int64  `json:"seq"`
	Deleted   bool   `json:"deleted"`
	UpdatedAt int64  `json:"updated_at"`
	Data      []byte `json:"data"` // base64 in JSON; nil for a tombstone
}

// Conflict is the server's current copy, returned when a write's base revision is stale.
type Conflict struct {
	Rev     int64  `json:"rev"`
	Deleted bool   `json:"deleted"`
	Data    []byte `json:"data"`
}

func OpenStore(dir string) (*Store, error) {
	if err := os.MkdirAll(filepath.Join(dir, "blobs"), 0o700); err != nil {
		return nil, err
	}
	dsn := "file:" + filepath.Join(dir, "mimmi.db") +
		"?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=synchronous(FULL)&_pragma=foreign_keys(ON)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	// One connection: writes are serialised and every read sees the latest commit. A diary has one writer.
	db.SetMaxOpenConns(1)
	if err := migrate(db); err != nil {
		db.Close()
		return nil, err
	}
	return &Store{db: db, dir: dir, now: time.Now}, nil
}

func (s *Store) Close() error { return s.db.Close() }

// --- vault ---

func (s *Store) Keycheck() ([]byte, error) {
	var b []byte
	err := s.db.QueryRow(`SELECT value FROM meta WHERE key = 'keycheck'`).Scan(&b)
	if err == sql.ErrNoRows {
		return nil, errNotFound
	}
	return b, err
}

func (s *Store) SetKeycheck(b []byte) error {
	res, err := s.db.Exec(`INSERT OR IGNORE INTO meta (key, value) VALUES ('keycheck', ?)`, b)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return errExists
	}
	return nil
}

// --- records ---

func nextSeq(tx *sql.Tx) (int64, error) {
	var seq int64
	err := tx.QueryRow(`SELECT CAST(value AS INTEGER) FROM meta WHERE key = 'seq'`).Scan(&seq)
	if err != nil && err != sql.ErrNoRows {
		return 0, err
	}
	seq++
	_, err = tx.Exec(`INSERT OR REPLACE INTO meta (key, value) VALUES ('seq', ?)`, seq)
	return seq, err
}

func (s *Store) Changes(since int64, limit int) ([]Change, int64, bool, error) {
	rows, err := s.db.Query(`SELECT id, rev, seq, deleted, updated_at, data FROM records
		WHERE seq > ? ORDER BY seq LIMIT ?`, since, limit+1)
	if err != nil {
		return nil, 0, false, err
	}
	defer rows.Close()
	out := []Change{}
	for rows.Next() {
		var c Change
		if err := rows.Scan(&c.ID, &c.Rev, &c.Seq, &c.Deleted, &c.UpdatedAt, &c.Data); err != nil {
			return nil, 0, false, err
		}
		out = append(out, c)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, false, err
	}
	more := len(out) > limit
	if more {
		out = out[:limit]
	}
	cursor := since
	if len(out) > 0 {
		cursor = out[len(out)-1].Seq
	}
	return out, cursor, more, nil
}

func current(tx *sql.Tx, id string) (*Conflict, error) {
	var c Conflict
	err := tx.QueryRow(`SELECT rev, deleted, data FROM records WHERE id = ?`, id).Scan(&c.Rev, &c.Deleted, &c.Data)
	if err == sql.ErrNoRows {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &c, nil
}

// PutRecord writes a record if baseRev matches the stored revision (0 for a record the client believes is new).
// It returns the current copy as a conflict otherwise.
func (s *Store) PutRecord(id string, baseRev int64, data []byte, blobIDs []string) (rev, seq int64, conflict *Conflict, err error) {
	tx, err := s.db.Begin()
	if err != nil {
		return 0, 0, nil, err
	}
	defer tx.Rollback()
	cur, err := current(tx, id)
	if err != nil {
		return 0, 0, nil, err
	}
	if cur != nil && cur.Rev != baseRev {
		return 0, 0, cur, nil
	}
	if seq, err = nextSeq(tx); err != nil {
		return 0, 0, nil, err
	}
	rev = 1
	if cur != nil {
		rev = cur.Rev + 1
	}
	now := s.now().UnixMilli()
	if _, err = tx.Exec(`INSERT INTO records (id, rev, seq, deleted, data, updated_at) VALUES (?, ?, ?, 0, ?, ?)
		ON CONFLICT(id) DO UPDATE SET rev = excluded.rev, seq = excluded.seq, deleted = 0,
		data = excluded.data, updated_at = excluded.updated_at`, id, rev, seq, data, now); err != nil {
		return 0, 0, nil, err
	}
	// Blobs dropped from a record are not deleted here: another record (a conflicted copy) may still be about
	// to claim them. The sweep removes what nothing references.
	if _, err = tx.Exec(`DELETE FROM record_blobs WHERE record_id = ?`, id); err != nil {
		return 0, 0, nil, err
	}
	for _, b := range blobIDs {
		if _, err = tx.Exec(`INSERT OR IGNORE INTO record_blobs (record_id, blob_id) VALUES (?, ?)`, id, b); err != nil {
			return 0, 0, nil, err
		}
	}
	return rev, seq, nil, tx.Commit()
}

// DeleteRecord leaves a tombstone and deletes the blobs only this record referenced.
func (s *Store) DeleteRecord(id string, baseRev int64) (rev, seq int64, conflict *Conflict, err error) {
	tx, err := s.db.Begin()
	if err != nil {
		return 0, 0, nil, err
	}
	defer tx.Rollback()
	cur, err := current(tx, id)
	if err != nil {
		return 0, 0, nil, err
	}
	if cur == nil {
		return 0, 0, nil, errNotFound
	}
	if cur.Deleted {
		return cur.Rev, 0, nil, nil
	}
	if cur.Rev != baseRev {
		return 0, 0, cur, nil
	}
	if seq, err = nextSeq(tx); err != nil {
		return 0, 0, nil, err
	}
	rev = cur.Rev + 1
	if _, err = tx.Exec(`UPDATE records SET rev = ?, seq = ?, deleted = 1, data = NULL, updated_at = ? WHERE id = ?`,
		rev, seq, s.now().UnixMilli(), id); err != nil {
		return 0, 0, nil, err
	}
	rows, err := tx.Query(`SELECT blob_id FROM record_blobs WHERE record_id = ? AND blob_id NOT IN
		(SELECT blob_id FROM record_blobs WHERE record_id != ?)`, id, id)
	if err != nil {
		return 0, 0, nil, err
	}
	var orphans []string
	for rows.Next() {
		var b string
		if err := rows.Scan(&b); err != nil {
			rows.Close()
			return 0, 0, nil, err
		}
		orphans = append(orphans, b)
	}
	rows.Close()
	if _, err = tx.Exec(`DELETE FROM record_blobs WHERE record_id = ?`, id); err != nil {
		return 0, 0, nil, err
	}
	for _, b := range orphans {
		if _, err = tx.Exec(`DELETE FROM blobs WHERE id = ?`, b); err != nil {
			return 0, 0, nil, err
		}
	}
	if err = tx.Commit(); err != nil {
		return 0, 0, nil, err
	}
	for _, b := range orphans {
		os.Remove(s.blobPath(b))
	}
	return rev, seq, nil, nil
}

// --- blobs ---

func (s *Store) blobPath(id string) string {
	return filepath.Join(s.dir, "blobs", id[:2], id)
}

// BlobSize reports a stored blob's size, or errNotFound.
func (s *Store) BlobSize(id string) (int64, error) {
	var n int64
	err := s.db.QueryRow(`SELECT bytes FROM blobs WHERE id = ?`, id).Scan(&n)
	if err == sql.ErrNoRows {
		return 0, errNotFound
	}
	return n, err
}

func (s *Store) OpenBlob(id string) (*os.File, error) {
	if _, err := s.BlobSize(id); err != nil {
		return nil, err
	}
	return os.Open(s.blobPath(id))
}

// PutBlob streams r to a temp file, fsyncs and renames it into place. An existing id is left as it is.
func (s *Store) PutBlob(id string, r io.Reader) (created bool, err error) {
	if _, err := s.BlobSize(id); err == nil {
		return false, nil
	}
	dir := filepath.Dir(s.blobPath(id))
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return false, err
	}
	f, err := os.CreateTemp(dir, id+".tmp-*")
	if err != nil {
		return false, err
	}
	tmp := f.Name()
	defer func() {
		if err != nil {
			f.Close()
			os.Remove(tmp)
		}
	}()
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(f, h), r)
	if err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			return false, errTooLarge
		}
		return false, err
	}
	if err = f.Sync(); err != nil {
		return false, err
	}
	if err = f.Close(); err != nil {
		return false, err
	}
	if err = os.Rename(tmp, s.blobPath(id)); err != nil {
		return false, err
	}
	_, err = s.db.Exec(`INSERT OR IGNORE INTO blobs (id, bytes, sha256, created_at) VALUES (?, ?, ?, ?)`,
		id, n, hex.EncodeToString(h.Sum(nil)), s.now().UnixMilli())
	return err == nil, err
}

// Sweep removes blobs older than maxAge that no record references (an interrupted import, a discarded draft,
// an attachment removed from an entry), and stale temp files.
func (s *Store) Sweep(maxAge time.Duration) (int, error) {
	cutoff := s.now().Add(-maxAge).UnixMilli()
	rows, err := s.db.Query(`SELECT id FROM blobs WHERE created_at < ? AND id NOT IN (SELECT blob_id FROM record_blobs)`, cutoff)
	if err != nil {
		return 0, err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return 0, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	for _, id := range ids {
		if _, err := s.db.Exec(`DELETE FROM blobs WHERE id = ?`, id); err != nil {
			return 0, err
		}
		os.Remove(s.blobPath(id))
	}
	tmps, _ := filepath.Glob(filepath.Join(s.dir, "blobs", "*", "*.tmp-*"))
	for _, t := range tmps {
		if fi, err := os.Stat(t); err == nil && fi.ModTime().Before(s.now().Add(-24*time.Hour)) {
			os.Remove(t)
		}
	}
	return len(ids), nil
}

func (s *Store) String() string { return fmt.Sprintf("store(%s)", s.dir) }
