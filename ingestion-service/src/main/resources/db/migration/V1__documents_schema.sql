-- Document Ingestion Service: owns the raw document lifecycle metadata.
--
-- tenant_id and owner_principal_id logically reference identity-service data,
-- but are deliberately NOT foreign keys: that data lives in another service's
-- schema, and a cross-boundary constraint would couple the services at the
-- database layer. Until Week 4 introduces an authenticated context, these ids
-- are trusted from the caller.

CREATE TABLE documents (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL,
    owner_principal_id uuid NOT NULL,
    s3_key             text NOT NULL,
    title              text NOT NULL,
    status             text NOT NULL CHECK (status IN ('UPLOADED', 'CHUNKING', 'EMBEDDED', 'FAILED')),
    -- Addition to the plan doc's table: a bare FAILED status isn't actionable.
    -- The reason makes failures inspectable through the API, not just in logs.
    failure_reason     text,
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL
);

CREATE INDEX idx_documents_tenant_id ON documents (tenant_id);
