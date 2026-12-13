-- Identity & Permission Service: source of truth for tenants, principals and
-- group memberships. document_permissions is added in Week 3 alongside the
-- grant/revoke API (see access-controlled-rag-build-plan.md §4).

CREATE TABLE tenants (
    id         uuid PRIMARY KEY,
    name       text        NOT NULL,
    created_at timestamptz NOT NULL
);

-- Users and groups unified, per the plan doc. GROUP-in-GROUP nesting is
-- rejected at the service layer (v1 constraint): the schema cannot express
-- "member must be a USER" without a trigger, and the service check keeps
-- Week 4's principal resolution a single lookup instead of a graph walk.
CREATE TABLE principals (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenants (id),
    type         text NOT NULL CHECK (type IN ('USER', 'GROUP')),
    external_id  text NOT NULL,
    display_name text NOT NULL,
    -- An IdP subject (e.g. Okta sub) must map to exactly one principal per tenant.
    CONSTRAINT uq_principals_tenant_external_id UNIQUE (tenant_id, external_id)
);

CREATE INDEX idx_principals_tenant_id ON principals (tenant_id);

CREATE TABLE group_memberships (
    group_id  uuid NOT NULL REFERENCES principals (id) ON DELETE CASCADE,
    member_id uuid NOT NULL REFERENCES principals (id) ON DELETE CASCADE,
    PRIMARY KEY (group_id, member_id)
);

-- Week 4 resolves "every group user X belongs to" at query time; this index
-- makes that lookup cheap in the direction the PK doesn't cover.
CREATE INDEX idx_group_memberships_member_id ON group_memberships (member_id);
