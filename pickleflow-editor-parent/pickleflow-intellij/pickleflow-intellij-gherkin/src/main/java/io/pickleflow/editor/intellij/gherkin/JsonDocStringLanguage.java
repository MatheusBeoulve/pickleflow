package io.pickleflow.editor.intellij.gherkin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Built-in {@link DocStringLanguage} validating and formatting {@code json} and {@code application/json} DocStrings.
 */
public final class JsonDocStringLanguage implements DocStringLanguage {

    private static final Set<String> CONTENT_TYPES = Set.of("json", "application/json");
    private static final Pattern LINE_PATTERN = Pattern.compile("at line (\\d+)");
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .serializeNulls()
            .create();

    @Override
    public Set<String> contentTypes() {
        return CONTENT_TYPES;
    }

    @Override
    public List<DocStringProblem> validate(String content) {
        if (content.isBlank()) {
            return List.of();
        }
        try {
            var unused = readStrict(content);
            return List.of();
        } catch (JsonSyntaxException | JsonIOException | IOException e) {
            String message = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : "Invalid JSON";
            return List.of(new DocStringProblem(lineOf(message), message));
        }
    }

    @Override
    public Optional<String> format(String content, int indent) {
        if (content.isBlank()) {
            return Optional.empty();
        }
        JsonElement element;
        try {
            element = readStrict(content);
        } catch (JsonSyntaxException | JsonIOException | IOException e) {
            return Optional.empty();
        }
        String formatted = PRETTY_GSON.toJson(element);
        String prefix = " ".repeat(Math.max(0, indent));
        String[] lines = formatted.split("\n", -1);
        StringBuilder out = new StringBuilder(formatted.length() + lines.length * prefix.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(prefix).append(lines[i]);
        }
        return Optional.of(out.toString());
    }

    @Override
    public int priority() {
        return 0;
    }

    private static JsonElement readStrict(String content) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement element = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new JsonSyntaxException("Unexpected trailing JSON content " + reader);
            }
            return element;
        }
    }

    private static int lineOf(String message) {
        Matcher matcher = LINE_PATTERN.matcher(message);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
