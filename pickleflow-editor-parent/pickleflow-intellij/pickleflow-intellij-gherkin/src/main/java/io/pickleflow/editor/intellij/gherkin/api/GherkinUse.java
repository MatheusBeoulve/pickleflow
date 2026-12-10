package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * An element of a feature file that refers to a glue declaration: a step, a value of an Examples table, or a tag.
 * One element is one use, however many of its parts refer to the declaration, as a step holding two values a
 * parameter type converts.
 *
 * @param element its PSI element, which navigates to it
 * @param part    which part of a feature it is
 */
public record GherkinUse(@NotNull PsiElement element, @NotNull Part part) {

    /** The parts of a feature that refer to glue. */
    public enum Part {
        /** A step: by its text, its values, its table or its DocString. */
        STEP,
        /** A value of an Examples table, which its column's {@code <column>}s pass to their steps. */
        EXAMPLES_VALUE,
        /** A tag, or one of its attributes. */
        TAG
    }

    public GherkinUse {
        Objects.requireNonNull(element, "element");
        Objects.requireNonNull(part, "part");
    }
}
