package com.accessguard.retrieval.search;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A chunk that passed the ACL pre-filter and scored into the top-K: a
 * projection of the indexed document (the embedding is excluded from _source
 * at query time; the ACL arrays and any future fields are simply not mapped).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RetrievedChunk(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("document_id") String documentId,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("text") String text,
        @JsonProperty("source_doc_title") String sourceDocTitle,
        @JsonProperty("chunk_index") int chunkIndex) {
}
