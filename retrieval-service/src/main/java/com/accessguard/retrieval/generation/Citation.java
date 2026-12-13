package com.accessguard.retrieval.generation;

import java.util.UUID;

/**
 * One entry in the structured citations list. The index matches the [n]
 * marker the prompt instructs Claude to use in the answer text - built by
 * our code from the retrieval result, never parsed out of the model's prose,
 * so the citation trail is exact and audit-consistent even if the model's
 * in-text formatting is inconsistent.
 */
public record Citation(int index, UUID documentId, String title, int chunkIndex) {
}
