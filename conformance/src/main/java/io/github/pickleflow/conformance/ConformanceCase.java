package io.github.pickleflow.conformance;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A conformance case: feature files, and the run each host must make of them with the kit's glue, as its
 * {@code case.json} gives them.
 *
 * @param name        the case's folder name
 * @param description what it checks
 * @param features    its feature files, relative to its folder
 * @param query       the query in the PickleFlow query language choosing what of them runs; {@code null} runs it all
 * @param parallelism how many features may run at once, at least 1
 * @param run         the run it expects
 * @since 0.1.0
 */
public record ConformanceCase(String name, String description, List<String> features, @Nullable String query,
                              int parallelism, ExpectedNode run) {

    /** The version of the case format. */
    public static final int FORMAT = 1;

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if it has no feature file, its parallelism is below 1 or its run is not the run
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
        Objects.requireNonNull(run, "run");
        if (run.kind() != Kind.RUN) {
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
                node(json.get("run"), 0));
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
