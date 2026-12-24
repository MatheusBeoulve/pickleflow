package io.github.pickleflow.gherkin.dialect.classpath;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The Gherkin dialects found on a class path. English is the only built-in dialect; any other is data a jar carries
 * at {@value #DIRECTORY}{@code <code>/dialect.json}, such as {@code pickleflow-gherkin-dialect-pt}'s
 * {@code pickleflow/dialects/pt/dialect.json}: a vocabulary document ({@link Vocabularies}) holding that dialect. A
 * regional code's directory writes its {@code -} as {@code _}, such as {@code pt_br}: each directory a package name,
 * which a compiler's class path reads (not {@code META-INF}) and no two dialect jars share.
 *
 * <p>Dialects are found by the language code a {@code # language:} header names, so a host looks up the codes its
 * feature files name: a regional code ({@code pt-BR}) is looked up as itself, then as its language ({@code pt}). A
 * header naming a dialect by an alias ({@code portuguese}) finds it only once its code's file is read.</p>
 *
 * <pre>{@code
 * ClasspathDialects.Found found = ClasspathDialects.find(Set.of("pt"), classLoader);
 * GherkinParser parser = new GherkinParser(found.dialects());
 * }</pre>
 *
 * @since 0.1.0
 */
public final class ClasspathDialects {

    /** The class path directory of the dialect files, each in a directory named after its language code. */
    public static final String DIRECTORY = "pickleflow/dialects/";

    /** The name of a dialect file in its directory. */
    public static final String FILE = "dialect.json";

    /** Opens a class path resource. */
    @FunctionalInterface
    public interface Resources {
        /**
         * @param path a resource path, such as {@code pickleflow/dialects/pt/dialect.json}
         * @return the resource's bytes, or {@code null} when there is none
         * @throws IOException if it cannot be read
         */
        @Nullable InputStream open(String path) throws IOException;
    }

    /**
     * The dialects found.
     *
     * @param dialects English and the dialects found, with their aliases
     * @param problems what could not be read, each naming its file
     */
    public record Found(GherkinDialects dialects, List<String> problems) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Found {
            Objects.requireNonNull(dialects, "dialects");
            problems = List.copyOf(problems);
        }
    }

    private ClasspathDialects() {}

    /**
     * @param codes  language codes, as {@code # language:} headers name them; {@code en} and unknown codes are skipped
     * @param loader the class loader whose class path holds the dialect files
     * @return English and the dialects of {@code codes} found
     */
    public static Found find(Collection<String> codes, ClassLoader loader) {
        Objects.requireNonNull(loader, "loader");
        return find(codes, path -> loader.getResourceAsStream(path));
    }

    /**
     * @param codes     language codes, as {@code # language:} headers name them; {@code en} and unknown codes are skipped
     * @param resources opens the dialect files
     * @return English and the dialects of {@code codes} found
     */
    public static Found find(Collection<String> codes, Resources resources) {
        Objects.requireNonNull(resources, "resources");
        GherkinDialects dialects = GherkinDialects.standard();
        List<String> problems = new ArrayList<>();
        for (String path : paths(codes)) {
            try (InputStream in = resources.open(path)) {
                if (in != null) {
                    dialects = add(dialects, path, in, problems);
                }
            } catch (IOException | JsonException | ClassCastException e) {
                problems.add(path + ": " + e.getMessage());
            }
        }
        return new Found(dialects, problems);
    }

    /**
     * @param codes language codes
     * @return the files to look for, in order, each once: a regional code's, then its language's
     */
    static List<String> paths(Collection<String> codes) {
        Set<String> paths = new LinkedHashSet<>();
        for (String code : codes) {
            String normalized = code.strip().toLowerCase(Locale.ROOT).replace('_', '-');
            if (!normalized.matches("[a-z0-9]+(-[a-z0-9]+)*")) {
                continue; // nothing a file could be named after, such as an alias with spaces
            }
            int dash = normalized.indexOf('-');
            for (String candidate : dash > 0 ? List.of(normalized, normalized.substring(0, dash))
                    : List.of(normalized)) {
                if (!candidate.equals("en")) {
                    paths.add(DIRECTORY + candidate.replace('-', '_') + "/" + FILE);
                }
            }
        }
        return List.copyOf(paths);
    }

    private static GherkinDialects add(GherkinDialects dialects, String path, InputStream in, List<String> problems) {
        Object data;
        try (JsonReader reader = Json.createReader(in)) {
            data = plain(reader.readValue());
        }
        Vocabularies.Reading reading = Vocabularies.read(data);
        for (VocabularyProblem problem : reading.problems()) {
            problems.add(path + ": " + problem);
        }
        GherkinDialects read = reading.vocabulary().dialects();
        GherkinDialects added = dialects;
        for (GherkinDialect dialect : read.dialects()) {
            if (!dialect.languageCode().equals("en")) {
                added = added.with(dialect, read.aliases(dialect).toArray(String[]::new));
            }
        }
        return added;
    }

    /** A JSON value as plain data: maps, lists, text, numbers, booleans and {@code null}. */
    private static @Nullable Object plain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, plain(item)));
                yield map;
            }
            case ARRAY -> {
                List<@Nullable Object> list = new ArrayList<>();
                for (JsonValue item : (JsonArray) value) {
                    list.add(plain(item));
                }
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> {
                JsonNumber number = (JsonNumber) value;
                yield number.isIntegral() ? (Object) number.longValueExact() : number.bigDecimalValue();
            }
            case TRUE -> true;
            case FALSE -> false;
            case NULL -> null;
        };
    }
}
