package io.pickleflow.editor.lsp;

import com.google.gson.GsonBuilder;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VocabularyJsonGlueProviderTest {

    @Test
    void loadsVocabularyJsonFromWorkspaceRoot(@TempDir Path root) throws IOException {
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("ts#login", StepType.Kind.WHEN, "the user signs in as {string}"))
                .docStringTypes(List.of("json"))
                .build();
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(Vocabularies.write(vocab));
        Files.writeString(root.resolve("vocabulary.json"), json, StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = WorkspaceContext.of(List.of(root));
        assertThat(provider.supports(ctx)).isTrue();

        GlueSnapshot snapshot = provider.load(ctx);
        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.vocabulary().stepTypes())
                .extracting(StepType::id)
                .containsExactly("ts#login");
        assertThat(snapshot.vocabulary().docStringTypes()).containsExactly("json");
    }

    @Test
    void reportsInvalidJsonAsProblemWithoutThrowing(@TempDir Path root) throws IOException {
        Path hidden = Files.createDirectories(root.resolve(".pickleflow"));
        Files.writeString(hidden.resolve("vocabulary.json"), "{ not valid json", StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = WorkspaceContext.of(List.of(root));
        assertThat(provider.supports(ctx)).isTrue();

        GlueSnapshot snapshot = provider.load(ctx);
        assertThat(snapshot.problems()).isNotEmpty();
        assertThat(snapshot.vocabulary().stepTypes()).isEmpty();
    }

    @Test
    void supportsExplicitOptionPath(@TempDir Path root) throws IOException {
        Path custom = root.resolve("custom-vocab.json");
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("py#step", StepType.Kind.THEN, "it works"))
                .build();
        Files.writeString(custom, new GsonBuilder().create().toJson(Vocabularies.write(vocab)), StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = new WorkspaceContext(List.of(root), Map.of("vocabulary.json", "custom-vocab.json"));
        assertThat(provider.supports(ctx)).isTrue();
        assertThat(provider.load(ctx).vocabulary().stepTypes()).extracting(StepType::id).containsExactly("py#step");
    }
}
