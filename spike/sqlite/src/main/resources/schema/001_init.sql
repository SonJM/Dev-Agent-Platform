-- SQLite schema draft (T-047). Applied once by PRAGMA user_version = 1.
-- Dates: ISO-8601 UTC text with fixed millisecond width, e.g. 2026-12-07T00:00:00.000Z
-- Booleans: INTEGER 0/1.  Ids: INTEGER PRIMARY KEY AUTOINCREMENT (ids are never reused).

CREATE TABLE IF NOT EXISTS bot_setting (
    key         TEXT    NOT NULL PRIMARY KEY,
    value       TEXT,
    updated_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS issue_session (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    project_path       TEXT    NOT NULL,
    issue_number       INTEGER NOT NULL,
    issue_title        TEXT,
    issue_url          TEXT,
    default_branch     TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    branch_name        TEXT,
    design_text        TEXT,
    change_summary     TEXT,
    commit_sha         TEXT,
    pr_url             TEXT,
    last_error         TEXT,
    feedback_rounds    INTEGER NOT NULL DEFAULT 0,
    verify_rounds      INTEGER NOT NULL DEFAULT 0,
    verify_result      TEXT,
    work_type          TEXT,
    base_branch        TEXT,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (project_path, issue_number)
) STRICT;

CREATE TABLE IF NOT EXISTS issue_event (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id  INTEGER NOT NULL,
    kind        TEXT    NOT NULL,
    message     TEXT,
    detail      TEXT,
    created_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_issue_event_session ON issue_event (session_id, id);

CREATE TABLE IF NOT EXISTS claude_usage (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    source         TEXT    NOT NULL,
    stage          TEXT,
    model          TEXT,
    ref            TEXT,
    input_tokens   INTEGER NOT NULL DEFAULT 0,
    output_tokens  INTEGER NOT NULL DEFAULT 0,
    cache_read     INTEGER NOT NULL DEFAULT 0,
    cache_create   INTEGER NOT NULL DEFAULT 0,
    limit_hit      INTEGER NOT NULL DEFAULT 0 CHECK (limit_hit IN (0, 1))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_claude_usage_at ON claude_usage (at);

CREATE TABLE IF NOT EXISTS research_job (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    parent_id          INTEGER,
    root_id            INTEGER NOT NULL DEFAULT 0,
    question           TEXT    NOT NULL,
    projects           TEXT    NOT NULL,
    model              TEXT,
    effort             TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    result_md          TEXT,
    last_error         TEXT,
    turns              INTEGER NOT NULL DEFAULT 0,
    input_tokens       INTEGER NOT NULL DEFAULT 0,
    output_tokens      INTEGER NOT NULL DEFAULT 0,
    elapsed_ms         INTEGER NOT NULL DEFAULT 0,
    notify             INTEGER NOT NULL DEFAULT 0 CHECK (notify IN (0, 1)),
    requester          TEXT,
    verify             INTEGER NOT NULL DEFAULT 0 CHECK (verify IN (0, 1)),
    verify_state       TEXT,
    verify_md          TEXT,
    kind               TEXT    NOT NULL DEFAULT 'doc',
    attachments        TEXT,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    started_at         TEXT,
    finished_at        TEXT,
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_research_job_root ON research_job (root_id, id);

CREATE TABLE IF NOT EXISTS maintain_turn (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    thread_id          INTEGER NOT NULL DEFAULT 0,
    question           TEXT    NOT NULL,
    answer_md          TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    model              TEXT,
    last_error         TEXT,
    turns              INTEGER NOT NULL DEFAULT 0,
    input_tokens       INTEGER NOT NULL DEFAULT 0,
    output_tokens      INTEGER NOT NULL DEFAULT 0,
    elapsed_ms         INTEGER NOT NULL DEFAULT 0,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    started_at         TEXT,
    finished_at        TEXT,
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_maintain_turn_thread ON maintain_turn (thread_id, id);

CREATE TABLE IF NOT EXISTS mcp_server (
    name         TEXT    NOT NULL PRIMARY KEY,
    type         TEXT    NOT NULL,
    url          TEXT,
    command      TEXT,
    args         TEXT,
    headers      TEXT,
    tools        TEXT,
    description  TEXT,
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS agent_skill (
    name         TEXT    NOT NULL PRIMARY KEY,
    description  TEXT    NOT NULL,
    body         TEXT    NOT NULL,
    stages       TEXT,
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS routine (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    name         TEXT    NOT NULL,
    question     TEXT    NOT NULL,
    projects     TEXT    NOT NULL,
    model        TEXT,
    effort       TEXT,
    verify       INTEGER CHECK (verify IN (0, 1)),
    days         TEXT,
    run_at       TEXT    NOT NULL,
    notify       INTEGER NOT NULL DEFAULT 0 CHECK (notify IN (0, 1)),
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    last_run_at  TEXT,
    last_job_id  INTEGER,
    created_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS notification (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    kind        TEXT    NOT NULL,
    level       TEXT    NOT NULL,
    title       TEXT    NOT NULL,
    body        TEXT,
    link        TEXT,
    created_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;
