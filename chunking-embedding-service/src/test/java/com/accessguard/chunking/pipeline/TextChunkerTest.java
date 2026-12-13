package com.accessguard.chunking.pipeline;

import com.accessguard.chunking.config.ChunkingProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker(new ChunkingProperties(10, 3));

    @Test
    void textShorterThanOneChunkYieldsSingleChunk() {
        assertThat(chunker.split("short")).containsExactly("short");
    }

    @Test
    void textExactlyOneChunkYieldsSingleChunk() {
        assertThat(chunker.split("0123456789")).containsExactly("0123456789");
    }

    @Test
    void chunksAdvanceBySizeMinusOverlap() {
        // size 10, overlap 3 -> step 7: starts at 0, 7, 14, ...
        List<String> chunks = chunker.split("abcdefghijklmnopqrstu"); // 21 chars

        assertThat(chunks).containsExactly(
                "abcdefghij",  // [0, 10)
                "hijklmnopq",  // [7, 17)
                "opqrstu");    // [14, 21)
    }

    @Test
    void consecutiveChunksShareExactlyTheOverlap() {
        List<String> chunks = chunker.split("abcdefghijklmnopqrstu");

        for (int i = 1; i < chunks.size(); i++) {
            String previousTail = chunks.get(i - 1).substring(chunks.get(i - 1).length() - 3);
            String currentHead = chunks.get(i).substring(0, 3);
            assertThat(currentHead).isEqualTo(previousTail);
        }
    }

    @Test
    void reassemblingChunksWithoutOverlapReconstructsTheText() {
        String text = "The quick brown fox jumps over the lazy dog again and again.";
        List<String> chunks = chunker.split(text);

        StringBuilder reassembled = new StringBuilder(chunks.get(0));
        for (int i = 1; i < chunks.size(); i++) {
            reassembled.append(chunks.get(i).substring(3));
        }
        assertThat(reassembled.toString()).isEqualTo(text);
    }

    @Test
    void noTrailingRuntChunkWhenTextEndsExactlyOnAChunkBoundary() {
        // 17 chars: [0,10) then [7,17) - the second chunk ends exactly at the
        // text end, so no third chunk may be emitted.
        List<String> chunks = chunker.split("abcdefghijklmnopq");

        assertThat(chunks).containsExactly("abcdefghij", "hijklmnopq");
    }

    @Test
    void blankTextYieldsNoChunks() {
        assertThat(chunker.split(null)).isEmpty();
        assertThat(chunker.split("")).isEmpty();
        assertThat(chunker.split("   \n\t ")).isEmpty();
    }

    @Test
    void zeroOverlapProducesDisjointChunks() {
        TextChunker noOverlap = new TextChunker(new ChunkingProperties(5, 0));

        assertThat(noOverlap.split("abcdefghij")).containsExactly("abcde", "fghij");
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TextChunker(new ChunkingProperties(0, 0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TextChunker(new ChunkingProperties(10, 10)))
                .withMessageContaining("overlap");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TextChunker(new ChunkingProperties(10, -1)));
    }
}
