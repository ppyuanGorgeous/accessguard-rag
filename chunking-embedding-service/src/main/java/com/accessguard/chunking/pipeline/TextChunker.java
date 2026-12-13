package com.accessguard.chunking.pipeline;

import com.accessguard.chunking.config.ChunkingProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed-size chunking with overlap: each chunk starts (size - overlap)
 * characters after the previous one, so consecutive chunks share their last/
 * first {@code overlap} characters. Semantic chunking is a documented future
 * improvement (see README).
 */
@Component
public class TextChunker {

    private final int size;
    private final int overlap;

    public TextChunker(ChunkingProperties properties) {
        if (properties.size() <= 0) {
            throw new IllegalArgumentException("chunking.size must be positive, was " + properties.size());
        }
        if (properties.overlap() < 0 || properties.overlap() >= properties.size()) {
            throw new IllegalArgumentException(
                    "chunking.overlap must be in [0, size), was %d for size %d"
                            .formatted(properties.overlap(), properties.size()));
        }
        this.size = properties.size();
        this.overlap = properties.overlap();
    }

    public List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> chunks = new ArrayList<>();
        int step = size - overlap;
        for (int start = 0; start < text.length(); start += step) {
            int end = Math.min(start + size, text.length());
            chunks.add(text.substring(start, end));
            if (end == text.length()) {
                break;
            }
        }
        return chunks;
    }
}
