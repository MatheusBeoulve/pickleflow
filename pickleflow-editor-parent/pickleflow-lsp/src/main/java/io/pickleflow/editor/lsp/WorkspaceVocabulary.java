package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Discovers {@link GlueProvider}s, loads snapshots for a {@link WorkspaceContext}, and merges them into a single
 * {@link GherkinLanguage} and declaration location index without letting collisions crash the server.
 */
final class WorkspaceVocabulary {

    /**
     * Merged workspace glue ready for editor queries.
     *
     * @param language      language configured from the merged vocabulary
     * @param stepLocations declaration site by {@code StepType.id()}
     * @param tagLocations  declaration site by {@code TagType.id()}
     * @param problems      non-fatal problems reported by providers or caused by merge collisions
     */
    record MergedGlue(GherkinLanguage language,
                      Map<String, SourceLocation> stepLocations,
                      Map<String, SourceLocation> tagLocations,
                      List<VocabularyProblem> problems) {}

    /** Intermediate merged vocabulary before wrapping in {@link GherkinLanguage}. */
    record Merged(GherkinVocabulary vocabulary, List<VocabularyProblem> problems) {}

    private final List<GlueProvider> providers;
    private volatile WorkspaceContext context = WorkspaceContext.EMPTY;
    private volatile MergedGlue current = new MergedGlue(
            GherkinLanguage.standard(), Map.of(), Map.of(), List.of());

    WorkspaceVocabulary() {
        this(discoverProviders());
    }

    WorkspaceVocabulary(List<GlueProvider> providers) {
        Objects.requireNonNull(providers, "providers");
        List<GlueProvider> all = new ArrayList<>(providers.size() + 1);
        Set<String> seenIds = new HashSet<>();
        for (GlueProvider provider : providers) {
            Objects.requireNonNull(provider, "provider");
            if (seenIds.add(provider.id())) {
                all.add(provider);
            }
        }
        VocabularyJsonGlueProvider jsonProvider = new VocabularyJsonGlueProvider();
        if (seenIds.add(jsonProvider.id())) {
            all.add(jsonProvider);
        }
        this.providers = List.copyOf(all);
    }

    private static List<GlueProvider> discoverProviders() {
        List<GlueProvider> discovered = new ArrayList<>();
        for (GlueProvider provider : ServiceLoader.load(GlueProvider.class)) {
            discovered.add(provider);
        }
        return discovered;
    }

    MergedGlue current() {
        return current;
    }

    WorkspaceContext context() {
        return context;
    }

    Set<String> watchPatterns() {
        Set<String> patterns = new LinkedHashSet<>();
        for (GlueProvider provider : providers) {
            patterns.addAll(provider.watchPatterns());
        }
        return Set.copyOf(patterns);
    }

    MergedGlue reload(WorkspaceContext nextContext) {
        this.context = Objects.requireNonNull(nextContext, "nextContext");
        List<GlueProvider> active = providers.stream()
                .filter(provider -> safeSupports(provider, nextContext))
                .sorted(Comparator.comparingInt(GlueProvider::priority).thenComparing(GlueProvider::id))
                .toList();

        List<GlueSnapshot> snapshots = new ArrayList<>(active.size());
        List<VocabularyProblem> loadProblems = new ArrayList<>();
        for (GlueProvider provider : active) {
            try {
                snapshots.add(provider.load(nextContext));
            } catch (RuntimeException e) {
                loadProblems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                        "provider:" + provider.id(),
                        e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            }
        }

        if (snapshots.isEmpty()) {
            MergedGlue empty = new MergedGlue(
                    GherkinLanguage.standard(), Map.of(), Map.of(), List.copyOf(loadProblems));
            this.current = empty;
            return empty;
        }

        MergedGlue merged = mergeSnapshots(snapshots, loadProblems);
        this.current = merged;
        return merged;
    }

    private static boolean safeSupports(GlueProvider provider, WorkspaceContext context) {
        try {
            return provider.supports(context);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Merged mergeVocabularies(List<GherkinVocabulary> vocabularies, List<VocabularyProblem> initialProblems) {
        List<GlueSnapshot> snapshots = vocabularies.stream().map(GlueSnapshot::of).toList();
        MergeResult result = mergeAll(snapshots, initialProblems);
        return new Merged(result.vocabulary(), result.problems());
    }

    private static MergedGlue mergeSnapshots(List<GlueSnapshot> snapshots, List<VocabularyProblem> initialProblems) {
        MergeResult result = mergeAll(snapshots, initialProblems);
        GherkinLanguage language = GherkinLanguage.builder()
                .vocabulary(result.vocabulary())
                .build();
        return new MergedGlue(language, result.stepLocations(), result.tagLocations(), result.problems());
    }

    private record MergeResult(GherkinVocabulary vocabulary,
                               Map<String, SourceLocation> stepLocations,
                               Map<String, SourceLocation> tagLocations,
                               List<VocabularyProblem> problems) {}

    private static MergeResult mergeAll(List<GlueSnapshot> snapshots, List<VocabularyProblem> initialProblems) {
        List<VocabularyProblem> problems = new ArrayList<>(initialProblems);
        GherkinDialects dialects = GherkinDialects.standard();
        Set<String> claimedDialects = new HashSet<>();

        List<TagType> tagTypes = new ArrayList<>();
        Set<String> tagIds = new HashSet<>();
        Map<String, TagType> tagNames = new HashMap<>();

        List<StepType> stepTypes = new ArrayList<>();
        Set<String> stepIds = new HashSet<>();

        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema def : ParameterTypeSchema.defaults()) {
            parameterTypes.put(def.placeholder(), def);
        }
        Set<String> claimedPlaceholders = new HashSet<>();

        Set<String> seenDocStringKeys = new HashSet<>();
        List<String> docStringTypes = new ArrayList<>();

        Map<String, GherkinVocabulary.Variable> variables = new LinkedHashMap<>();
        ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        boolean hasCustomSyntax = false;

        Map<String, SourceLocation> stepLocations = new LinkedHashMap<>();
        Map<String, SourceLocation> tagLocations = new LinkedHashMap<>();

        for (GlueSnapshot snapshot : snapshots) {
            problems.addAll(snapshot.problems());
            GherkinVocabulary vocab = snapshot.vocabulary();

            for (GherkinDialect dialect : vocab.dialects().dialects()) {
                if (!dialect.equals(GherkinDialect.ENGLISH) && claimedDialects.add(dialect.languageCode())) {
                    String[] aliases = vocab.dialects().aliases(dialect).toArray(String[]::new);
                    dialects = dialects.with(dialect, aliases);
                } else if (dialect.equals(GherkinDialect.ENGLISH)
                        && !vocab.dialects().aliases(dialect).isEmpty()
                        && claimedDialects.add(dialect.languageCode())) {
                    String[] aliases = vocab.dialects().aliases(dialect).toArray(String[]::new);
                    dialects = dialects.with(dialect, aliases);
                }
            }

            for (TagType tag : vocab.tagTypes()) {
                if (!tagIds.add(tag.id())) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE,
                            "tagTypes[" + tag.id() + "]",
                            "Duplicate tag type id: " + tag.id()));
                    continue;
                }
                TagType nameClash = findTagNameClash(tag, tagNames);
                if (nameClash != null) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE,
                            "tagTypes[" + tag.id() + "]",
                            "@" + nameClash.name() + " and @" + tag.name() + " share a tag name"));
                    continue;
                }
                for (String name : tag.names()) {
                    tagNames.put(normalizeTagName(name), tag);
                }
                tagTypes.add(tag);
                SourceLocation loc = snapshot.tagLocations().get(tag.id());
                if (loc != null) {
                    tagLocations.put(tag.id(), loc);
                }
            }

            for (StepType step : vocab.stepTypes()) {
                if (!stepIds.add(step.id())) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE,
                            "stepTypes[" + step.id() + "]",
                            "Duplicate step type id: " + step.id()));
                    continue;
                }
                stepTypes.add(step);
                SourceLocation loc = snapshot.stepLocations().get(step.id());
                if (loc != null) {
                    stepLocations.put(step.id(), loc);
                }
            }

            Set<ParameterTypeSchema> defaultsSet = new HashSet<>(ParameterTypeSchema.defaults());
            for (ParameterTypeSchema param : vocab.parameterTypes()) {
                if (defaultsSet.contains(param)) {
                    continue;
                }
                if (!claimedPlaceholders.add(param.placeholder())) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE,
                            "parameterTypes[" + param.placeholder() + "]",
                            "Duplicate parameter type placeholder: " + param.placeholder()));
                    continue;
                }
                parameterTypes.put(param.placeholder(), param);
            }

            for (String type : vocab.docStringTypes()) {
                if (seenDocStringKeys.add(type.strip().toLowerCase(Locale.ROOT))) {
                    docStringTypes.add(type);
                }
            }

            for (GherkinVocabulary.Variable var : vocab.variables()) {
                variables.putIfAbsent(var.name(), var);
            }

            if (!hasCustomSyntax && !vocab.valueSyntax().equals(ValueSyntax.DEFAULT)) {
                valueSyntax = vocab.valueSyntax();
                hasCustomSyntax = true;
            }
        }

        GherkinVocabulary merged = GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tagTypes)
                .stepTypes(stepTypes)
                .replaceParameterTypes(parameterTypes.values().stream().collect(Collectors.toList()))
                .docStringTypes(docStringTypes)
                .valueSyntax(valueSyntax)
                .variables(List.copyOf(variables.values()))
                .build();
        return new MergeResult(merged, Map.copyOf(stepLocations), Map.copyOf(tagLocations), List.copyOf(problems));
    }

    private static @Nullable TagType findTagNameClash(TagType candidate, Map<String, TagType> existing) {
        for (String name : candidate.names()) {
            TagType clash = existing.get(normalizeTagName(name));
            if (clash != null && !clash.equals(candidate)) {
                return clash;
            }
        }
        return null;
    }

    private static String normalizeTagName(String name) {
        String stripped = name.startsWith("@") ? name.substring(1) : name;
        return stripped.toLowerCase(Locale.ROOT);
    }
}
