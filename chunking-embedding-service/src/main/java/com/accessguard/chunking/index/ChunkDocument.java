package com.accessguard.chunking.index;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Shape of one document in the document-chunks index, exactly per plan doc §2. */
public record ChunkDocument(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("document_id") String documentId,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("text") String text,
        @JsonProperty("embedding") float[] embedding,
        @JsonProperty("allowed_principal_ids") List<String> allowedPrincipalIds,
        @JsonProperty("denied_principal_ids") List<String> deniedPrincipalIds,
        @JsonProperty("source_doc_title") String sourceDocTitle,
        @JsonProperty("chunk_index") int chunkIndex) {
}
