package com.accessguard.retrieval.search;

/** A retrieved chunk with its k-NN relevance score, in rank order. */
public record ScoredChunk(RetrievedChunk chunk, double score) {
}
