package io.github.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Vocabulary and PSI target resolvers contributed by a host-language plugin (such as PickleFlow: Java), with the
 * glue that exists but that the feature cannot use. A contributor builds one with {@link #builder}; what it leaves out
 * is none, or leads nowhere.
 *
 * <p>The resolvers are what navigation, Find Usages and rename go through: a step, a step's value, DocString or table,
 * a tag, or a tag's attribute or constant in a feature refers to the element they return, and renaming that element
 * renames the tag's text as the glue reads it then (the rest are no names, so they stay as they are).</p>
 *
 * @param vocabulary                contributed tags, steps, parameter types and DocString content types: what the
 *                                  feature can use, closest glue first
 * @param unavailableSteps          step definitions the feature cannot use, each with why
 * @param unavailableDocStringTypes DocString content types the feature cannot use, each with why
 * @param hooks                     the hooks the feature can be run with, in the order a run reads them: by their
 *                                  glue class's name, then as declared
 * @param configurers               the configurers the feature can be run with, in the order a run reads them: those
 *                                  bound by a tag, by their tag type's binding, then those bound by a query, by their
 *                                  glue class's name, then as declared
 * @param stepResolver              maps {@code StepType.id()}, an unavailable step's too, to its navigating
 *                                  {@link PsiElement}, or {@code null}
 * @param tagResolver               maps {@code TagType.id()} to its navigating {@link PsiElement}, or {@code null}
 * @param attributeResolver         maps a {@code TagType.id()} and one of its attribute names, as a tag writes it, or
 *                                  the path to an attribute of an object the tag gives one, such as
 *                                  {@code window.start}, to the attribute's navigating {@link PsiElement}, or
 *                                  {@code null}
 * @param attributeValueResolver    finds the declaration of a constant a tag gives one of its attributes
 * @param parameterTypeResolver     maps a {@code StepType.id()} and one of the placeholders its pattern captures, such
 *                                  as {@code {sku}}, to the navigating {@link PsiElement} of the parameter type that
 *                                  converts it for that step, or {@code null}, such as for a built-in type
 * @param docStringTypeResolver     maps a {@code StepType.id()} and a content type, as a DocString writes it
 *                                  ({@code ""} for none), to the navigating {@link PsiElement} of what converts such a
 *                                  DocString for that step, or {@code null}, such as when the step takes it as it is
 * @param dataTableTypeResolver     maps a {@code StepType.id()} to the navigating {@link PsiElement} of what converts
 *                                  its table, or {@code null}, such as when the step takes it as it is
 * @param hookResolver              maps {@link GherkinHook#id()} to its navigating {@link PsiElement}, or {@code null}
 * @param configurerResolver        maps {@link GherkinConfigurer#id()} to its navigating {@link PsiElement}, or
 *                                  {@code null}
 */
public record GherkinGlueSnapshot(
        GherkinVocabulary vocabulary,
        List<GherkinUnavailableStep> unavailableSteps,
        List<GherkinUnavailableDocStringType> unavailableDocStringTypes,
        List<GherkinHook> hooks,
        List<GherkinConfigurer> configurers,
        Function<String, @Nullable PsiElement> stepResolver,
        Function<String, @Nullable PsiElement> tagResolver,
        BiFunction<String, String, @Nullable PsiElement> attributeResolver,
        GherkinAttributeValueResolver attributeValueResolver,
        BiFunction<String, String, @Nullable PsiElement> parameterTypeResolver,
        BiFunction<String, String, @Nullable PsiElement> docStringTypeResolver,
        Function<String, @Nullable PsiElement> dataTableTypeResolver,
        Function<String, @Nullable PsiElement> hookResolver,
        Function<String, @Nullable PsiElement> configurerResolver) {

    public static final GherkinGlueSnapshot EMPTY = builder(GherkinVocabulary.builder().build()).build();

    public GherkinGlueSnapshot {
        Objects.requireNonNull(vocabulary, "vocabulary");
        unavailableSteps = List.copyOf(unavailableSteps);
        unavailableDocStringTypes = List.copyOf(unavailableDocStringTypes);
        hooks = List.copyOf(hooks);
        configurers = List.copyOf(configurers);
        Objects.requireNonNull(stepResolver, "stepResolver");
        Objects.requireNonNull(tagResolver, "tagResolver");
        Objects.requireNonNull(attributeResolver, "attributeResolver");
        Objects.requireNonNull(attributeValueResolver, "attributeValueResolver");
        Objects.requireNonNull(parameterTypeResolver, "parameterTypeResolver");
        Objects.requireNonNull(docStringTypeResolver, "docStringTypeResolver");
        Objects.requireNonNull(dataTableTypeResolver, "dataTableTypeResolver");
        Objects.requireNonNull(hookResolver, "hookResolver");
        Objects.requireNonNull(configurerResolver, "configurerResolver");
    }

    /**
     * @param vocabulary what the feature can use
     * @return a builder of a snapshot of {@code vocabulary}, all of its glue available, leading nowhere until told
     */
    public static Builder builder(GherkinVocabulary vocabulary) {
        return new Builder(vocabulary);
    }

    /** Builds a {@link GherkinGlueSnapshot}; each setter replaces what it sets. */
    public static final class Builder {

        private final GherkinVocabulary vocabulary;
        private List<GherkinUnavailableStep> unavailableSteps = List.of();
        private List<GherkinUnavailableDocStringType> unavailableDocStringTypes = List.of();
        private List<GherkinHook> hooks = List.of();
        private List<GherkinConfigurer> configurers = List.of();
        private Function<String, @Nullable PsiElement> stepResolver = id -> null;
        private Function<String, @Nullable PsiElement> tagResolver = id -> null;
        private BiFunction<String, String, @Nullable PsiElement> attributeResolver = (tag, name) -> null;
        private GherkinAttributeValueResolver attributeValueResolver = (tag, name, value) -> null;
        private BiFunction<String, String, @Nullable PsiElement> parameterTypeResolver = (step, placeholder) -> null;
        private BiFunction<String, String, @Nullable PsiElement> docStringTypeResolver = (step, contentType) -> null;
        private Function<String, @Nullable PsiElement> dataTableTypeResolver = step -> null;
        private Function<String, @Nullable PsiElement> hookResolver = id -> null;
        private Function<String, @Nullable PsiElement> configurerResolver = id -> null;

        private Builder(GherkinVocabulary vocabulary) {
            this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        }

        public Builder unavailableSteps(List<GherkinUnavailableStep> unavailableSteps) {
            this.unavailableSteps = unavailableSteps;
            return this;
        }

        public Builder unavailableDocStringTypes(
                List<GherkinUnavailableDocStringType> unavailableDocStringTypes) {
            this.unavailableDocStringTypes = unavailableDocStringTypes;
            return this;
        }

        public Builder hooks(List<GherkinHook> hooks) {
            this.hooks = hooks;
            return this;
        }

        public Builder configurers(List<GherkinConfigurer> configurers) {
            this.configurers = configurers;
            return this;
        }

        public Builder stepResolver(Function<String, @Nullable PsiElement> stepResolver) {
            this.stepResolver = stepResolver;
            return this;
        }

        public Builder tagResolver(Function<String, @Nullable PsiElement> tagResolver) {
            this.tagResolver = tagResolver;
            return this;
        }

        public Builder attributeResolver(
                BiFunction<String, String, @Nullable PsiElement> attributeResolver) {
            this.attributeResolver = attributeResolver;
            return this;
        }

        public Builder attributeValueResolver(GherkinAttributeValueResolver attributeValueResolver) {
            this.attributeValueResolver = attributeValueResolver;
            return this;
        }

        public Builder parameterTypeResolver(
                BiFunction<String, String, @Nullable PsiElement> parameterTypeResolver) {
            this.parameterTypeResolver = parameterTypeResolver;
            return this;
        }

        public Builder docStringTypeResolver(
                BiFunction<String, String, @Nullable PsiElement> docStringTypeResolver) {
            this.docStringTypeResolver = docStringTypeResolver;
            return this;
        }

        public Builder dataTableTypeResolver(
                Function<String, @Nullable PsiElement> dataTableTypeResolver) {
            this.dataTableTypeResolver = dataTableTypeResolver;
            return this;
        }

        public Builder hookResolver(Function<String, @Nullable PsiElement> hookResolver) {
            this.hookResolver = hookResolver;
            return this;
        }

        public Builder configurerResolver(
                Function<String, @Nullable PsiElement> configurerResolver) {
            this.configurerResolver = configurerResolver;
            return this;
        }

        public GherkinGlueSnapshot build() {
            return new GherkinGlueSnapshot(vocabulary, unavailableSteps, unavailableDocStringTypes, hooks,
                    configurers, stepResolver, tagResolver, attributeResolver, attributeValueResolver, parameterTypeResolver,
                    docStringTypeResolver, dataTableTypeResolver, hookResolver, configurerResolver);
        }
    }
}
