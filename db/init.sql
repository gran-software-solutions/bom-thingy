-- Symbol ownership schema (phase 1)
-- Applied automatically on first container start (docker-entrypoint-initdb.d).

CREATE TABLE IF NOT EXISTS artifacts (
    id          BIGSERIAL PRIMARY KEY,
    group_id    TEXT        NOT NULL,
    artifact_id TEXT        NOT NULL,
    version     TEXT        NOT NULL,
    classifier  TEXT        NOT NULL DEFAULT '',
    ext         TEXT        NOT NULL DEFAULT 'jar',
    path        TEXT,
    size_bytes  BIGINT,
    runtime     BOOLEAN   NOT NULL DEFAULT false,
    indexed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (group_id, artifact_id, version, classifier)
);

CREATE TABLE IF NOT EXISTS classes (
    id           BIGSERIAL PRIMARY KEY,
    artifact_id  BIGINT NOT NULL REFERENCES artifacts (id) ON DELETE CASCADE,
    fqn          TEXT   NOT NULL,
    package_name TEXT   NOT NULL,
    simple_name  TEXT   NOT NULL,
    kind         TEXT   NOT NULL,
    super_type   TEXT,
    interfaces   TEXT[] NOT NULL DEFAULT '{}',
    UNIQUE (artifact_id, fqn)
);

CREATE INDEX IF NOT EXISTS idx_classes_fqn ON classes (fqn);
CREATE INDEX IF NOT EXISTS idx_classes_package ON classes (package_name);
