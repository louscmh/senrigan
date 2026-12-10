-- Mining log (app/.../data/MiningLog.kt), schema version 1, frozen 2026-12-10.
-- The source for the first migration test: never edit, add v2 next to it.
CREATE TABLE mined (note_id INTEGER PRIMARY KEY, term TEXT NOT NULL, reading TEXT NOT NULL, gloss TEXT NOT NULL, source TEXT, mined_at INTEGER NOT NULL);
CREATE INDEX mined_by_time ON mined (mined_at);
