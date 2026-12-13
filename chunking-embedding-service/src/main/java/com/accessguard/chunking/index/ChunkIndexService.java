package com.accessguard.chunking.index;

import com.accessguard.chunking.acl.InitialAcl;
import com.accessguard.events.DocumentUploadedEvent;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.bulk.BulkResponseItem;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static com.accessguard.chunking.index.IndexInitializer.INDEX_NAME;

@Service
public class ChunkIndexService {

    private final OpenSearchClient client;

    public ChunkIndexService(OpenSearchClient client) {
        this.client = client;
    }

    /**
     * Replace-then-index makes event reprocessing idempotent: chunk ids are
     * deterministic (name-based UUID of documentId:chunkIndex), and any stale
     * chunks from a previous, longer version of the document are removed
     * before the new set is written.
     *
     * The initial ACL covers grants existing at embed time; every later
     * change is the Permission Sync Service's job.
     */
    public void reindexDocument(DocumentUploadedEvent event, List<String> chunks, List<float[]> embeddings,
                                InitialAcl acl) {
        try {
            deleteExistingChunks(event.documentId());

            BulkRequest.Builder bulk = new BulkRequest.Builder().refresh(Refresh.True);
            for (int i = 0; i < chunks.size(); i++) {
                String chunkId = deterministicChunkId(event.documentId(), i);
                ChunkDocument document = new ChunkDocument(
                        chunkId,
                        event.documentId().toString(),
                        event.tenantId().toString(),
                        chunks.get(i),
                        embeddings.get(i),
                        acl.allowedPrincipalIds(),
                        acl.deniedPrincipalIds(),
                        event.title(),
                        i);
                bulk.operations(op -> op.index(idx -> idx
                        .index(INDEX_NAME)
                        .id(chunkId)
                        .document(document)));
            }

            BulkResponse response = client.bulk(bulk.build());
            if (response.errors()) {
                String firstError = response.items().stream()
                        .map(BulkResponseItem::error)
                        .filter(error -> error != null)
                        .findFirst()
                        .map(error -> error.reason())
                        .orElse("unknown bulk error");
                throw new ChunkIndexException("Bulk indexing failed for document %s: %s"
                        .formatted(event.documentId(), firstError));
            }
        } catch (IOException e) {
            throw new ChunkIndexException("Failed to index chunks for document %s: %s"
                    .formatted(event.documentId(), e.getMessage()), e);
        }
    }

    private void deleteExistingChunks(UUID documentId) throws IOException {
        client.deleteByQuery(d -> d
                .index(INDEX_NAME)
                .query(q -> q.term(t -> t
                        .field("document_id")
                        .value(FieldValue.of(documentId.toString()))))
                .refresh(true));
    }

    private String deterministicChunkId(UUID documentId, int chunkIndex) {
        return UUID.nameUUIDFromBytes(
                (documentId + ":" + chunkIndex).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
