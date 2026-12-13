package com.accessguard.retrieval.generation;

import com.accessguard.retrieval.search.RetrievedChunk;
import com.accessguard.retrieval.search.ScoredChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GroundingPromptBuilderTest {

    private final GroundingPromptBuilder builder = new GroundingPromptBuilder();

    @Test
    void systemPromptIncludesEachChunkNumberedAndTitled() {
        List<ScoredChunk> chunks = List.of(
                scored("doc-a", "Onboarding Guide", "New hires start here.", 0),
                scored("doc-b", "Security Policy", "Rotate keys every 90 days.", 2));

        String prompt = builder.buildSystemPrompt(chunks);

        assertThat(prompt)
                .contains("[1] (Onboarding Guide)")
                .contains("New hires start here.")
                .contains("[2] (Security Policy)")
                .contains("Rotate keys every 90 days.");
        // Ordering: chunk 1 must appear before chunk 2 in the text.
        assertThat(prompt.indexOf("[1]")).isLessThan(prompt.indexOf("[2]"));
    }

    @Test
    void systemPromptInstructsAnswerOnlyFromSourcesAndToCite() {
        String prompt = builder.buildSystemPrompt(List.of(scored("doc-a", "Doc", "text", 0)));

        assertThat(prompt).containsIgnoringCase("only");
        assertThat(prompt).containsIgnoringCase("cite");
    }

    @Test
    void citationsMatchSourceNumbersAndPreserveOrder() {
        List<ScoredChunk> chunks = List.of(
                scored("11111111-1111-1111-1111-111111111111", "First Doc", "a", 3),
                scored("22222222-2222-2222-2222-222222222222", "Second Doc", "b", 7));

        List<Citation> citations = builder.buildCitations(chunks);

        assertThat(citations).hasSize(2);
        assertThat(citations.get(0).index()).isEqualTo(1);
        assertThat(citations.get(0).documentId().toString()).isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(citations.get(0).title()).isEqualTo("First Doc");
        assertThat(citations.get(0).chunkIndex()).isEqualTo(3);
        assertThat(citations.get(1).index()).isEqualTo(2);
        assertThat(citations.get(1).documentId().toString()).isEqualTo("22222222-2222-2222-2222-222222222222");
    }

    @Test
    void emptyChunkListProducesEmptyCitationsAndNoSourceContent() {
        assertThat(builder.buildCitations(List.of())).isEmpty();
        // The instructions themselves legitimately mention "[1]" as a format
        // example, so assert on the absence of the per-chunk "Sources:" body
        // rather than on the literal marker.
        assertThat(builder.buildSystemPrompt(List.of()).stripTrailing()).endsWith("Sources:");
    }

    private ScoredChunk scored(String documentId, String title, String text, int chunkIndex) {
        return new ScoredChunk(
                new RetrievedChunk("chunk-" + documentId, documentId, "tenant", text, title, chunkIndex),
                0.9);
    }
}
