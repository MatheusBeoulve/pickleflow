package io.pickleflow.runner.core;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.interchange.results.JsonLine;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * Protocol-agnostic command-line entrypoint for discovering and executing PickleFlow specifications from IDEs, CI
 * scripts, and external tools.
 *
 * <p>Output formatting is intentionally delegated to {@link io.pickleflow.reporting.api.Reporter} implementations
 * enabled through configuration overrides (for example {@code -Dpickleflow.reporting.teamcity.enabled=true} for
 * IntelliJ or {@code -Dpickleflow.reporting.events.enabled=true} for VS Code and other tools).</p>
 */
public final class PickleFlowMain {

    private PickleFlowMain() {}

    /**
     * Entrypoint invoking {@link #run(String[], PrintStream, PrintStream)} and exiting with its status code.
     *
     * @param args CLI arguments
     */
    public static void main(String[] args) {
        int exitCode = run(args, System.out, System.err);
        System.exit(exitCode);
    }

    /**
     * Parses {@code args}, discovers or runs specifications, and returns the process exit code.
     *
     * @param args CLI arguments
     * @param out  standard output stream (used for {@code --discover} JSON)
     * @param err  error output stream for diagnostics
     * @return {@code 0} on success, {@code 1} on test or discovery failure, {@code 2} on invalid arguments
     */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = context != null ? context : PickleFlowMain.class.getClassLoader();
        return run(args, loader, out, err);
    }

    /**
     * Parses {@code args}, discovers or runs specifications using {@code loader}, and returns the process exit code.
     *
     * @param args   CLI arguments
     * @param loader class loader for specification and SPI discovery
     * @param out    standard output stream (used for {@code --discover} JSON)
     * @param err    error output stream for diagnostics
     * @return {@code 0} on success, {@code 1} on test or discovery failure, {@code 2} on invalid arguments
     */
    public static int run(String[] args, ClassLoader loader, PrintStream out, PrintStream err) {
        Objects.requireNonNull(args, "args");
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");

        Options options;
        try {
            options = parseArgs(args);
        } catch (IllegalArgumentException e) {
            err.println("Error: " + e.getMessage());
            printUsage(err);
            return 2;
        }
        if (options.help()) {
            printUsage(out);
            return 0;
        }

        List<NodeTargetSelector.Target> parsedTargets;
        try {
            parsedTargets = options.selects().stream().map(NodeTargetSelector::parse).toList();
        } catch (IllegalArgumentException e) {
            err.println("Error: " + e.getMessage());
            printUsage(err);
            return 2;
        }

        Map<String, String> overrides = new LinkedHashMap<>(options.overrides());
        if (options.query() != null) {
            overrides.put(PickleFlowRuntime.QUERY_KEY, options.query());
        }
        if (options.parallelism() != null) {
            overrides.put(PickleFlowRuntime.PARALLELISM_KEY, options.parallelism().toString());
        }

        List<ExecutableSpecification> specs;
        try {
            specs = options.specClassNames().isEmpty()
                    ? discoverSpecs(loader)
                    : loadSpecs(options.specClassNames(), loader);
        } catch (RuntimeException e) {
            err.println("Error loading specifications: " + e.getMessage());
            return 1;
        }
        if (specs.isEmpty()) {
            err.println("No ExecutableSpecification found on classpath. "
                    + "Ensure pickleflow-processor annotation processing is enabled and the project is compiled "
                    + "(or pass --spec <class>).");
            return 1;
        }

        if (options.discoverOnly()) {
            Container plan;
            try {
                plan = PickleFlowRuntime.discoverPlan(loader, overrides, node -> true, specs, false, parsedTargets);
            } catch (RuntimeException e) {
                err.println("Error discovering specifications: " + e.getMessage());
                return 1;
            }
            out.println(JsonLine.write(nodeToJson(plan)));
            out.flush();
            return 0;
        }

        Set<String> preselectedIds = null;
        if (!parsedTargets.isEmpty()) {
            try {
                Map<String, String> selectOnlyOverrides = new LinkedHashMap<>(overrides);
                selectOnlyOverrides.remove(PickleFlowRuntime.QUERY_KEY);
                Container selectPlan = PickleFlowRuntime.discoverPlan(
                        loader, selectOnlyOverrides, node -> true, specs, false, parsedTargets);
                if (selectPlan.children().isEmpty()) {
                    err.println("No PickleFlow scenarios matched selection: " + String.join(", ", options.selects()));
                    return 1;
                }
                if (options.query() != null && !options.query().isBlank()) {
                    Set<String> matchedIds = NodeQueryFilter.matchingIds(selectPlan, Queries.parse(options.query()));
                    if (matchedIds.isEmpty()) {
                        err.println("No PickleFlow scenarios matched selection ("
                                + String.join(", ", options.selects())
                                + ") and query (" + options.query() + ")");
                        return 1;
                    }
                    preselectedIds = matchedIds;
                }
            } catch (RuntimeException e) {
                err.println("Error discovering specifications: " + e.getMessage());
                return 1;
            }
        }

        Launcher launcher;
        try {
            PickleFlowRuntime.Builder builder = PickleFlowRuntime.builder(loader)
                    .overrides(overrides)
                    .discover(false)
                    .specifications(specs);
            if (preselectedIds != null) {
                Set<String> finalIds = preselectedIds;
                builder.applyQuery(false).select(node -> finalIds.contains(node.descriptor().id()));
            } else {
                builder.selectTargets(parsedTargets);
            }
            launcher = builder.build();
        } catch (RuntimeException e) {
            err.println("Error discovering specifications: " + e.getMessage());
            return 1;
        }

        if (!parsedTargets.isEmpty() && launcher.plan().children().isEmpty()) {
            String activeQuery = options.query() != null
                    ? options.query()
                    : overrides.get(PickleFlowRuntime.QUERY_KEY);
            if (activeQuery != null && !activeQuery.isBlank()) {
                err.println("No PickleFlow scenarios matched selection (" + String.join(", ", options.selects())
                        + ") and query (" + activeQuery + ")");
            } else {
                err.println("No PickleFlow scenarios matched selection: " + String.join(", ", options.selects()));
            }
            return 1;
        }

        try {
            Result result = launcher.run();
            if (result.status() == Status.FAILED) {
                Throwable failure = result.failure();
                if (failure != null) {
                    err.println("PickleFlow execution failed: "
                            + (failure.getMessage() != null ? failure.getMessage() : failure));
                    failure.printStackTrace(err);
                } else {
                    err.println("PickleFlow execution failed.");
                }
                return 1;
            }
            return 0;
        } catch (RuntimeException | Error e) {
            err.println("PickleFlow execution failed: " + e.getMessage());
            return 1;
        }
    }

    private static List<ExecutableSpecification> discoverSpecs(ClassLoader loader) {
        List<ExecutableSpecification> specs = new ArrayList<>();
        for (ExecutableSpecification spec : ServiceLoader.load(ExecutableSpecification.class, loader)) {
            specs.add(spec);
        }
        return specs;
    }

    private static List<ExecutableSpecification> loadSpecs(List<String> classNames, ClassLoader loader) {
        List<ExecutableSpecification> specs = new ArrayList<>(classNames.size());
        for (String className : classNames) {
            try {
                Class<?> candidate = Class.forName(className, true, loader);
                if (!ExecutableSpecification.class.isAssignableFrom(candidate)
                        || candidate.isInterface()
                        || Modifier.isAbstract(candidate.getModifiers())) {
                    throw new IllegalArgumentException("Not a concrete ExecutableSpecification: " + className);
                }
                Constructor<?> ctor = candidate.getDeclaredConstructor();
                ctor.setAccessible(true);
                specs.add((ExecutableSpecification) ctor.newInstance());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot instantiate ExecutableSpecification '" + className + "'", e);
            }
        }
        return specs;
    }

    private static Map<String, @Nullable Object> nodeToJson(Node node) {
        Descriptor descriptor = node.descriptor();
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        map.put("id", descriptor.id());
        map.put("kind", descriptor.kind().name());
        map.put("name", descriptor.name());
        if (descriptor.kind() != Descriptor.Kind.RUN) {
            map.put("resourcePath", NodeTargetSelector.featurePath(node));
        }
        map.put("uri", descriptor.uri() != null ? descriptor.uri().toString() : null);
        map.put("line", descriptor.location().line());
        map.put("column", descriptor.location().column());
        map.put("tags", descriptor.tags().stream().map(Tag::name).toList());
        if (node instanceof Container container) {
            List<Map<String, @Nullable Object>> children = new ArrayList<>(container.children().size());
            for (Node child : container.children()) {
                children.add(nodeToJson(child));
            }
            map.put("children", children);
        } else {
            map.put("children", List.of());
        }
        return map;
    }

    private static Options parseArgs(String[] args) {
        List<String> selects = new ArrayList<>();
        List<String> specs = new ArrayList<>();
        Map<String, String> overrides = new LinkedHashMap<>();
        String query = null;
        Integer parallelism = null;
        boolean discoverOnly = false;
        boolean help = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--select" -> selects.add(requireValue(args, ++i, "--select"));
                case "--query" -> query = requireValue(args, ++i, "--query");
                case "--spec" -> specs.add(requireValue(args, ++i, "--spec"));
                case "--parallelism" -> {
                    String raw = requireValue(args, ++i, "--parallelism");
                    try {
                        parallelism = Integer.parseInt(raw);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid integer for --parallelism: " + raw, e);
                    }
                    if (parallelism < 0) {
                        throw new IllegalArgumentException("--parallelism must not be negative: " + parallelism);
                    }
                }
                case "--set" -> {
                    String entry = requireValue(args, ++i, "--set");
                    int eq = entry.indexOf('=');
                    if (eq <= 0) {
                        throw new IllegalArgumentException("Expected key=value for --set, got: " + entry);
                    }
                    overrides.put(entry.substring(0, eq), entry.substring(eq + 1));
                }
                case "--discover" -> discoverOnly = true;
                case "--help", "-h" -> help = true;
                default -> {
                    if (arg.startsWith("--select=")) {
                        selects.add(arg.substring("--select=".length()));
                    } else if (arg.startsWith("--query=")) {
                        query = arg.substring("--query=".length());
                    } else if (arg.startsWith("--spec=")) {
                        specs.add(arg.substring("--spec=".length()));
                    } else if (arg.startsWith("--parallelism=")) {
                        String raw = arg.substring("--parallelism=".length());
                        try {
                            parallelism = Integer.parseInt(raw);
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException("Invalid integer for --parallelism: " + raw, e);
                        }
                        if (parallelism < 0) {
                            throw new IllegalArgumentException("--parallelism must not be negative: " + parallelism);
                        }
                    } else if (arg.startsWith("--set=")) {
                        String entry = arg.substring("--set=".length());
                        int eq = entry.indexOf('=');
                        if (eq <= 0) {
                            throw new IllegalArgumentException("Expected key=value for --set, got: " + entry);
                        }
                        overrides.put(entry.substring(0, eq), entry.substring(eq + 1));
                    } else {
                        throw new IllegalArgumentException("Unknown argument: " + arg);
                    }
                }
            }
        }
        return new Options(selects, specs, overrides, query, parallelism, discoverOnly, help);
    }

    private static String requireValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static void printUsage(PrintStream stream) {
        stream.println("Usage: PickleFlowMain [options]");
        stream.println("  --select <path[:line]>   Select feature, directory, or line target (repeatable)");
        stream.println("  --query <expression>     Filter scenarios using PickleFlow Query Language");
        stream.println("  --spec <class>           Explicit ExecutableSpecification class name (repeatable)");
        stream.println("  --parallelism <n>        Maximum concurrent features (0 = engine default)");
        stream.println("  --set <key=value>        Configuration override (repeatable)");
        stream.println("  --discover               Print discovered execution tree as JSON without running");
        stream.println("  --help, -h               Show this help text");
    }

    private record Options(
            List<String> selects,
            List<String> specClassNames,
            Map<String, String> overrides,
            @Nullable String query,
            @Nullable Integer parallelism,
            boolean discoverOnly,
            boolean help) {}
}
