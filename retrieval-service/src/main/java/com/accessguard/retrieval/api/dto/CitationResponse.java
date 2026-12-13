package com.accessguard.retrieval.api.dto;

import com.accessguard.retrieval.generation.Citation;

import java.util.UUID;

public record CitationResponse(int index, UUID documentId, String title, int chunkIndex) {

    public static CitationResponse from(Citation citation) {
        return new CitationResponse(citation.index(), citation.documentId(), citation.title(), citation.chunkIndex());
    }
}
