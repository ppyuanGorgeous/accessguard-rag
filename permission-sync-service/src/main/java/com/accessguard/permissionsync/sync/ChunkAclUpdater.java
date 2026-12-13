package com.accessguard.permissionsync.sync;

import com.accessguard.permissionsync.acl.AclSnapshot;
import com.accessguard.permissionsync.config.OpenSearchProperties;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.bulk.BulkResponseItem;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Script-free by design: OpenSearch Serverless vector-search collections do
 * not support inline or stored scripts, so the original update_by_query +
 * Painless-script approach (rewrite the ACL fields server-side in place)
 * cannot run there at all - a hard platform limitation, not a config/auth
 * gap. This search-then-bulk-doc-update approach uses only a plain "doc"
 * merge (no script), so the exact same code runs identically against local
 * self-managed OpenSearch and OpenSearch Serverless - one path, not an
 * environment-specific branch.
 */
@Component
public class ChunkAclUpdater {

    /** Generous for this project's demo-scale chunk counts per document; a true scroll isn't needed. */
    private static final int MAX_CHUNKS_PER_DOCUMENT = 2000;

    private final OpenSearchClient client;
    private final OpenSearchProperties properties;

    public ChunkAclUpdater(OpenSearchClient client, OpenSearchProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public long applySnapshot(UUID documentId, AclSnapshot snapshot) {
        try {
            List<String> chunkIds = findChunkIds(documentId);
            if (chunkIds.isEmpty()) {
                return 0L;
            }
            applyDocUpdate(chunkIds, snapshot);
            return chunkIds.size();
        } catch (SyncFailureException e) {
            throw e;
        } catch (Exception e) {
            throw new SyncFailureException(
                    "OpenSearch ACL update failed for document %s: %s".formatted(documentId, e.getMessage()), e);
        }
    }

    private List<String> findChunkIds(UUID documentId) throws Exception {
        SearchResponse<Void> response = client.search(s -> s
                        .index(properties.index())
                        .query(q -> q.term(t -> t
                                .field("document_id")
                                .value(FieldValue.of(documentId.toString()))))
                        .source(src -> src.fetch(false))
                        .size(MAX_CHUNKS_PER_DOCUMENT),
                Void.class);
        return response.hits().hits().stream().map(hit -> hit.id()).toList();
    }

    private void applyDocUpdate(List<String> chunkIds, AclSnapshot snapshot) throws Exception {
        Map<String, Object> doc = Map.of(
                "allowed_principal_ids", snapshot.allowedPrincipalIds(),
                "denied_principal_ids", snapshot.deniedPrincipalIds());

        BulkRequest.Builder bulk = new BulkRequest.Builder().refresh(Refresh.True);
        for (String chunkId : chunkIds) {
            bulk.operations(op -> op.update(u -> u
                    .index(properties.index())
                    .id(chunkId)
                    .document(doc)));
        }
        BulkResponse response = client.bulk(bulk.build());
        if (response.errors()) {
            String firstError = response.items().stream()
                    .map(BulkResponseItem::error)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .map(e -> e.reason())
                    .orElse("unknown bulk item error");
            throw new SyncFailureException("OpenSearch ACL bulk update reported an error: " + firstError);
        }
    }
}
