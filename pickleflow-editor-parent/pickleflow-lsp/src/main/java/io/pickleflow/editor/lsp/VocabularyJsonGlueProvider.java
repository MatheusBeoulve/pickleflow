package io.pickleflow.editor.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Built-in {@link GlueProvider} reading exported {@code vocabulary.json} files via {@link Vocabularies}, so non-JVM
 * projects or build tools can feed steps, parameter types, and tags into the language server with zero Java code.
 */
final class VocabularyJsonGlueProvider implements GlueProvider {

    static final String OPTION_PATH = "vocabulary.json";
    private static final List<String> CANDIDATES = List.of("vocabulary.json", ".pickleflow/vocabulary.json");

    @Override
    public String id() {
        return "vocabulary-json";
    }

    @Override
    public int priority() {
        return 200;
    }

    @Override
    public Set<String> watchPatterns() {
        return Set.of("**/vocabulary.json");
    }

    @Override
    public boolean supports(WorkspaceContext context) {
        return !findFiles(context).isEmpty();
    }

    @Override
    public GlueSnapshot load(WorkspaceContext context) {
        List<Path> files = findFiles(context);
        if (files.isEmpty()) {
            return GlueSnapshot.EMPTY;
        }
        List<GherkinVocabulary> vocabularies = new ArrayList<>();
        List<VocabularyProblem> problems = new ArrayList<>();
        for (Path file : files) {
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                JsonElement root = JsonParser.parseString(json);
                Vocabularies.Reading reading = Vocabularies.read(toPlain(root));
                vocabularies.add(reading.vocabulary());
                problems.addAll(reading.problems());
            } catch (IOException | JsonSyntaxException e) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                        String.valueOf(e.getMessage())));
            }
        }
        if (vocabularies.isEmpty()) {
            return new GlueSnapshot(GherkinVocabulary.standard(), Map.of(), Map.of(), problems, "");
        }
        if (vocabularies.size() == 1) {
            return new GlueSnapshot(vocabularies.get(0), Map.of(), Map.of(), problems, "");
        }
        WorkspaceVocabulary.Merged merged = WorkspaceVocabulary.mergeVocabularies(vocabularies, problems);
        return new GlueSnapshot(merged.vocabulary(), Map.of(), Map.of(), merged.problems(), "");
    }

    private static List<Path> findFiles(WorkspaceContext context) {
        List<Path> found = new ArrayList<>();
        String configured = context.options().get(OPTION_PATH);
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured);
            if (!path.isAbsolute() && !context.roots().isEmpty()) {
                path = context.roots().get(0).resolve(path);
            }
            if (Files.isRegularFile(path)) {
                found.add(path);
            }
            return found;
        }
        for (Path root : context.roots()) {
            for (String candidate : CANDIDATES) {
                Path file = root.resolve(candidate);
                if (Files.isRegularFile(file)) {
                    found.add(file);
                    break;
                }
            }
        }
        return found;
    }

    private static @Nullable Object toPlain(JsonElement element) {
        if (element.isJsonNull()) {
            return null;
        }
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                map.put(entry.getKey(), toPlain(entry.getValue()));
            }
            return map;
        }
        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            List<@Nullable Object> list = new ArrayList<>(arr.size());
            for (JsonElement item : arr) {
                list.add(toPlain(item));
            }
            return list;
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive prim = element.getAsJsonPrimitive();
            if (prim.isBoolean()) {
                return prim.getAsBoolean();
            }
            if (prim.isNumber()) {
                return prim.getAsNumber();
            }
            return prim.getAsString();
        }
        return Optional.empty().orElse(null);
    }
}
