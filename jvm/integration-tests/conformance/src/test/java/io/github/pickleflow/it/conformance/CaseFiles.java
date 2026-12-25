package io.github.pickleflow.it.conformance;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The kit's files, read from the class path. */
final class CaseFiles {

    private CaseFiles() {
    }

    /** A class path text file. */
    static String text(String resource) {
        try (InputStream in = open(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A class path JSON file, as plain data: maps, lists, texts, numbers and booleans. */
    static Object json(String resource) {
        try (InputStream in = open(resource); JsonReader reader = Json.createReader(in)) {
            return plain(reader.readValue());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A JSON value as plain data. */
    static Object plain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, plain(item)));
                yield map;
            }
            case ARRAY -> {
                List<Object> list = new ArrayList<>();
                ((JsonArray) value).forEach(item -> list.add(plain(item)));
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> ((JsonNumber) value).numberValue();
            case TRUE -> Boolean.TRUE;
            case FALSE -> Boolean.FALSE;
            case NULL -> "";
        };
    }

    private static InputStream open(String resource) {
        return Objects.requireNonNull(CaseFiles.class.getClassLoader().getResourceAsStream(resource), resource);
    }
}
