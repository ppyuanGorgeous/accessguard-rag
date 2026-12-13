-- Append-only audit trail: the record a security review points to as proof
-- permissions were enforced correctly. event_type covers four cases -
-- QUERY and PERMISSION_CHANGE and SYNC_FAILURE per the plan doc, plus
-- DRIFT_DETECTED (an addition: the reconciliation job's findings are
-- themselves a security signal worth a durable row, not just a log line).
--
-- document_id has no dedicated column (the plan doc's table doesn't define
-- one) - it lives inside payload for the event types that have one, queried
-- via the functional index below.

CREATE TABLE audit_log (
    id           uuid PRIMARY KEY,
    event_type   text  NOT NULL CHECK (event_type IN ('QUERY', 'PERMISSION_CHANGE', 'SYNC_FAILURE', 'DRIFT_DETECTED')),
    tenant_id    uuid  NOT NULL,
    principal_id uuid,
    payload      jsonb NOT NULL,
    created_at   timestamptz NOT NULL
);

CREATE INDEX idx_audit_log_principal_id ON audit_log (principal_id);
CREATE INDEX idx_audit_log_payload_document_id ON audit_log (((payload ->> 'documentId')));

-- Append-only enforced with a trigger, not a REVOKE: Postgres table owners
-- bypass ACL checks entirely (ownership grants unrevokable DML rights, only
-- DDL/DROP ownership is separately meaningful) - REVOKE UPDATE/DELETE FROM
-- the connecting role is a silent no-op when that role also owns the table,
-- which it does here since Flyway runs as the application's own role.
-- Verified empirically against a real table before writing this. A trigger
-- has no such loophole: it fires for every session regardless of who owns
-- or connects to the table. If a correction is ever genuinely needed, it
-- happens by dropping the trigger via a superuser migration, never through
-- the application - the whole point of this table is that its rows cannot
-- be quietly edited by the service that populates it.
CREATE FUNCTION audit_log_reject_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_log_append_only
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_reject_mutation();
