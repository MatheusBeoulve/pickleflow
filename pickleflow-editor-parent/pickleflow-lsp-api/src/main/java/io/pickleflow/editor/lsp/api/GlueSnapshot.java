package io.pickleflow.editor.lsp.api;

import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a {@link GlueProvider} discovered for a workspace: its vocabulary, source declaration sites for steps and tag
 * types, any non-fatal problems encountered while reading the glue, and an optional content fingerprint.
 *
 * @param vocabulary    the discovered dialects, tag types, step definitions, parameter types, DocString types, value
 *                      syntax, and variables
 * @param stepLocations declaration site by {@code StepType.id()} for Go to Definition; may be empty
 * @param tagLocations  declaration site by {@code TagType.id()} for Go to Definition; may be empty
 * @param problems      non-fatal problems noticed while reading the workspace's glue; may be empty
 * @param fingerprint   digest of the scanned sources so unchanged reloads can be skipped; empty when unknown
 * @since 0.1.0
 */
public record GlueSnapshot(GherkinVocabulary vocabulary,
                           Map<String, SourceLocation> stepLocations,
                           Map<String, SourceLocation> tagLocations,
                           List<VocabularyProblem> problems,
                           String fingerprint) {

    /** An empty snapshot carrying the standard vocabulary and no declarations. */
    public static final GlueSnapshot EMPTY = new GlueSnapshot(
            GherkinVocabulary.standard(), Map.of(), Map.of(), List.of(), "");

    /**
     * Validates and defensively copies snapshot components.
     *
     * @throws NullPointerException if any component is {@code null}
     */
    public GlueSnapshot {
        Objects.requireNonNull(vocabulary, "vocabulary");
        stepLocations = Map.copyOf(Objects.requireNonNull(stepLocations, "stepLocations"));
        tagLocations = Map.copyOf(Objects.requireNonNull(tagLocations, "tagLocations"));
        problems = List.copyOf(Objects.requireNonNull(problems, "problems"));
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    /**
     * Creates a snapshot carrying only {@code vocabulary}, with no declaration locations, problems, or fingerprint.
     *
     * @param vocabulary the discovered vocabulary
     * @return the snapshot
     */
    public static GlueSnapshot of(GherkinVocabulary vocabulary) {
        return new GlueSnapshot(vocabulary, Map.of(), Map.of(), List.of(), "");
    }
}
