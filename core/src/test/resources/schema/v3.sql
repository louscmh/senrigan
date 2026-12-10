-- Senrigan dictionary database, schema v3 (v0.1.0 to v0.1.2), frozen for the migration test.
CREATE TABLE IF NOT EXISTS dictionaries (
id INTEGER PRIMARY KEY,
title TEXT NOT NULL UNIQUE,
revision TEXT NOT NULL,
format INTEGER NOT NULL,
sequenced INTEGER NOT NULL,
author TEXT, url TEXT, description TEXT, attribution TEXT,
source_language TEXT, target_language TEXT, frequency_mode TEXT,
imported_at INTEGER NOT NULL,
priority INTEGER NOT NULL,
enabled INTEGER NOT NULL,
glossary_preset BLOB,
term_count INTEGER NOT NULL,
term_meta_count INTEGER NOT NULL,
tag_count INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS terms (
id INTEGER PRIMARY KEY,
dict_id INTEGER NOT NULL,
expression TEXT NOT NULL,
reading TEXT NOT NULL,
definition_tags TEXT,
rules TEXT NOT NULL,
score INTEGER NOT NULL,
glossary BLOB NOT NULL,
sequence INTEGER,
term_tags TEXT);
CREATE INDEX IF NOT EXISTS terms_expression ON terms (expression);
CREATE INDEX IF NOT EXISTS terms_reading ON terms (reading);
CREATE INDEX IF NOT EXISTS terms_dict ON terms (dict_id);
CREATE TABLE IF NOT EXISTS term_meta (
id INTEGER PRIMARY KEY,
dict_id INTEGER NOT NULL,
expression TEXT NOT NULL,
mode TEXT NOT NULL,
data TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS term_meta_expression ON term_meta (expression);
CREATE INDEX IF NOT EXISTS term_meta_dict ON term_meta (dict_id);
CREATE TABLE IF NOT EXISTS tags (
id INTEGER PRIMARY KEY,
dict_id INTEGER NOT NULL,
name TEXT NOT NULL,
category TEXT NOT NULL,
sort_order INTEGER NOT NULL,
notes TEXT NOT NULL,
score INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS tags_dict_name ON tags (dict_id, name);
CREATE TABLE IF NOT EXISTS dictionary_styles (
dict_id INTEGER PRIMARY KEY,
css TEXT NOT NULL);
PRAGMA user_version = 3;
