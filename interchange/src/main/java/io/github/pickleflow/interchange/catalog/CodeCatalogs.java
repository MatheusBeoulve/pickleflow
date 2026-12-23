package io.github.pickleflow.interchange.catalog;

import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes and reads code catalogs as plain data, the shape {@code catalog.schema.json} publishes.
 *
 * @since 0.1.0
 */
public final class CodeCatalogs {

    /** The version of the format written. */
    public static final int FORMAT = 1;

    /** Where the JSON schema of the format is, on the class path of this module. */
    public static final String SCHEMA = "/io/github/pickleflow/interchange/catalog/catalog.schema.json";

    private CodeCatalogs() {}

    /**
     * @param catalog a catalog
     * @return it as plain data, with the current {@value #FORMAT} format version
     */
    public static Map<String, Object> write(CodeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("format", FORMAT);
        data.put("owner", catalog.owner());
        data.put("codes", catalog.codes().stream().map(CodeCatalogs::write).toList());
        return data;
    }

    /**
     * @param code a code of a catalog
     * @return it as plain data, as a catalog holds it
     */
    public static Map<String, Object> write(CodeCatalog.Code code) {
        Objects.requireNonNull(code, "code");
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", code.name());
        entry.put("severity", code.severity().name());
        entry.put("summary", code.summary());
        if (!code.related().isEmpty()) {
            entry.put("related", code.related());
        }
        if (!code.arguments().isEmpty()) {
            entry.put("arguments", code.arguments().stream().map(argument -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", argument.name());
                if (argument.list()) {
                    item.put("list", true);
                }
                if (!argument.description().isEmpty()) {
                    item.put("description", argument.description());
                }
                return item;
            }).toList());
        }
        return entry;
    }

    /**
     * Reads a catalog as a tool does: fields it does not know are ignored, as a later version of the same
     * {@value #FORMAT} format may add them.
     *
     * @param data the catalog as plain data, as a JSON library parses it
     * @return the catalog
     * @throws IllegalArgumentException if it is no catalog of format {@value #FORMAT}
     */
    public static CodeCatalog read(@Nullable Object data) {
        Map<?, ?> catalog = object(data, "a catalog");
        if (!(catalog.get("format") instanceof Number format) || format.doubleValue() != FORMAT) {
            throw new IllegalArgumentException("not a catalog of format " + FORMAT + ": " + catalog.get("format"));
        }
        if (!(catalog.get("codes") instanceof List<?> entries)) {
            throw new IllegalArgumentException("a catalog has its codes, as an array");
        }
        List<CodeCatalog.Code> codes = new ArrayList<>();
        for (Object entry : entries) {
            Map<?, ?> code = object(entry, "a code");
            List<CodeCatalog.Argument> arguments = new ArrayList<>();
            if (code.get("arguments") instanceof List<?> items) {
                for (Object item : items) {
                    Map<?, ?> argument = object(item, "an argument");
                    arguments.add(new CodeCatalog.Argument(text(argument.get("name"), "an argument's name"),
                            Boolean.TRUE.equals(argument.get("list")),
                            argument.get("description") instanceof String description ? description : ""));
                }
            }
            codes.add(new CodeCatalog.Code(text(code.get("name"), "a code's name"),
                    DiagnosticReport.Severity.valueOf(text(code.get("severity"), "severity")),
                    text(code.get("summary"), "summary"),
                    code.get("related") instanceof String related ? related : "", arguments));
        }
        return new CodeCatalog(text(catalog.get("owner"), "owner"), codes);
    }

    private static Map<?, ?> object(@Nullable Object data, String what) {
        if (data instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException(what + " is an object");
    }

    private static String text(@Nullable Object data, String what) {
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a text");
    }
}
