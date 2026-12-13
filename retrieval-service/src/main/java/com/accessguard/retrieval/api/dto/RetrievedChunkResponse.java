package com.accessguard.retrieval.api.dto;

import com.accessguard.retrieval.search.ScoredChunk;

import java.util.UUID;

public record RetrievedChunkResponse(
        UUID documentId,
        String title,
        int chunkIndex,
        double score,
        String text) {

    public static RetrievedChunkResponse from(ScoredChunk scored) {
        return new RetrievedChunkResponse(
                UUID.fromString(scored.chunk().documentId()),
                scored.chunk().sourceDocTitle(),
                scored.chunk().chunkIndex(),
                scored.score(),
                scored.chunk().text());
    }
}
