package com.accessguard.chunking.status;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Writes status transitions into ingestion-service's documents schema — the
 * agreed boundary compromise: pipeline status is jointly-owned state, and the
 * plan doc keeps ingestion a pure producer, so the alternative (a status
 * event consumed by ingestion) contradicts the doc. Plain JDBC on purpose:
 * this service touches exactly one column set, no entity mapping warranted.
 */
@Repository
public class DocumentStatusRepository {

    private static final int MAX_REASON_LENGTH = 500;

    private final JdbcTemplate jdbcTemplate;

    public DocumentStatusRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Returns 0 when the document is unknown (stale or replayed event). */
    public int markChunking(UUID documentId) {
        return jdbcTemplate.update("""
                UPDATE documents.documents
                SET status = 'CHUNKING', failure_reason = NULL, updated_at = now()
                WHERE id = ?
                """, documentId);
    }

    public void markEmbedded(UUID documentId) {
        jdbcTemplate.update("""
                UPDATE documents.documents
                SET status = 'EMBEDDED', failure_reason = NULL, updated_at = now()
                WHERE id = ?
                """, documentId);
    }

    public void markFailed(UUID documentId, String reason) {
        String truncated = reason.length() > MAX_REASON_LENGTH
                ? reason.substring(0, MAX_REASON_LENGTH)
                : reason;
        jdbcTemplate.update("""
                UPDATE documents.documents
                SET status = 'FAILED', failure_reason = ?, updated_at = now()
                WHERE id = ?
                """, truncated, documentId);
    }
}
