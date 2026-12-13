-- DLQ replay tooling (Week 5 Step B) needs its own audit trail entry: a
-- manual replay is an administrative action that re-triggers a permission
-- sync, which is itself security-relevant and worth a durable row separate
-- from the original SYNC_FAILURE it resolves.
--
-- Postgres names an inline column CHECK constraint <table>_<column>_check
-- when none is given explicitly - audit_log_event_type_check here. The
-- append-only trigger only fires on UPDATE/DELETE of rows, so altering the
-- table's own constraint (DDL, not a row mutation) is unaffected by it.
ALTER TABLE audit_log DROP CONSTRAINT audit_log_event_type_check;
ALTER TABLE audit_log ADD CONSTRAINT audit_log_event_type_check
    CHECK (event_type IN ('QUERY', 'PERMISSION_CHANGE', 'SYNC_FAILURE', 'DRIFT_DETECTED', 'SYNC_REPLAYED'));
