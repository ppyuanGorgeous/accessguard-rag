package com.accessguard.retrieval.generation;

import com.accessguard.retrieval.search.ScoredChunk;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AnswerService {

    private final ChatClient chatClient;
    private final GroundingPromptBuilder promptBuilder;

    public AnswerService(ChatClient chatClient, GroundingPromptBuilder promptBuilder) {
        this.chatClient = chatClient;
        this.promptBuilder = promptBuilder;
    }

    public GroundedAnswer answer(String question, List<ScoredChunk> chunks) {
        if (chunks.isEmpty()) {
            return GroundedAnswer.noAccessibleInformation();
        }
        String systemPrompt = promptBuilder.buildSystemPrompt(chunks);
        String answer = chatClient.prompt()
                .system(systemPrompt)
                .user(question)
                .call()
                .content();
        return new GroundedAnswer(answer, promptBuilder.buildCitations(chunks));
    }
}
