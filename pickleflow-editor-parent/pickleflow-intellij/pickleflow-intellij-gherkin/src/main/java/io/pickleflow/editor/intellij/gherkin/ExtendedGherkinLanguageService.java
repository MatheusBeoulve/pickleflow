package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

/**
 * Project service merging contributed {@link GherkinGlueSnapshot}s into an executable {@link GherkinLanguage} and
 * parsing feature texts in-process.
 */
public final class ExtendedGherkinLanguageService {

    /**
     * Merged {@link GherkinLanguage}, parsed {@link SyntaxTree}, and target PSI resolvers for a feature file.
     */
    public record ResolvedAnalysis(
            @NotNull GherkinLanguage language,
            @NotNull SyntaxTree tree,
            @NotNull Function<String, @Nullable PsiElement> stepResolver,
            @NotNull Function<String, @Nullable PsiElement> tagResolver) {}

    private static final GherkinSyntaxParser SYNTAX_PARSER = new GherkinSyntaxParser(GherkinDialects.builtIn());

    private final DocStringLanguages docStringLanguages = discoverDocStringLanguages();
    private volatile boolean strictTags;

    public static @NotNull ExtendedGherkinLanguageService getInstance(@NotNull Project project) {
        return project.getService(ExtendedGherkinLanguageService.class);
    }

    /**
     * Parses Gherkin syntax without loading project glue contributors (safe for syntax-only features such as folding
     * and structure view).
     */
    public static @NotNull SyntaxTree parseSyntaxOnly(@NotNull CharSequence text) {
        return SYNTAX_PARSER.parse(text);
    }

    public boolean isStrictTags() {
        return strictTags;
    }

    public void setStrictTags(boolean strictTags) {
        this.strictTags = strictTags;
    }

    public @NotNull ResolvedAnalysis analyze(@NotNull PsiFile file) {
        return analyzeText(file.getProject(), file, file.getText());
    }

    public @NotNull ResolvedAnalysis analyzeText(@NotNull Project project,
                                                 @NotNull PsiFile contextFile,
                                                 @NotNull String text) {
        List<GherkinGlueSnapshot> snapshots = collectSnapshots(project, contextFile);
        GherkinVocabulary vocabulary = mergeVocabularies(snapshots);
        GherkinLanguage.Builder builder = GherkinLanguage.builder()
                .dialects(GherkinDialects.builtIn())
                .vocabulary(vocabulary)
                .docStringLanguages(docStringLanguages);
        if (strictTags) {
            builder.strictTags(false);
        }
        GherkinLanguage language = builder.build();
        SyntaxTree tree = language.parse(text);
        Function<String, @Nullable PsiElement> stepResolver = id -> resolveFirst(snapshots, s -> s.stepResolver().apply(id));
        Function<String, @Nullable PsiElement> tagResolver = id -> resolveFirst(snapshots, s -> s.tagResolver().apply(id));
        return new ResolvedAnalysis(language, tree, stepResolver, tagResolver);
    }

    private static @Nullable PsiElement resolveFirst(List<GherkinGlueSnapshot> snapshots,
                                                      Function<GherkinGlueSnapshot, @Nullable PsiElement> lookup) {
        for (GherkinGlueSnapshot snapshot : snapshots) {
            PsiElement target = lookup.apply(snapshot);
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    private static List<GherkinGlueSnapshot> collectSnapshots(Project project, PsiFile file) {
        List<GherkinGlueContributor> contributors = GherkinGlueContributor.EP_NAME.getExtensionList();
        if (contributors.isEmpty()) {
            return List.of();
        }
        List<GherkinGlueSnapshot> result = new ArrayList<>(contributors.size());
        for (GherkinGlueContributor contributor : contributors) {
            result.add(contributor.contribute(project, file));
        }
        return result;
    }

    private static GherkinVocabulary mergeVocabularies(List<GherkinGlueSnapshot> snapshots) {
        if (snapshots.isEmpty()) {
            return GherkinVocabulary.builder().dialects(GherkinDialects.builtIn()).build();
        }
        List<TagType> tagTypes = new ArrayList<>();
        Set<String> seenTagIds = new HashSet<>();

        List<StepType> stepTypes = new ArrayList<>();
        Set<String> seenStepIds = new HashSet<>();

        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema def : ParameterTypeSchema.defaults()) {
            parameterTypes.put(def.placeholder(), def);
        }

        List<String> docStringTypes = new ArrayList<>();
        Set<String> seenDocStringKeys = new HashSet<>();

        Map<String, GherkinVocabulary.Variable> variables = new LinkedHashMap<>();
        ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        boolean hasCustomSyntax = false;

        for (GherkinGlueSnapshot snapshot : snapshots) {
            GherkinVocabulary vocab = snapshot.vocabulary();
            for (TagType tagType : vocab.tagTypes()) {
                if (!seenTagIds.add(tagType.id())) {
                    continue;
                }
                tagTypes.add(tagType);
            }
            for (StepType stepType : vocab.stepTypes()) {
                if (seenStepIds.add(stepType.id())) {
                    stepTypes.add(stepType);
                }
            }
            for (ParameterTypeSchema param : vocab.parameterTypes()) {
                parameterTypes.putIfAbsent(param.placeholder(), param);
            }
            for (String type : vocab.docStringTypes()) {
                if (seenDocStringKeys.add(type.strip().toLowerCase(Locale.ROOT))) {
                    docStringTypes.add(type);
                }
            }
            for (GherkinVocabulary.Variable variable : vocab.variables()) {
                variables.putIfAbsent(variable.name(), variable);
            }
            if (!hasCustomSyntax && !vocab.valueSyntax().equals(ValueSyntax.DEFAULT)) {
                valueSyntax = vocab.valueSyntax();
                hasCustomSyntax = true;
            }
        }

        return GherkinVocabulary.builder()
                .dialects(GherkinDialects.builtIn())
                .tagTypes(tagTypes)
                .stepTypes(stepTypes)
                .replaceParameterTypes(List.copyOf(parameterTypes.values()))
                .docStringTypes(docStringTypes)
                .valueSyntax(valueSyntax)
                .variables(List.copyOf(variables.values()))
                .build();
    }

    private static DocStringLanguages discoverDocStringLanguages() {
        DocStringLanguages languages = DocStringLanguages.of(new JsonDocStringLanguage());
        for (DocStringLanguage discovered : ServiceLoader.load(
                DocStringLanguage.class, ExtendedGherkinLanguageService.class.getClassLoader())) {
            languages = languages.with(discovered);
        }
        return languages;
    }
}
