package io.github.pickleflow.it.cucumberparity;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compares the {@code cucumber.json} PickleFlow wrote for the parity suite with the one Cucumber wrote for it, and
 * the differences with those known, in {@code known-differences.txt}: a difference not listed fails, and so does a
 * listed one that is gone, for the list to tell what is left to close.
 *
 * <p>A difference is told by where it is, its list indexes left out, so that one gap is one line however often it
 * shows: what only one of them has, or a value each has, side by side. What differs from run to run is left out
 * first: durations and timestamps by their value, and failures but for their first line, the stack frames below it
 * being each runner's own. Features are compared by their file.</p>
 */
class CucumberParityTest {

    private static final Path DIR = Path.of(Objects.requireNonNull(System.getProperty("parity.dir"),
            "parity.dir: the directory both runs wrote their cucumber.json in"));

    @Test
    void writesTheCucumberJsonCucumberWritesButForTheKnownDifferences() throws IOException {
        JsonValue cucumber = normalised(read(DIR.resolve("cucumber.json")));
        JsonValue pickleflow = normalised(read(DIR.resolve("pickleflow.json")));
        Set<String> differences = new TreeSet<>();
        compare("", cucumber, pickleflow, differences);
        Set<String> known = known();

        Set<String> unknown = new TreeSet<>(differences);
        unknown.removeAll(known);
        Set<String> gone = new TreeSet<>(known);
        gone.removeAll(differences);
        assertThat(unknown).as("differences from Cucumber not in known-differences.txt").isEmpty();
        assertThat(gone).as("known differences that are gone: remove them from known-differences.txt").isEmpty();
    }

    private static JsonValue read(Path file) throws IOException {
        try (JsonReader reader = Json.createReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            return reader.readValue();
        }
    }

    private static Set<String> known() throws IOException {
        try (InputStream in = CucumberParityTest.class.getResourceAsStream("/known-differences.txt")) {
            String text = new String(Objects.requireNonNull(in, "known-differences.txt").readAllBytes(),
                    StandardCharsets.UTF_8);
            return text.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    /** {@code value} without what differs from run to run, its features in the order of their files. */
    private static JsonValue normalised(JsonValue value) {
        JsonValue clean = clean(value);
        List<JsonValue> features = new ArrayList<>(clean.asJsonArray());
        features.sort(Comparator.comparing(feature -> feature.asJsonObject().getString("uri", "")));
        return Json.createArrayBuilder(features).build();
    }

    private static JsonValue clean(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                var object = Json.createObjectBuilder();
                value.asJsonObject().forEach((key, item) -> object.add(key, switch (key) {
                    case "duration", "start_timestamp" -> Json.createValue("<" + key + ">");
                    case "error_message" -> Json.createValue(((JsonString) item).getString().lines().findFirst()
                            .orElse("").strip());
                    default -> clean(item);
                }));
                yield object.build();
            }
            case ARRAY -> {
                var array = Json.createArrayBuilder();
                value.asJsonArray().forEach(item -> array.add(clean(item)));
                yield array.build();
            }
            default -> value;
        };
    }

    private static void compare(String path, JsonValue cucumber, JsonValue pickleflow, Set<String> differences) {
        if (cucumber instanceof JsonObject one && pickleflow instanceof JsonObject other) {
            Set<String> keys = new TreeSet<>(one.keySet());
            keys.addAll(other.keySet());
            for (String key : keys) {
                String at = path.isEmpty() ? key : path + "." + key;
                if (!other.containsKey(key)) {
                    differences.add(at + ": only Cucumber writes it");
                } else if (!one.containsKey(key)) {
                    differences.add(at + ": only PickleFlow writes it");
                } else {
                    compare(at, one.get(key), other.get(key), differences);
                }
            }
        } else if (cucumber instanceof JsonArray one && pickleflow instanceof JsonArray other) {
            if (one.size() != other.size()) {
                differences.add(path + "[]: Cucumber writes " + one.size() + ", PickleFlow " + other.size());
            }
            for (int i = 0; i < Math.min(one.size(), other.size()); i++) {
                compare(path + "[]", one.get(i), other.get(i), differences);
            }
        } else if (!cucumber.equals(pickleflow)) {
            differences.add(path + ": Cucumber writes " + shown(cucumber) + ", PickleFlow " + shown(pickleflow));
        }
    }

    private static String shown(JsonValue value) {
        String text = switch (value) {
            case JsonString string -> '"' + string.getString().replace("\n", "\\n") + '"';
            case JsonNumber number -> number.toString();
            case JsonObject object -> "an object";
            case JsonArray array -> "a list";
            default -> value.toString();
        };
        return text.length() > 100 ? text.substring(0, 100) + "…" : text;
    }
}
