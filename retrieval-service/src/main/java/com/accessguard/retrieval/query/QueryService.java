package com.accessguard.retrieval.query;

import com.accessguard.retrieval.auth.AuthContext;
import com.accessguard.retrieval.auth.PrincipalSetResolver;
import com.accessguard.retrieval.search.ChunkSearchService;
import com.accessguard.retrieval.search.ScoredChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * The permission-enforced retrieval flow: resolve who the caller is allowed
 * to act as (fresh, per request), embed the question in the same vector
 * space as the chunks, and let OpenSearch filter-then-score.
 */
@Service
public class QueryService {

    private static final Logger log = LoggerFactory.getLogger(QueryService.class);

    private final PrincipalSetResolver principalSetResolver;
    private final EmbeddingModel embeddingModel;
    private final ChunkSearchService chunkSearchService;

    public QueryService(PrincipalSetResolver principalSetResolver,
                        EmbeddingModel embeddingModel,
                        ChunkSearchService chunkSearchService) {
        this.principalSetResolver = principalSetResolver;
        this.embeddingModel = embeddingModel;
        this.chunkSearchService = chunkSearchService;
    }

    public List<ScoredChunk> retrieve(AuthContext context, String question) {
        List<UUID> principalSet = principalSetResolver.resolve(context);
        float[] queryEmbedding = embeddingModel.embed(question);
        List<ScoredChunk> chunks = chunkSearchService.search(context.tenantId(), principalSet, queryEmbedding);
        log.info("Retrieved {} chunks for principal {} (principal set size {}) in tenant {}",
                chunks.size(), context.principalId(), principalSet.size(), context.tenantId());
        return chunks;
    }
}
