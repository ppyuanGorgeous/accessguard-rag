package com.accessguard.retrieval.generation;

import java.util.List;

public record GroundedAnswer(String answer, List<Citation> citations) {

    private static final String NO_ACCESSIBLE_INFO =
            "No accessible information found. Either nothing in the index matches this question, "
                    + "or you don't currently have access to documents that would answer it.";

    /**
     * Returned when retrieval finds nothing, instead of calling Claude at all.
     * This is a security behavior, not a UX shortcut: with zero grounding
     * chunks, any answer the model produced would come from its own general
     * knowledge rather than this tenant's documents - indistinguishable, from
     * the user's side, from a real grounded answer about content they may not
     * actually be allowed to see. Short-circuiting here is what keeps "the
     * model can't leak what it was never given" true in practice, not just
     * in theory.
     */
    public static GroundedAnswer noAccessibleInformation() {
        return new GroundedAnswer(NO_ACCESSIBLE_INFO, List.of());
    }
}
