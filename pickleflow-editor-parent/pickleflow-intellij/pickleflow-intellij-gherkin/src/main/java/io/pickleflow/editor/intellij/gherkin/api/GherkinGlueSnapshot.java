package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Vocabulary and PSI target resolvers contributed by a host-language plugin (such as PickleFlow for Java), with the
 * glue that exists but that the feature cannot use.
 *
 * <p>The resolvers are what navigation, Find Usages and rename go through: a step or tag in a feature refers to the
 * element they return, and renaming that element renames the step's or tag's text as the glue reads it then.</p>
 *
 * @param vocabulary                contributed tags, steps, parameter types, DocString content types, variables, and
 *                                  syntax rules: what the feature can use, closest glue first
 * @param unavailableSteps          step definitions the feature cannot use, each with why
 * @param unavailableDocStringTypes DocString content types the feature cannot use, each with why
 * @param stepResolver              maps {@code StepType.id()} to its navigating {@link PsiElement}, or {@code null}
 * @param tagResolver               maps {@code TagType.id()} to its navigating {@link PsiElement}, or {@code null}
 * @param attributeResolver         maps a {@code TagType.id()} and one of its attribute names, as a tag writes it, to
 *                                  the attribute's navigating {@link PsiElement}, or {@code null}
 */
public record GherkinGlueSnapshot(
        @NotNull GherkinVocabulary vocabulary,
        @NotNull List<GherkinUnavailableStep> unavailableSteps,
        @NotNull List<GherkinUnavailableDocStringType> unavailableDocStringTypes,
        @NotNull Function<String, @Nullable PsiElement> stepResolver,
        @NotNull Function<String, @Nullable PsiElement> tagResolver,
        @NotNull BiFunction<String, String, @Nullable PsiElement> attributeResolver) {

    public static final GherkinGlueSnapshot EMPTY =
            new GherkinGlueSnapshot(GherkinVocabulary.builder().build(), id -> null, id -> null);

    public GherkinGlueSnapshot {
        Objects.requireNonNull(vocabulary, "vocabulary");
        unavailableSteps = List.copyOf(unavailableSteps);
        unavailableDocStringTypes = List.copyOf(unavailableDocStringTypes);
        Objects.requireNonNull(stepResolver, "stepResolver");
        Objects.requireNonNull(tagResolver, "tagResolver");
        Objects.requireNonNull(attributeResolver, "attributeResolver");
    }

    /** A snapshot of glue whose tag attributes lead nowhere. */
    public GherkinGlueSnapshot(@NotNull GherkinVocabulary vocabulary,
                               @NotNull List<GherkinUnavailableStep> unavailableSteps,
                               @NotNull List<GherkinUnavailableDocStringType> unavailableDocStringTypes,
                               @NotNull Function<String, @Nullable PsiElement> stepResolver,
                               @NotNull Function<String, @Nullable PsiElement> tagResolver) {
        this(vocabulary, unavailableSteps, unavailableDocStringTypes, stepResolver, tagResolver, (tag, name) -> null);
    }

    /** A snapshot of glue that is all available, and whose tag attributes lead nowhere. */
    public GherkinGlueSnapshot(@NotNull GherkinVocabulary vocabulary,
                               @NotNull Function<String, @Nullable PsiElement> stepResolver,
                               @NotNull Function<String, @Nullable PsiElement> tagResolver) {
        this(vocabulary, List.of(), List.of(), stepResolver, tagResolver);
    }
}
