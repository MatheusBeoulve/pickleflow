package io.github.pickleflow.conformance;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A conformance case, as its {@code case.json} gives it: a run case is feature files and the run each host must make
 * of them with the kit's glue; a validation case is feature files and the diagnostics each host must find in them.
 *
 * @param name        the case's folder name
 * @param description what it checks
 * @param features    its feature files, relative to its folder
 * @param query       the query in the PickleFlow query language choosing what of them runs; {@code null} runs it all
 * @param parallelism how many features may run at once, at least 1
 * @param run         the run it expects, for a run case
 * @param validation  what it checks, for a validation case
 * @since 0.1.0
 */
public record ConformanceCase(String name, String description, List<String> features, @Nullable String query,
                              int parallelism, @Nullable ExpectedNode run,
                              @Nullable Validation validation) {

    /** The version of the case format. */
    public static final int FORMAT = 1;

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if it has no feature file, its parallelism is below 1, it is neither or both a run
     *                                  case and a validation case, its run is not the run, or a diagnostic is in a
     *                                  file it does not have
     */
    public ConformanceCase {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        features = List.copyOf(features);
        if (features.isEmpty()) {
            throw new IllegalArgumentException("case '" + name + "' has no feature file");
        }
        if (parallelism < 1) {
            throw new IllegalArgumentException("case '" + name + "' has a parallelism of " + parallelism);
        }
        if ((run == null) == (validation == null)) {
            throw new IllegalArgumentException("case '" + name + "' needs either a run or diagnostics");
        }
        if (validation != null) {
            for (ExpectedDiagnostic diagnostic : validation.diagnostics()) {
                if (!features.contains(diagnostic.file())) {
                    throw new IllegalArgumentException("case '" + name + "' expects a diagnostic in "
                            + diagnostic.file() + ", which is not one of its features");
                }
            }
        }
        if (run != null && run.kind() != Kind.RUN) {
            throw new IllegalArgumentException("case '" + name + "' expects a " + run.kind() + ", not the run");
        }
    }

    /**
     * @param name the case's folder name
     * @param data its {@code case.json}, parsed as plain data
     * @return the case
     * @throws IllegalArgumentException if it is not a case of format {@value #FORMAT}
     */
    public static ConformanceCase read(String name, @Nullable Object data) {
        Map<?, ?> json = object(data, "a case");
        if (!(json.get("format") instanceof Number format) || format.doubleValue() != FORMAT) {
            throw new IllegalArgumentException("case '" + name + "' is not of format " + FORMAT);
        }
        List<String> features = new ArrayList<>();
        for (Object feature : list(json.get("features"), "features")) {
            features.add(text(feature, "a feature"));
        }
        return new ConformanceCase(name, text(json.get("description"), "description"), features,
                json.get("query") == null ? null : text(json.get("query"), "query"),
                json.get("parallelism") == null ? 1 : number(json.get("parallelism"), "parallelism"),
                json.get("run") == null ? null : node(json.get("run"), 0), validation(json, features));
    }

    private static @Nullable Validation validation(Map<?, ?> json, List<String> features) {
        if (json.get("diagnostics") == null) {
            return null;
        }
        List<ExpectedDiagnostic> diagnostics = new ArrayList<>();
        for (Object item : list(json.get("diagnostics"), "diagnostics")) {
            Map<?, ?> diagnostic = object(item, "a diagnostic");
            Map<String, Object> arguments = new LinkedHashMap<>();
            object(diagnostic.get("arguments") == null ? Map.of() : diagnostic.get("arguments"), "arguments")
                    .forEach((key, value) -> arguments.put(text(key, "an argument's name"), argument(value)));
            String file;
            if (diagnostic.get("file") != null) {
                file = text(diagnostic.get("file"), "file");
            } else if (features.size() == 1) {
                file = features.getFirst();
            } else {
                throw new IllegalArgumentException("a diagnostic of a case with several features names its file");
            }
            diagnostics.add(new ExpectedDiagnostic(file, text(diagnostic.get("code"), "code"),
                    text(diagnostic.get("severity"), "severity"), number(diagnostic.get("line"), "line"),
                    number(diagnostic.get("column"), "column"), arguments));
        }
        Validation.StrictTags strictTags = null;
        if (json.get("strictTags") != null) {
            Map<?, ?> strict = object(json.get("strictTags"), "strictTags");
            if (strict.get("allowFlags") != null && !(strict.get("allowFlags") instanceof Boolean)) {
                throw new IllegalArgumentException("allowFlags is true or false");
            }
            strictTags = new Validation.StrictTags(text(strict.get("severity"), "severity"),
                    Boolean.TRUE.equals(strict.get("allowFlags")));
        }
        List<Validation.VocabularyProblem> problems = new ArrayList<>();
        for (Object item : list(json.get("vocabularyProblems"), "vocabularyProblems")) {
            Map<?, ?> problem = object(item, "a vocabulary problem");
            problems.add(new Validation.VocabularyProblem(text(problem.get("code"), "code"),
                    text(problem.get("path"), "path")));
        }
        if (json.get("noFile") != null && !(json.get("noFile") instanceof Boolean)) {
            throw new IllegalArgumentException("noFile is true or false");
        }
        return new Validation(text(json.get("vocabulary"), "vocabulary"), Boolean.TRUE.equals(json.get("noFile")),
                strictTags, problems, diagnostics);
    }

    private static Object argument(@Nullable Object value) {
        if (value instanceof List<?> items) {
            List<String> texts = new ArrayList<>();
            for (Object item : items) {
                texts.add(text(item, "an argument's item"));
            }
            return List.copyOf(texts);
        }
        return text(value, "an argument");
    }

    private static ExpectedNode node(@Nullable Object data, int depth) {
        if (depth > 32) {
            throw new IllegalArgumentException("the run nests deeper than 32 nodes");
        }
        Map<?, ?> node = object(data, "a node");
        List<ExpectedNode> children = new ArrayList<>();
        for (Object child : list(node.get("children"), "children")) {
            children.add(node(child, depth + 1));
        }
        Object attempts = node.get("attempts");
        if (attempts != null && !(attempts instanceof Number)) {
            throw new IllegalArgumentException("attempts is a number");
        }
        return new ExpectedNode(Kind.valueOf(text(node.get("kind"), "kind")),
                node.get("name") == null ? null : text(node.get("name"), "name"),
                Status.valueOf(text(node.get("status"), "status")),
                attempts == null ? null : ((Number) attempts).intValue(),
                node.get("failure") == null ? null : text(node.get("failure"), "failure"), children);
    }

    private static Map<?, ?> object(@Nullable Object data, String what) {
        if (data instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException(what + " is a JSON object");
    }

    private static List<?> list(@Nullable Object data, String what) {
        if (data == null) {
            return List.of();
        }
        if (data instanceof List<?> items) {
            return items;
        }
        throw new IllegalArgumentException(what + " is an array");
    }

    private static int number(@Nullable Object data, String what) {
        if (data instanceof Number number && number.doubleValue() == number.intValue()) {
            return number.intValue();
        }
        throw new IllegalArgumentException(what + " is a whole number");
    }

    private static String text(@Nullable Object data, String what) {
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a text");
    }
}
