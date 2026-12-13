package com.accessguard.retrieval.generation;

import com.accessguard.retrieval.StubChatModel;
import com.accessguard.retrieval.search.RetrievedChunk;
import com.accessguard.retrieval.search.ScoredChunk;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerServiceTest {

    private final AnswerService answerService = new AnswerService(
            ChatClient.builder(new StubChatModel()).build(), new GroundingPromptBuilder());

    @Test
    void zeroChunksShortCircuitsWithoutCallingTheModel() {
        // Security behavior, not a UX shortcut: with no grounding chunks, any
        // model answer would come from general knowledge, not this tenant's
        // documents - indistinguishable from a real grounded answer to the user.
        GroundedAnswer answer = answerService.answer("anything", List.of());

        assertThat(answer.answer()).contains("No accessible information found");
        assertThat(answer.citations()).isEmpty();
    }

    @Test
    void nonEmptyChunksProduceGroundedAnswerWithMatchingCitations() {
        UUID documentId = UUID.randomUUID();
        ScoredChunk chunk = new ScoredChunk(
                new RetrievedChunk("c1", documentId.toString(), "tenant", "the policy text", "HR Policy", 0),
                0.95);

        GroundedAnswer answer = answerService.answer("what is the policy?", List.of(chunk));

        assertThat(answer.answer()).contains("HR Policy");
        assertThat(answer.citations()).hasSize(1);
        assertThat(answer.citations().getFirst().documentId()).isEqualTo(documentId);
        assertThat(answer.citations().getFirst().index()).isEqualTo(1);
    }
}
