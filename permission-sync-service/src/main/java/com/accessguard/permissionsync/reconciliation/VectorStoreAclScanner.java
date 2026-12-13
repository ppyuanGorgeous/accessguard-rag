package com.accessguard.permissionsync.reconciliation;

import com.accessguard.permissionsync.config.OpenSearchProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads the vector store's CURRENT ACL metadata in one aggregation query -
 * never a query per document or per chunk. A terms aggregation buckets
 * chunks by document_id, and each bucket's top_hits(1) sub-aggregation
 * samples a single chunk's ACL arrays: every chunk of one document always
 * carries an identical snapshot (ChunkAclUpdater writes the same arrays onto
 * all of them in one update_by_query), so one sample per document is
 * sufficient and per-chunk comparison would be redundant work.
 */
@Component
public class VectorStoreAclScanner {

    /** Generous for a single-tenant demo/dev deployment; revisit if the document count grows well beyond this. */
    private static final int MAX_DOCUMENTS_PER_SCAN = 10_000;

    private final OpenSearchClient client;
    private final OpenSearchProperties properties;

    public VectorStoreAclScanner(OpenSearchClient client, OpenSearchProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public List<VectorStoreAclSnapshot> scan() {
        try {
            SearchResponse<JsonNode> response = client.search(s -> s
                            .index(properties.index())
                            .size(0)
                            .aggregations("by_document", a -> a
                                    .terms(t -> t.field("document_id").size(MAX_DOCUMENTS_PER_SCAN))
                                    .aggregations("sample", sa -> sa
                                            .topHits(th -> th
                                                    .size(1)
                                                    .source(src -> src.filter(f -> f
                                                            .includes("allowed_principal_ids", "denied_principal_ids")))))),
                    JsonNode.class);

            List<VectorStoreAclSnapshot> snapshots = new ArrayList<>();
            for (var bucket : response.aggregations().get("by_document").sterms().buckets().array()) {
                UUID documentId = UUID.fromString(bucket.key());
                var hits = bucket.aggregations().get("sample").topHits().hits().hits();
                if (hits.isEmpty()) {
                    continue;
                }
                JsonNode source = hits.getFirst().source().to(JsonNode.class);
                snapshots.add(new VectorStoreAclSnapshot(
                        documentId,
                        toStringList(source.get("allowed_principal_ids")),
                        toStringList(source.get("denied_principal_ids"))));
            }
            return snapshots;
        } catch (Exception e) {
            throw new ReconciliationScanException("Vector store ACL scan failed: " + e.getMessage(), e);
        }
    }

    private List<String> toStringList(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array != null) {
            array.forEach(node -> values.add(node.asText()));
        }
        return values;
    }
}
