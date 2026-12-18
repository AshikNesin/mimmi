package main

import (
	"database/sql"
	"fmt"
	"strconv"
)

// migrations are applied in order at startup; each runs once. Append only, never edit.
var migrations = []string{
	`CREATE TABLE records (
		id         TEXT PRIMARY KEY,
		rev        INTEGER NOT NULL,
		seq        INTEGER NOT NULL UNIQUE,
		deleted    INTEGER NOT NULL DEFAULT 0,
		data       BLOB,
		updated_at INTEGER NOT NULL
	);
	CREATE TABLE record_blobs (
		record_id TEXT NOT NULL,
		blob_id   TEXT NOT NULL,
		PRIMARY KEY (record_id, blob_id)
	);
	CREATE INDEX record_blobs_blob ON record_blobs (blob_id);
	CREATE TABLE blobs (
		id         TEXT PRIMARY KEY,
		bytes      INTEGER NOT NULL,
		sha256     TEXT NOT NULL,
		created_at INTEGER NOT NULL
	);
	CREATE TABLE meta (
		key   TEXT PRIMARY KEY,
		value BLOB
	);`,
}

func migrate(db *sql.DB) error {
	if _, err := db.Exec(`CREATE TABLE IF NOT EXISTS schema_version (v INTEGER NOT NULL)`); err != nil {
		return err
	}
	var v int
	err := db.QueryRow(`SELECT v FROM schema_version`).Scan(&v)
	if err == sql.ErrNoRows {
		if _, err := db.Exec(`INSERT INTO schema_version (v) VALUES (0)`); err != nil {
			return err
		}
	} else if err != nil {
		return err
	}
	if v > len(migrations) {
		return fmt.Errorf("database schema %d is newer than this server (%d)", v, len(migrations))
	}
	for i := v; i < len(migrations); i++ {
		tx, err := db.Begin()
		if err != nil {
			return err
		}
		if _, err := tx.Exec(migrations[i]); err != nil {
			tx.Rollback()
			return fmt.Errorf("migration %d: %w", i+1, err)
		}
		if _, err := tx.Exec(`UPDATE schema_version SET v = ?`, i+1); err != nil {
			tx.Rollback()
			return err
		}
		if _, err := tx.Exec(`INSERT OR REPLACE INTO meta (key, value) VALUES ('schema', ?)`, strconv.Itoa(i+1)); err != nil {
			tx.Rollback()
			return err
		}
		if err := tx.Commit(); err != nil {
			return err
		}
	}
	return nil
}
