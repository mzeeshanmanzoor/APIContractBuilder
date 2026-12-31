CREATE TABLE IF NOT EXISTS cb_project (
    project_id VARCHAR(64) PRIMARY KEY,
    source_path TEXT NOT NULL,
    title VARCHAR(250) NOT NULL,
    api_version VARCHAR(100) NOT NULL,
    server_url VARCHAR(1000) NOT NULL,
    watch_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    last_scanned_at VARCHAR(50),
    last_error TEXT
);

CREATE TABLE IF NOT EXISTS cb_snapshot (
    project_id VARCHAR(64) NOT NULL,
    revision INTEGER NOT NULL,
    structural_hash VARCHAR(64) NOT NULL,
    created_at VARCHAR(50) NOT NULL,
    endpoint_count INTEGER NOT NULL,
    openapi_json TEXT NOT NULL,
    baseline_json TEXT NOT NULL,
    diff_json TEXT NOT NULL,
    warnings_json TEXT NOT NULL,
    ai_status VARCHAR(100) NOT NULL,
    PRIMARY KEY (project_id, revision),
    FOREIGN KEY (project_id) REFERENCES cb_project(project_id)
);

-- Idempotent Milestone 4 migrations: compatible with existing H2/PostgreSQL databases.
-- Prior projects/snapshots are LOCAL; no historic contract JSON is rewritten.
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS source_kind VARCHAR(12) NOT NULL DEFAULT 'LOCAL';
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS repository VARCHAR(150);
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS git_branch VARCHAR(250);
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS module_path VARCHAR(500);
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS last_commit_sha VARCHAR(64);
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS last_attempted_at VARCHAR(50);
ALTER TABLE cb_project ADD COLUMN IF NOT EXISTS last_engine VARCHAR(30);

ALTER TABLE cb_snapshot ADD COLUMN IF NOT EXISTS source_kind VARCHAR(12) NOT NULL DEFAULT 'LOCAL';
ALTER TABLE cb_snapshot ADD COLUMN IF NOT EXISTS repository VARCHAR(150);
ALTER TABLE cb_snapshot ADD COLUMN IF NOT EXISTS git_branch VARCHAR(250);
ALTER TABLE cb_snapshot ADD COLUMN IF NOT EXISTS module_path VARCHAR(500);
ALTER TABLE cb_snapshot ADD COLUMN IF NOT EXISTS commit_sha VARCHAR(64);

-- Milestone 6: project-scoped, validated AI draft cache (no raw prompts or credentials).
CREATE TABLE IF NOT EXISTS cb_ai_cache (
    cache_key VARCHAR(64) PRIMARY KEY,
    stored_at BIGINT NOT NULL,
    draft_json TEXT NOT NULL
);
