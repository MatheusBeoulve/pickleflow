package io.pickleflow.processor.api;

import java.util.Objects;

/**
 * Thrown when a Gherkin step matches no {@code @Step} definition, carrying a suggested Java method stub snippet.
 */
public class UndefinedStepException extends RuntimeException {

    private final String keyword;
    private final String stepText;
    private final String suggestedSnippet;

    /**
     * Creates an undefined-step exception with its suggested step definition snippet.
     *
     * @param keyword          effective step keyword
     * @param stepText         raw or interpolated step text
     * @param suggestedSnippet copy-pasteable Java step definition stub
     */
    public UndefinedStepException(String keyword, String stepText, String suggestedSnippet) {
        super("No step definition matched: "
                + Objects.requireNonNull(keyword, "keyword") + " "
                + Objects.requireNonNull(stepText, "stepText")
                + "\n\nImplement the step with:\n\n"
                + Objects.requireNonNull(suggestedSnippet, "suggestedSnippet"));
        this.keyword = keyword;
        this.stepText = stepText;
        this.suggestedSnippet = suggestedSnippet;
    }

    /**
     * @return effective step keyword
     */
    public String keyword() {
        return keyword;
    }

    /**
     * @return step text that failed to match
     */
    public String stepText() {
        return stepText;
    }

    /**
     * @return copy-pasteable Java step definition stub
     */
    public String suggestedSnippet() {
        return suggestedSnippet;
    }
}
