package io.pickleflow.editor.intellij.gherkin;

import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableStep;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.Completions;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The glue a feature cannot use, as its host-language plugins report it, matched against the feature: which of its
 * steps a definition exists for, and which of its DocString content types glue converts, though the feature cannot use
 * them. Steps are matched as the feature's own language matches them, each definition with the parameter types its
 * author wrote it against.
 */
public final class UnavailableGlue {

    /** No unavailable glue. */
    public static final UnavailableGlue NONE = new UnavailableGlue(GherkinLanguage.standard(), List.of(), List.of());

    /**
     * A step of a feature, and the definition it would match.
     *
     * @param step           the unavailable definition
     * @param unavailability why the feature cannot use it
     */
    public record StepMatch(@NotNull StepType step, @NotNull GherkinGlueUnavailability unavailability) {}

    /** Unavailable definitions read with the same parameter types, as one language. */
    private record Group(GherkinLanguage language, Map<String, GherkinUnavailableStep> byId) {}

    private final GherkinLanguage base;
    private final List<GherkinUnavailableStep> steps;
    private final Map<String, GherkinUnavailableDocStringType> docStringTypes;
    private volatile @Nullable List<Group> groups;

    private UnavailableGlue(GherkinLanguage base,
                            List<GherkinUnavailableStep> steps,
                            List<GherkinUnavailableDocStringType> docStringTypes) {
        this.base = base;
        this.steps = List.copyOf(steps);
        Map<String, GherkinUnavailableDocStringType> byKey = new LinkedHashMap<>();
        for (GherkinUnavailableDocStringType type : docStringTypes) {
            byKey.putIfAbsent(type.contentType().toLowerCase(Locale.ROOT), type);
        }
        this.docStringTypes = Map.copyOf(byKey);
    }

    /**
     * @param language       the feature's language, whose dialects and vocabulary unavailable steps are matched in
     * @param steps          the unavailable step definitions
     * @param docStringTypes the unavailable DocString content types
     * @return them, matched against {@code language}'s trees
     */
    public static @NotNull UnavailableGlue of(@NotNull GherkinLanguage language,
                                              @NotNull List<GherkinUnavailableStep> steps,
                                              @NotNull List<GherkinUnavailableDocStringType> docStringTypes) {
        Objects.requireNonNull(language, "language");
        return steps.isEmpty() && docStringTypes.isEmpty()
                ? NONE
                : new UnavailableGlue(language, steps, docStringTypes);
    }

    /** @return whether there is no unavailable glue */
    public boolean isEmpty() {
        return steps.isEmpty() && docStringTypes.isEmpty();
    }

    /**
     * @param tree   a tree the feature's language parsed
     * @param offset an offset on a step
     * @return the unavailable definition the step there matches, if one alone does
     */
    public @NotNull Optional<StepMatch> stepAt(@NotNull SyntaxTree tree, int offset) {
        for (Group group : groups()) {
            Optional<StepMatcher.Match> match = group.language().matchedStepAt(tree, offset);
            if (match.isPresent()) {
                GherkinUnavailableStep step = group.byId().get(match.get().stepType().id());
                if (step != null) {
                    return Optional.of(new StepMatch(step.stepType(), step.unavailability()));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * @param tree   a tree the feature's language parsed
     * @param offset where completion is asked
     * @return the step completions of unavailable definitions there, each with why the feature cannot use it
     */
    public @NotNull List<StepCompletion> completeSteps(@NotNull SyntaxTree tree, int offset) {
        List<StepCompletion> completions = new ArrayList<>();
        for (Group group : groups()) {
            for (Completions.Item item : group.language().complete(tree, offset)) {
                if (item.kind() != Completions.Kind.STEP) {
                    continue;
                }
                for (GherkinUnavailableStep step : group.byId().values()) {
                    if (step.stepType().pattern().equals(item.label())) {
                        completions.add(new StepCompletion(item, step.unavailability()));
                        break;
                    }
                }
            }
        }
        return completions;
    }

    /**
     * @param tree   a tree the feature's language parsed
     * @param offset where completion is asked
     * @return the DocString content type completions of unavailable content types there, each with why
     */
    public @NotNull List<ContentTypeCompletion> completeDocStringTypes(@NotNull SyntaxTree tree, int offset) {
        if (docStringTypes.isEmpty()) {
            return List.of();
        }
        GherkinLanguage language = base.toBuilder()
                .docStringTypes(docStringTypes.values().stream()
                        .map(GherkinUnavailableDocStringType::contentType)
                        .toList())
                .build();
        List<ContentTypeCompletion> completions = new ArrayList<>();
        for (Completions.Item item : language.complete(tree, offset)) {
            if (item.kind() != Completions.Kind.DOCSTRING_TYPE) {
                continue;
            }
            GherkinUnavailableDocStringType type = docStringTypes.get(item.label().strip().toLowerCase(Locale.ROOT));
            if (type != null) {
                completions.add(new ContentTypeCompletion(item, type.unavailability()));
            }
        }
        return completions;
    }

    /**
     * A DocString content type completion of an unavailable content type.
     *
     * @param item           the completion, as the feature's language would offer it
     * @param unavailability why the feature cannot use the content type
     */
    public record ContentTypeCompletion(@NotNull Completions.Item item,
                                        @NotNull GherkinGlueUnavailability unavailability) {}

    /**
     * A step completion of an unavailable definition.
     *
     * @param item           the completion, as the feature's language would offer it
     * @param unavailability why the feature cannot use the definition
     */
    public record StepCompletion(@NotNull Completions.Item item, @NotNull GherkinGlueUnavailability unavailability) {}

    /**
     * @param contentType a DocString content type, as written
     * @return why the feature cannot use it, if glue converts it but not for the feature
     */
    public @NotNull Optional<GherkinUnavailableDocStringType> docStringType(@Nullable String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(docStringTypes.get(contentType.strip().toLowerCase(Locale.ROOT)));
    }

    /** @return the unavailable DocString content types */
    public @NotNull List<GherkinUnavailableDocStringType> docStringTypes() {
        return List.copyOf(docStringTypes.values());
    }

    private List<Group> groups() {
        List<Group> current = groups;
        if (current == null) {
            current = buildGroups();
            groups = current;
        }
        return current;
    }

    private List<Group> buildGroups() {
        Map<List<ParameterTypeSchema>, List<GherkinUnavailableStep>> byParameterTypes = new LinkedHashMap<>();
        for (GherkinUnavailableStep step : steps) {
            byParameterTypes.computeIfAbsent(step.parameterTypes(), key -> new ArrayList<>()).add(step);
        }
        List<Group> built = new ArrayList<>(byParameterTypes.size());
        byParameterTypes.forEach((parameterTypes, grouped) -> {
            Map<String, GherkinUnavailableStep> byId = new HashMap<>();
            List<StepType> stepTypes = new ArrayList<>(grouped.size());
            for (GherkinUnavailableStep step : grouped) {
                if (byId.putIfAbsent(step.stepType().id(), step) == null) {
                    stepTypes.add(step.stepType());
                }
            }
            GherkinLanguage language = base.toBuilder()
                    .stepTypes(stepTypes)
                    .replaceParameterTypes(parameterTypes)
                    .build();
            built.add(new Group(language, Map.copyOf(byId)));
        });
        return List.copyOf(built);
    }
}
