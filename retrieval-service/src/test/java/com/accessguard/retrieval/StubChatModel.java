package com.accessguard.retrieval;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

/**
 * Deterministic stand-in for Bedrock Claude: echoes the system prompt's
 * source titles into the answer so tests can assert on generation content
 * without ever calling Bedrock. Real Claude calls are never exercised in the
 * automated test suite.
 *
 * Also simulates a Bedrock/generation failure on demand: a question
 * containing {@link #FAILURE_TRIGGER} makes this stub throw, the same shape
 * of failure a real Bedrock quota/throttling error produces, so tests can
 * assert on what the rest of the request pipeline does when generation
 * fails after retrieval already succeeded.
 */
public class StubChatModel implements ChatModel {

    public static final String FAILURE_TRIGGER = "TRIGGER_GENERATION_FAILURE";

    @Override
    public ChatResponse call(Prompt prompt) {
        String userText = prompt.getInstructions().stream()
                .filter(m -> m.getMessageType().name().equals("USER"))
                .map(Message::getText)
                .findFirst()
                .orElse("");
        if (userText.contains(FAILURE_TRIGGER)) {
            throw new RuntimeException("Simulated Bedrock generation failure");
        }

        String systemText = prompt.getInstructions().stream()
                .filter(m -> m.getMessageType().name().equals("SYSTEM"))
                .map(Message::getText)
                .findFirst()
                .orElse("");
        String reply = systemText.isBlank()
                ? "stub answer with no sources"
                : "stub answer grounded in: " + systemText;
        Generation generation = new Generation(
                new AssistantMessage(reply), ChatGenerationMetadata.NULL);
        return new ChatResponse(List.of(generation));
    }
}
