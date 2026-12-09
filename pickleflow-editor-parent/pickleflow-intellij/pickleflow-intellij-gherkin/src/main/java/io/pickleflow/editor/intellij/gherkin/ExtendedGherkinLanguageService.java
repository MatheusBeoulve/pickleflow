package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.pickleflow.editor.intellij.gherkin.settings.TagPolicy;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Project service merging contributed {@link GherkinGlueSnapshot}s into an executable {@link GherkinLanguage} and
 * parsing feature texts in-process.
 */
public final class ExtendedGherkinLanguageService implements Disposable {

    /**
     * Merged {@link GherkinLanguage}, parsed {@link SyntaxTree}, target PSI resolvers, and the glue that exists but
     * that the feature cannot use, for a feature file.
     *
     * @param attributeResolver maps a {@code TagType.id()} and an attribute name, as written, to its declaration
     */
    public record ResolvedAnalysis(
            @NotNull GherkinLanguage language,
            @NotNull SyntaxTree tree,
            @NotNull Function<String, @Nullable PsiElement> stepResolver,
            @NotNull Function<String, @Nullable PsiElement> tagResolver,
            @NotNull BiFunction<String, String, @Nullable PsiElement> attributeResolver,
            @NotNull UnavailableGlue unavailable) {}

    private static final Logger LOG = Logger.getInstance(ExtendedGherkinLanguageService.class);

    private final Project project;
    private final DocStringLanguages docStringLanguages = discoverDocStringLanguages();
    /** Changes when the analysis inputs this service owns change: the contributor list and the {@link TagPolicy}. */
    private final SimpleModificationTracker inputs = new SimpleModificationTracker();
    /** The policy in effect, with the {@link #inputs} count it was read at; {@code null} until first read. */
    private volatile @Nullable StampedPolicy tagPolicy;

    /** A policy read while {@link #inputs} was at {@code stamp}; a later change makes it stale. */
    private record StampedPolicy(long stamp, TagPolicy policy) {}

    public ExtendedGherkinLanguageService(@NotNull Project project) {
        this.project = project;
        GherkinGlueContributor.EP_NAME.addChangeListener(inputs::incModificationCount, this);
    }

    public static @NotNull ExtendedGherkinLanguageService getInstance(@NotNull Project project) {
        return project.getService(ExtendedGherkinLanguageService.class);
    }

    /**
     * Parses Gherkin syntax without loading project glue contributors (safe for syntax-only features such as folding
     * and structure view), in the project's dialects.
     *
     * @param project the project the text is of, or {@code null} for English only
     */
    public static @NotNull SyntaxTree parseSyntaxOnly(@NotNull CharSequence text, @Nullable Project project) {
        return new GherkinSyntaxParser(ExtendedGherkinDialects.of(project)).parse(text);
    }

    public static @NotNull SyntaxTree parseSyntaxOnly(@NotNull PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> CachedValueProvider.Result.create(
                parseSyntaxOnly(file.getText(), file.getProject()), file,
                ProjectRootModificationTracker.getInstance(file.getProject())));
    }

    public @NotNull DocStringLanguages docStringLanguages() {
        return docStringLanguages;
    }

    /**
     * The policy in effect: the {@linkplain ExtendedGherkinSettings settings}, overridden key by key by the properties
     * file when the settings say to use one and it exists. The file is read as last saved.
     *
     * @return the policy in effect
     */
    public @NotNull TagPolicy tagPolicy() {
        // stamp first: a change while reading leaves a stale stamp behind, so the next call reads again
        long stamp = inputs.getModificationCount();
        StampedPolicy current = tagPolicy;
        if (current != null && current.stamp() == stamp) {
            return current.policy();
        }
        TagPolicy read = readTagPolicy();
        tagPolicy = new StampedPolicy(stamp, read);
        return read;
    }

    /**
     * Forgets the policy in effect and reanalyzes the project's feature files, as after the settings or the properties
     * file change.
     */
    public void tagPolicyChanged() {
        inputs.incModificationCount();
        DaemonCodeAnalyzer.getInstance(project).restart();
    }

    /**
     * @param path a changed file's path
     * @return whether it may be the properties file the policy is read from: its name is the configured one
     */
    public boolean mayBeTagPolicyFile(@NotNull String path) {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        if (!settings.usePropertiesFile()) {
            return false;
        }
        String name = fileName(settings.propertiesFile());
        return !name.isEmpty() && fileName(path).equals(name);
    }

    /**
     * @return the configured properties file, or {@code null} if none is configured or found
     */
    public @Nullable VirtualFile tagPolicyFile() {
        String configured = FileUtil.toSystemIndependentName(
                ExtendedGherkinSettings.getInstance(project).propertiesFile().strip());
        if (configured.isEmpty()) {
            return null;
        }
        if (FileUtil.isAbsolute(configured)) {
            return LocalFileSystem.getInstance().findFileByPath(configured);
        }
        VirtualFile projectDir = ProjectUtil.guessProjectDir(project);
        return projectDir != null ? projectDir.findFileByRelativePath(configured) : null;
    }

    private TagPolicy readTagPolicy() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        TagPolicy configured = settings.tagPolicy();
        if (!settings.usePropertiesFile()) {
            return configured;
        }
        VirtualFile file = tagPolicyFile();
        if (file == null || file.isDirectory()) {
            return configured;
        }
        Properties properties = new Properties();
        try {
            properties.load(new ByteArrayInputStream(file.contentsToByteArray()));
        } catch (IOException | IllegalArgumentException e) {
            LOG.info("Cannot read the tag policy from " + file.getPath() + "; using the settings", e);
            return configured;
        }
        return TagPolicy.fromProperties(properties, configured);
    }

    private static String fileName(String path) {
        String normalized = FileUtil.toSystemIndependentName(path.strip());
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    /**
     * Analyzes {@code file} against the contributed glue, reusing the result until the file, a contributor's
     * {@linkplain GherkinGlueContributor#modificationTracker tracker}, or the {@linkplain #tagPolicy() tag policy}
     * changes.
     */
    public @NotNull ResolvedAnalysis analyze(@NotNull PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> CachedValueProvider.Result.create(
                analyzeText(file, file.getText()), analysisDependencies(file)));
    }

    /**
     * @return what {@code file}'s {@linkplain #analyze analysis} depends on, for values computed from it to be kept as
     *         long as it is
     */
    Object @NotNull [] analysisDependencies(@NotNull PsiFile file) {
        List<Object> dependencies = new ArrayList<>();
        dependencies.add(file);
        dependencies.add(inputs);
        for (GherkinGlueContributor contributor : GherkinGlueContributor.EP_NAME.getExtensionList()) {
            dependencies.add(contributor.modificationTracker(project));
        }
        return dependencies.toArray();
    }

    /**
     * Analyzes {@code text} as if it were the content of {@code contextFile}, without caching, such as the text being
     * completed.
     */
    public @NotNull ResolvedAnalysis analyzeText(@NotNull PsiFile contextFile, @NotNull String text) {
        List<GherkinGlueSnapshot> snapshots = collectSnapshots(contextFile);
        GherkinVocabulary vocabulary = GherkinVocabulary.merge(
                        snapshots.stream().map(GherkinGlueSnapshot::vocabulary).toList())
                .toBuilder()
                .dialects(ExtendedGherkinDialects.of(project))
                .build();
        GherkinLanguage language = tagPolicy().applyTo(GherkinLanguage.builder()
                        .dialects(vocabulary.dialects())
                        .vocabulary(vocabulary)
                        .docStringLanguages(docStringLanguages))
                .build();
        SyntaxTree tree = language.parse(text);
        Function<String, @Nullable PsiElement> stepResolver = id -> resolveFirst(snapshots, s -> s.stepResolver().apply(id));
        Function<String, @Nullable PsiElement> tagResolver = id -> resolveFirst(snapshots, s -> s.tagResolver().apply(id));
        BiFunction<String, String, @Nullable PsiElement> attributeResolver = (tag, name) ->
                resolveFirst(snapshots, s -> s.attributeResolver().apply(tag, name));
        UnavailableGlue unavailable = UnavailableGlue.of(language,
                snapshots.stream().flatMap(snapshot -> snapshot.unavailableSteps().stream()).toList(),
                snapshots.stream().flatMap(snapshot -> snapshot.unavailableDocStringTypes().stream()).toList());
        return new ResolvedAnalysis(language, tree, stepResolver, tagResolver, attributeResolver, unavailable);
    }

    @Override
    public void dispose() {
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

    private List<GherkinGlueSnapshot> collectSnapshots(PsiFile file) {
        List<GherkinGlueContributor> contributors = GherkinGlueContributor.EP_NAME.getExtensionList();
        List<GherkinGlueSnapshot> result = new ArrayList<>(contributors.size());
        for (GherkinGlueContributor contributor : contributors) {
            result.add(contributor.contribute(project, file));
        }
        return result;
    }

    private static DocStringLanguages discoverDocStringLanguages() {
        DocStringLanguages languages = DocStringLanguages.none();
        for (DocStringLanguage discovered : ServiceLoader.load(
                DocStringLanguage.class, ExtendedGherkinLanguageService.class.getClassLoader())) {
            languages = languages.with(discovered);
        }
        return languages;
    }
}
