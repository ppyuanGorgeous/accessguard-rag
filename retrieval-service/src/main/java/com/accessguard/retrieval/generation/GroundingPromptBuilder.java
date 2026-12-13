package com.accessguard.retrieval.generation;

import com.accessguard.retrieval.search.ScoredChunk;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Builds the grounding context and the citation list from the same retrieval
 * result, in the same order - so the [n] markers the prompt asks Claude to
 * use line up exactly with citations[n-1] in the response.
 */
@Component
public class GroundingPromptBuilder {

    static final String SYSTEM_TEMPLATE = """
            You are a workplace assistant answering questions using ONLY the numbered
            source excerpts below. These excerpts are the only documents this specific
            user has been granted access to - other documents may exist in the system
            but are not visible to them, and that is intentional.

            Rules:
            - Answer strictly from the excerpts. Do not use outside or general knowledge,
              even if you are confident about the answer.
            - Every claim in your answer must be traceable to one or more excerpts. Cite
              the source of each claim inline using its bracketed number, e.g. [1] or [2][3].
            - If the excerpts do not contain enough information to answer, say so plainly
              instead of guessing or filling gaps from outside knowledge.

            Sources:
            %s
            """;

    public String buildSystemPrompt(List<ScoredChunk> chunks) {
        StringBuilder sources = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            ScoredChunk chunk = chunks.get(i);
            sources.append("[%d] (%s)\n%s\n\n".formatted(
                    i + 1, chunk.chunk().sourceDocTitle(), chunk.chunk().text()));
        }
        return SYSTEM_TEMPLATE.formatted(sources.toString().stripTrailing());
    }

    public List<Citation> buildCitations(List<ScoredChunk> chunks) {
        List<Citation> citations = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            ScoredChunk chunk = chunks.get(i);
            citations.add(new Citation(
                    i + 1,
                    UUID.fromString(chunk.chunk().documentId()),
                    chunk.chunk().sourceDocTitle(),
                    chunk.chunk().chunkIndex()));
        }
        return citations;
    }
}
