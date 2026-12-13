-- Source-of-truth ACL: who is explicitly granted READ or explicitly DENIED
-- on a document. Absence of a row means "not granted" - distinct from DENY,
-- which exists for the group-exception case and overrides any allow.
--
-- document_id is deliberately NOT a foreign key: the documents table lives in
-- ingestion-service's schema (same boundary rationale as Week 2).
--
-- The unique constraint makes grants an upsert: a principal is either READ
-- or DENY on a document, never both, so granting a new level replaces the
-- old row. Its index also serves the Permission Sync Service's hot query
-- (all permissions for one document).

CREATE TABLE document_permissions (
    id           uuid PRIMARY KEY,
    document_id  uuid NOT NULL,
    principal_id uuid NOT NULL REFERENCES principals (id) ON DELETE CASCADE,
    access_level text NOT NULL CHECK (access_level IN ('READ', 'DENY')),
    granted_at   timestamptz NOT NULL,
    CONSTRAINT uq_document_permissions_doc_principal UNIQUE (document_id, principal_id)
);
