package com.accessguard.retrieval.search;

import com.accessguard.retrieval.config.OpenSearchProperties;
import com.accessguard.retrieval.config.RetrievalProperties;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * The ACL-pre-filtered k-NN retrieval. Clause semantics follow the plan doc
 * §2 exactly:
 *
 *  - term  tenant_id            : hard boundary, so a bug in principal
 *                                 resolution can never cross a tenant
 *  - terms allowed_principal_ids: any of the caller's principal set (self +
 *                                 current groups) may match - OR semantics
 *  - must_not terms denied_...  : a deny reachable through ANY of the
 *                                 caller's identities blocks the chunk even
 *                                 when an allow matches - deny always wins
 *
 * One deliberate deviation from the doc's literal JSON: the ACL bool sits
 * INSIDE the knn query's filter parameter, not wrapped around the knn clause.
 * A bool-wrapped knn shortlists the global top-K first and only then
 * intersects with the filters - which is post-filtering wearing a filter's
 * clothes: inaccessible chunks consume the K budget (starving results) and
 * the engine scores chunks the caller must never see. knn.filter applies the
 * ACL during graph traversal, so the top-K is computed only over chunks the
 * caller is allowed to see - the doc's stated intent, made literal.
 */
@Service
public class ChunkSearchService {

    private final OpenSearchClient client;
    private final OpenSearchProperties openSearchProperties;
    private final RetrievalProperties retrievalProperties;

    public ChunkSearchService(OpenSearchClient client,
                              OpenSearchProperties openSearchProperties,
                              RetrievalProperties retrievalProperties) {
        this.client = client;
        this.openSearchProperties = openSearchProperties;
        this.retrievalProperties = retrievalProperties;
    }

    public List<ScoredChunk> search(UUID tenantId, List<UUID> principalSet, float[] queryEmbedding) {
        List<FieldValue> principalValues = principalSet.stream()
                .map(id -> FieldValue.of(id.toString()))
                .toList();
        Query aclFilter = Query.of(q -> q.bool(b -> b
                .filter(f -> f.term(t -> t
                        .field("tenant_id")
                        .value(FieldValue.of(tenantId.toString()))))
                .filter(f -> f.terms(t -> t
                        .field("allowed_principal_ids")
                        .terms(tv -> tv.value(principalValues))))
                .mustNot(mn -> mn.terms(t -> t
                        .field("denied_principal_ids")
                        .terms(tv -> tv.value(principalValues))))));
        try {
            SearchResponse<RetrievedChunk> response = client.search(s -> s
                            .index(openSearchProperties.index())
                            .size(retrievalProperties.topK())
                            .source(src -> src.filter(f -> f.excludes("embedding")))
                            .query(q -> q.knn(k -> k
                                    .field("embedding")
                                    .vector(queryEmbedding)
                                    .k(retrievalProperties.topK())
                                    .filter(aclFilter))),
                    RetrievedChunk.class);
            return response.hits().hits().stream()
                    .map(hit -> new ScoredChunk(hit.source(), hit.score() != null ? hit.score() : 0.0))
                    .toList();
        } catch (IOException e) {
            throw new RetrievalException("Chunk search failed: " + e.getMessage(), e);
        }
    }
}
