package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.intellij.gherkin.api.GherkinGlueContributor;
import io.github.pickleflow.intellij.gherkin.api.GherkinGlueSnapshot;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.github.pickleflow.intellij.gherkin.settings.TagPolicy;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Project service merging contributed {@link GherkinGlueSnapshot}s into an executable {@link GherkinLanguage} and
 * parsing feature texts in-process.
 */
public final class ExtendedGherkinLanguageService implements Disposable {

    /**
     * Merged {@link GherkinLanguage}, parsed {@link SyntaxTree}, the contributed glue merged, and the glue that exists
     * but that the feature cannot use, for a feature file.
     *
     * @param glue  the contributed snapshots as one: their vocabularies merged, their hooks together, and each resolver
     *              asking them in turn until one finds a target
     * @param hooks which hooks wrap which of the file's nodes
     */
    public record ResolvedAnalysis(
            GherkinLanguage language,
            SyntaxTree tree,
            GherkinGlueSnapshot glue,
            UnavailableGlue unavailable,
            ExtendedGherkinHooks hooks) {}

    private static final Logger LOG = Logger.getInstance(ExtendedGherkinLanguageService.class);

    private final Project project;
    private final DocStringLanguages docStringLanguages = discoverDocStringLanguages();
    /** Changes when the analysis inputs this service owns change: the contributor list and the {@link TagPolicy}. */
    private final SimpleModificationTracker inputs = new SimpleModificationTracker();
    /** The policy in effect, with the {@link #inputs} count it was read at; {@code null} until first read. */
    private volatile @Nullable StampedPolicy tagPolicy;

    /** A policy read while {@link #inputs} was at {@code stamp}; a later change makes it stale. */
    private record StampedPolicy(long stamp, TagPolicy.Loaded loaded) {}

    public ExtendedGherkinLanguageService(Project project) {
        this.project = project;
        GherkinGlueContributor.EP_NAME.addChangeListener(inputs::incModificationCount, this);
    }

    public static ExtendedGherkinLanguageService getInstance(Project project) {
        return project.getService(ExtendedGherkinLanguageService.class);
    }

    /**
     * Parses Gherkin syntax without loading project glue contributors (safe for syntax-only features such as folding
     * and structure view), in the project's dialects.
     *
     * @param project the project the text is of, or {@code null} for English only
     */
    public static SyntaxTree parseSyntaxOnly(CharSequence text, @Nullable Project project) {
        return ExtendedGherkinParses.parse(ExtendedGherkinDialects.of(project), text);
    }

    /**
     * @return the tree of {@code file}, in the project's dialects: the one its PSI was built from, kept until the file
     *         or the project's roots change, which syntax-only features and the file's analysis share
     */
    public static SyntaxTree parseSyntaxOnly(PsiFile file) {
        return ExtendedGherkinParses.syntaxOf(file).tree();
    }

    public DocStringLanguages docStringLanguages() {
        return docStringLanguages;
    }

    /**
     * The policy in effect: the {@linkplain ExtendedGherkinSettings settings}, overridden key by key by the
     * configuration file when the settings say to use one and it exists. The file is read as last saved.
     *
     * @return the policy in effect
     */
    public TagPolicy tagPolicy() {
        return resolvedTagPolicy().policy();
    }

    /**
     * The policy in effect together with which keys came from the configured file.
     *
     * @return the loaded policy in effect
     */
    public TagPolicy.Loaded resolvedTagPolicy() {
        // stamp first: a change while reading leaves a stale stamp behind, so the next call reads again
        long stamp = inputs.getModificationCount();
        StampedPolicy current = tagPolicy;
        if (current != null && current.stamp() == stamp) {
            return current.loaded();
        }
        TagPolicy.Loaded read = readTagPolicy();
        tagPolicy = new StampedPolicy(stamp, read);
        return read;
    }

    /**
     * Forgets the policy in effect and reanalyzes the project's feature files, as after the settings or the
     * configuration file change.
     */
    public void tagPolicyChanged() {
        inputs.incModificationCount();
        DaemonCodeAnalyzer.getInstance(project).restart();
    }

    /**
     * @param path a changed file's path
     * @return whether it matches the configured tag policy file
     */
    public boolean mayBeTagPolicyFile(String path) {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        if (!settings.usePropertiesFile()) {
            return false;
        }
        String configured = FileUtil.toSystemIndependentName(settings.propertiesFile().strip());
        if (configured.isEmpty()) {
            return false;
        }
        String changed = FileUtil.toSystemIndependentName(path.strip());
        if (FileUtil.isAbsolute(configured)) {
            return changed.equals(configured);
        }
        VirtualFile projectDir = ProjectUtil.guessProjectDir(project);
        if (projectDir != null) {
            String expected = FileUtil.toSystemIndependentName(projectDir.getPath() + "/" + configured);
            if (changed.equals(expected)) {
                return true;
            }
        }
        return changed.endsWith("/" + configured) || changed.equals(configured);
    }

    /**
     * @return the configured configuration file, or {@code null} if none is configured or found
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

    private TagPolicy.Loaded readTagPolicy() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        TagPolicy configured = settings.tagPolicy();
        if (!settings.usePropertiesFile()) {
            return TagPolicy.Loaded.ofFallback(configured);
        }
        VirtualFile file = tagPolicyFile();
        if (file == null || file.isDirectory()) {
            return TagPolicy.Loaded.ofFallback(configured);
        }
        try {
            byte[] content = file.contentsToByteArray();
            if (TagPolicy.isJsonFile(file.getName())) {
                return TagPolicy.fromJsonDetailed(new ByteArrayInputStream(content), configured);
            }
            Properties properties = new Properties();
            properties.load(new ByteArrayInputStream(content));
            return TagPolicy.fromPropertiesDetailed(properties, configured);
        } catch (IOException | RuntimeException e) {
            LOG.info("Cannot read the tag policy from " + file.getPath() + "; using the settings", e);
            return TagPolicy.Loaded.ofFallback(configured);
        }
    }

    /**
     * Analyzes {@code file} against the contributed glue, reusing the result until the file, a contributor's
     * {@linkplain GherkinGlueContributor#modificationTracker tracker}, or the {@linkplain #tagPolicy() tag policy}
     * changes.
     */
    public ResolvedAnalysis analyze(PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> {
            ANALYSES.incrementAndGet();
            return CachedValueProvider.Result.create(analyze(file, ExtendedGherkinParses.syntaxOf(file)),
                    analysisDependencies(file));
        });
    }

    private static final AtomicLong ANALYSES = new AtomicLong();

    /** @return how many feature files have been analyzed, for tests to tell an analysis from a cached one */
    @TestOnly
    public static long analyses() {
        return ANALYSES.get();
    }

    /**
     * @return what {@code file}'s {@linkplain #analyze analysis} depends on, for values computed from it to be kept as
     *         long as it is
     */
    Object[] analysisDependencies(PsiFile file) {
        List<Object> dependencies = new ArrayList<>();
        dependencies.add(file);
        dependencies.addAll(analysisInputs());
        return dependencies.toArray();
    }

    /**
     * @return what every feature file's analysis depends on besides the file itself: the inputs this service owns
     *         (contributors, tag policy) and each contributor's glue
     */
    List<ModificationTracker> analysisInputs() {
        List<ModificationTracker> trackers = new ArrayList<>();
        trackers.add(inputs);
        trackers.add(project.getService(ExtendedGherkinDialects.class).dialectChanges());
        for (GherkinGlueContributor contributor : GherkinGlueContributor.EP_NAME.getExtensionList()) {
            trackers.add(contributor.modificationTracker(project));
        }
        return trackers;
    }

    /**
     * Analyzes {@code text} as if it were the content of {@code contextFile}, without caching, such as the text being
     * completed.
     */
    public ResolvedAnalysis analyzeText(PsiFile contextFile, String text) {
        return analyze(contextFile, text, null);
    }

    /** Analyzes {@code file}'s tree, already parsed. */
    private ResolvedAnalysis analyze(PsiFile file, ExtendedGherkinParses.Parsed syntax) {
        return analyze(file, syntax.tree().text(), syntax);
    }

    /**
     * @param syntax {@code text}'s tree, which is analyzed when it is in the language's dialects; else, or when
     *               {@code null}, {@code text} is parsed
     */
    @SuppressWarnings("ReferenceEquality") // dialects are one cached instance until they change
    private ResolvedAnalysis analyze(PsiFile contextFile, String text, ExtendedGherkinParses.@Nullable Parsed syntax) {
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
        SyntaxTree tree = syntax != null && syntax.dialects() == language.dialects()
                ? syntax.tree()
                : ExtendedGherkinParses.parse(language.dialects(), text);
        GherkinGlueSnapshot glue = MergedGlue.of(vocabulary, snapshots);
        UnavailableGlue unavailable = UnavailableGlue.of(language, glue.unavailableSteps(),
                glue.unavailableDocStringTypes());
        return new ResolvedAnalysis(language, tree, glue, unavailable, new ExtendedGherkinHooks(language, tree, glue));
    }

    @Override
    public void dispose() {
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
