package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The Gherkin language each feature file of a workspace is read with.
 *
 * <p>A vocabulary exported for a build module names the {@linkplain GherkinVocabulary.Origin#featureRoots() feature
 * roots} of the module: it applies to the feature files under them, with the vocabularies naming none, which apply to
 * any. When roots nest, as a module's inside another's directory, a file is the innermost one's: the vocabularies
 * whose root holding it is the deepest apply. A file under no vocabulary's roots, or whose place is not known, is read
 * with every vocabulary. Within them, the
 * step definitions and parameter types limited to some feature directories apply to those alone
 * ({@link GherkinVocabulary#forFeature}). Files whose vocabularies are alike share one language.</p>
 */
public final class FeatureLanguages {

    /**
     * A vocabulary read, and where the feature files it applies to are.
     *
     * @param vocabulary   the vocabulary
     * @param featureRoots the directories holding them, absolute and normalized; empty when it applies to any
     */
    record Placed(GherkinVocabulary vocabulary, List<Path> featureRoots) {

        Placed {
            Objects.requireNonNull(vocabulary, "vocabulary");
            featureRoots = List.copyOf(featureRoots);
        }

        /**
         * @param file a file, absolute and normalized
         * @return how deep its deepest root holding the file is, in names; {@code -1} when none holds it
         */
        int depth(Path file) {
            return depth(featureRoots, file);
        }

        static int depth(List<Path> featureRoots, Path file) {
            int depth = -1;
            for (Path root : featureRoots) {
                if (file.startsWith(root)) {
                    depth = Math.max(depth, root.getNameCount());
                }
            }
            return depth;
        }
    }

    private final Path workspaceRoot;
    private final List<Placed> placed;
    private final Function<List<GherkinVocabulary>, GherkinVocabulary> merge;
    private final Function<GherkinVocabulary, GherkinLanguage> build;
    private final GherkinVocabulary everything;
    private final GherkinLanguage anywhere;
    private final Map<Path, GherkinLanguage> byDirectory = new ConcurrentHashMap<>();
    private final Map<List<Integer>, GherkinVocabulary> byVocabularies = new ConcurrentHashMap<>();
    private final Map<GherkinVocabulary, GherkinLanguage> byVocabulary = new ConcurrentHashMap<>();

    /**
     * @param workspaceRoot the workspace root, absolute and normalized, which relative paths are read from
     * @param placed        the vocabularies read, in precedence order
     * @param merge         how vocabularies merge into one
     * @param build         how a language is made from a vocabulary
     */
    FeatureLanguages(Path workspaceRoot, List<Placed> placed, Function<List<GherkinVocabulary>, GherkinVocabulary> merge,
                     Function<GherkinVocabulary, GherkinLanguage> build) {
        this.workspaceRoot = Objects.requireNonNull(workspaceRoot, "workspaceRoot");
        this.placed = List.copyOf(placed);
        this.merge = Objects.requireNonNull(merge, "merge");
        this.build = Objects.requireNonNull(build, "build");
        this.everything = merge.apply(this.placed.stream().map(Placed::vocabulary).toList());
        GherkinVocabulary unplaced = everything.forFeature(null);
        this.anywhere = build.apply(unplaced);
        byVocabulary.put(unplaced, anywhere);
    }

    /**
     * @return every vocabulary merged, as for a feature file whose place is not known
     */
    GherkinVocabulary everything() {
        return everything;
    }

    /**
     * @return the language of a text whose file is not known
     */
    public GherkinLanguage anywhere() {
        return anywhere;
    }

    /**
     * @param path a feature file, relative to the workspace or absolute; {@code null} when not known
     * @return the language it is read with
     */
    public GherkinLanguage of(@Nullable String path) {
        if (path == null) {
            return anywhere;
        }
        Path file = workspaceRoot.resolve(path).normalize();
        Path directory = Objects.requireNonNullElse(file.getParent(), workspaceRoot);
        String written = FeatureDirectories.directoryOf(path.replace('\\', '/'));
        return byDirectory.computeIfAbsent(directory, key -> {
            List<Integer> applying = applying(file);
            GherkinVocabulary vocabulary = applying.size() == placed.size() ? everything
                    : byVocabularies.computeIfAbsent(applying, indices -> merge.apply(
                            indices.stream().map(index -> placed.get(index).vocabulary()).toList()));
            return byVocabulary.computeIfAbsent(vocabulary.forFeature(written), build);
        });
    }

    /**
     * @param featureRoots the feature roots of a vocabulary, absolute and normalized; empty when it applies to any
     * @param path         a feature file, relative to the workspace or absolute; {@code null} when not known
     * @return whether what was exported with that vocabulary, such as its bindings, applies to the file: its roots
     *         hold it, and no other vocabulary's more deeply, or none holds it
     */
    boolean applies(List<Path> featureRoots, @Nullable String path) {
        if (featureRoots.isEmpty() || path == null) {
            return true;
        }
        Path file = workspaceRoot.resolve(path).normalize();
        int innermost = innermost(file);
        return innermost < 0 || Placed.depth(featureRoots, file) == innermost;
    }

    /** How deep the deepest root holding {@code file} is; {@code -1} when none holds it. */
    private int innermost(Path file) {
        int innermost = -1;
        for (Placed vocabulary : placed) {
            innermost = Math.max(innermost, vocabulary.depth(file));
        }
        return innermost;
    }

    /** The indices of the vocabularies {@code file} is read with. */
    private List<Integer> applying(Path file) {
        int innermost = innermost(file);
        List<Integer> holding = new ArrayList<>();
        for (int i = 0; i < placed.size(); i++) {
            if (innermost >= 0 && placed.get(i).depth(file) == innermost) {
                holding.add(i);
            }
        }
        if (holding.isEmpty()) {
            holding = new ArrayList<>();
            for (int i = 0; i < placed.size(); i++) {
                holding.add(i);
            }
            return holding;
        }
        List<Integer> applying = new ArrayList<>();
        for (int i = 0; i < placed.size(); i++) {
            if (placed.get(i).featureRoots().isEmpty() || holding.contains(i)) {
                applying.add(i);
            }
        }
        return applying;
    }
}
