package io.pickleflow.editor.lsp.api;

import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LspApiTest {

    @Test
    void validatesSourceLocationBounds() {
        URI uri = URI.create("file:///Steps.java");
        SourceLocation loc = SourceLocation.of(uri, 12);
        assertThat(loc.uri()).isEqualTo(uri);
        assertThat(loc.line()).isEqualTo(12);
        assertThat(loc.column()).isEqualTo(1);

        assertThatThrownBy(() -> new SourceLocation(uri, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceLocation(uri, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defensivelyCopiesSnapshotAndContext() {
        URI uri = URI.create("file:///Steps.java");
        Map<String, SourceLocation> steps = new HashMap<>();
        steps.put("s1", SourceLocation.of(uri, 10));
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("s1", StepType.Kind.GIVEN, "a step"))
                .build();

        GlueSnapshot snapshot = new GlueSnapshot(vocab, steps, Map.of(), List.of(), "fp-1");
        steps.put("s2", SourceLocation.of(uri, 20));
        assertThat(snapshot.stepLocations()).containsOnlyKeys("s1");
        assertThat(GlueSnapshot.of(vocab).fingerprint()).isEmpty();
        assertThat(GlueSnapshot.EMPTY.vocabulary()).isEqualTo(GherkinVocabulary.standard());
        assertThat(GlueSnapshot.EMPTY.problems()).isEmpty();

        WorkspaceContext ctx = WorkspaceContext.of(List.of(Path.of(".")));
        assertThat(ctx.roots()).hasSize(1);
        assertThat(ctx.options()).isEmpty();
        assertThat(WorkspaceContext.EMPTY.roots()).isEmpty();
    }

    @Test
    void providerHasSensibleDefaults() {
        GlueProvider provider = new GlueProvider() {
            @Override
            public String id() {
                return "custom";
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return new GlueSnapshot(GherkinVocabulary.standard(), Map.of(), Map.of(),
                        List.of(new VocabularyProblem(VocabularyProblem.Code.INVALID, "p", "bad")), "");
            }
        };
        assertThat(provider.priority()).isEqualTo(100);
        assertThat(provider.watchPatterns()).isEmpty();
    }
}
