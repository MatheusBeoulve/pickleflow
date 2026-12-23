package io.pickleflow.cli.workspace;

import io.pickleflow.gherkin.model.step.FeatureDirectories;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The Gherkin language each feature file of a workspace is read with: the merged vocabulary as it applies to the
 * file's directory ({@link GherkinVocabulary#forFeature}), so the step definitions and parameter types of glue limited
 * to some feature directories apply to those features alone. Files whose vocabularies are alike share one language.
 */
public final class FeatureLanguages {

    private final GherkinVocabulary vocabulary;
    private final Function<GherkinVocabulary, GherkinLanguage> build;
    private final GherkinLanguage anywhere;
    private final Map<String, GherkinLanguage> byDirectory = new ConcurrentHashMap<>();
    private final Map<GherkinVocabulary, GherkinLanguage> byVocabulary = new ConcurrentHashMap<>();

    /**
     * @param vocabulary the merged vocabulary
     * @param build      how a language is made from a vocabulary
     */
    FeatureLanguages(GherkinVocabulary vocabulary, Function<GherkinVocabulary, GherkinLanguage> build) {
        this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        this.build = Objects.requireNonNull(build, "build");
        GherkinVocabulary unplaced = vocabulary.forFeature(null);
        this.anywhere = build.apply(unplaced);
        byVocabulary.put(unplaced, anywhere);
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
        String directory = FeatureDirectories.directoryOf(path.replace('\\', '/'));
        return byDirectory.computeIfAbsent(directory,
                key -> byVocabulary.computeIfAbsent(vocabulary.forFeature(key), build));
    }
}
