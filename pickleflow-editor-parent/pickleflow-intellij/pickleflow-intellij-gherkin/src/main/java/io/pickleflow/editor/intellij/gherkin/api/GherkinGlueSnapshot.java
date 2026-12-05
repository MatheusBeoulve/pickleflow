package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * Vocabulary and PSI target resolvers contributed by a host-language plugin (such as PickleFlow for Java).
 *
 * @param vocabulary   contributed tags, steps, parameter types, DocString content types, variables, and syntax rules
 * @param stepResolver maps {@code StepType.id()} to its navigating {@link PsiElement}, or {@code null}
 * @param tagResolver  maps {@code TagType.id()} to its navigating {@link PsiElement}, or {@code null}
 */
public record GherkinGlueSnapshot(
        @NotNull GherkinVocabulary vocabulary,
        @NotNull Function<String, @Nullable PsiElement> stepResolver,
        @NotNull Function<String, @Nullable PsiElement> tagResolver) {

    public static final GherkinGlueSnapshot EMPTY =
            new GherkinGlueSnapshot(GherkinVocabulary.builder().build(), id -> null, id -> null);

    public GherkinGlueSnapshot {
        Objects.requireNonNull(vocabulary, "vocabulary");
        Objects.requireNonNull(stepResolver, "stepResolver");
        Objects.requireNonNull(tagResolver, "tagResolver");
    }
}
