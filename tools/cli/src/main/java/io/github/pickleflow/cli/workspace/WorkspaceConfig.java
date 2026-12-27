package io.github.pickleflow.cli.workspace;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Language-agnostic workspace configuration loaded from {@code pickleflow.json} or defaults.
 *
 * @param workspaceRoot normalized absolute root directory of the workspace
 * @param features      feature paths or glob patterns (empty means scan workspace)
 * @param vocabularies  vocabulary JSON paths or glob patterns (empty means auto-discover)
 * @param producers     configured vocabulary producer commands
 * @param runners       configured named runner command templates ({@code {query}}, {@code {path}}, and {@code {results}}
 *                      placeholders, shell-quoted by the CLI so leave them unquoted in templates)
 * @param strictTags    whether unknown tags are reported as strict-tag errors
 * @param watch         whether background file watching is enabled
 * @param commandTimeoutSeconds maximum time a runner or producer command may run before it is stopped
 * @param maxCommandOutputBytes maximum combined command output kept in memory
 * @param diagnostics   producers' diagnostics report paths or glob patterns (empty means auto-discover)
 * @param catalogs      producers' code catalog paths or glob patterns (empty means auto-discover)
 * @param bindings      producers' bindings document paths or glob patterns (empty means auto-discover)
 */
public record WorkspaceConfig(
        Path workspaceRoot,
        List<String> features,
        List<String> vocabularies,
        List<ProducerConfig> producers,
        Map<String, String> runners,
        boolean strictTags,
        boolean watch,
        long commandTimeoutSeconds,
        long maxCommandOutputBytes,
        List<String> diagnostics,
        List<String> catalogs,
        List<String> bindings
) {

    /** Default time a runner or producer command may run: ten minutes. */
    public static final long DEFAULT_COMMAND_TIMEOUT_SECONDS = 600;
    /** Default combined runner or producer output kept in memory: eight MiB. */
    public static final long DEFAULT_MAX_COMMAND_OUTPUT_BYTES = 8L * 1024 * 1024;

    /**
     * Validates and normalizes configuration fields.
     */
    public WorkspaceConfig {
        workspaceRoot = Objects.requireNonNull(workspaceRoot, "workspaceRoot").toAbsolutePath().normalize();
        features = cleanStrings(features);
        vocabularies = cleanStrings(vocabularies);
        diagnostics = cleanStrings(diagnostics);
        catalogs = cleanStrings(catalogs);
        bindings = cleanStrings(bindings);
        producers = List.copyOf(Objects.requireNonNull(producers, "producers"));
        runners = cleanRunners(runners);
        if (commandTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("commandTimeoutSeconds must be positive: " + commandTimeoutSeconds);
        }
        if (maxCommandOutputBytes <= 0) {
            throw new IllegalArgumentException("maxCommandOutputBytes must be positive: " + maxCommandOutputBytes);
        }
    }

    /**
     * Convenience constructor discovering producers' diagnostics reports, code catalogs and bindings.
     *
     * @param workspaceRoot         workspace root directory
     * @param features              feature paths or glob patterns
     * @param vocabularies          vocabulary JSON paths or glob patterns
     * @param producers             configured vocabulary producer commands
     * @param runners               configured named runner command templates
     * @param strictTags            whether unknown tags are reported as strict-tag errors
     * @param watch                 whether background file watching is enabled
     * @param commandTimeoutSeconds maximum time a runner or producer command may run
     * @param maxCommandOutputBytes maximum combined command output kept in memory
     */
    public WorkspaceConfig(Path workspaceRoot,
                           List<String> features,
                           List<String> vocabularies,
                           List<ProducerConfig> producers,
                           Map<String, String> runners,
                           boolean strictTags,
                           boolean watch,
                           long commandTimeoutSeconds,
                           long maxCommandOutputBytes) {
        this(workspaceRoot, features, vocabularies, producers, runners, strictTags, watch, commandTimeoutSeconds,
                maxCommandOutputBytes, List.of(), List.of(), List.of());
    }

    /**
     * Convenience constructor using the default command timeout and output limit.
     *
     * @param workspaceRoot workspace root directory
     * @param features      feature paths or glob patterns
     * @param vocabularies  vocabulary JSON paths or glob patterns
     * @param producers     configured vocabulary producer commands
     * @param runners       configured named runner command templates
     * @param strictTags    whether unknown tags are reported as strict-tag errors
     * @param watch         whether background file watching is enabled
     */
    public WorkspaceConfig(Path workspaceRoot,
                           List<String> features,
                           List<String> vocabularies,
                           List<ProducerConfig> producers,
                           Map<String, String> runners,
                           boolean strictTags,
                           boolean watch) {
        this(workspaceRoot, features, vocabularies, producers, runners, strictTags, watch,
                DEFAULT_COMMAND_TIMEOUT_SECONDS, DEFAULT_MAX_COMMAND_OUTPUT_BYTES);
    }

    /**
     * Convenience constructor without explicit {@code runners}.
     *
     * @param workspaceRoot workspace root directory
     * @param features      feature paths or glob patterns
     * @param vocabularies  vocabulary JSON paths or glob patterns
     * @param producers     configured vocabulary producer commands
     * @param strictTags    whether unknown tags are reported as strict-tag errors
     * @param watch         whether background file watching is enabled
     */
    public WorkspaceConfig(Path workspaceRoot,
                           List<String> features,
                           List<String> vocabularies,
                           List<ProducerConfig> producers,
                           boolean strictTags,
                           boolean watch) {
        this(workspaceRoot, features, vocabularies, producers, Map.of(), strictTags, watch);
    }

    /**
     * Creates default configuration rooted at {@code workspaceRoot}.
     *
     * @param workspaceRoot workspace root directory
     * @return default configuration
     */
    public static WorkspaceConfig defaults(Path workspaceRoot) {
        return new WorkspaceConfig(workspaceRoot, List.of(), List.of(), List.of(), Map.of(), false, true);
    }

    /**
     * Loads {@code pickleflow.json} (or an explicit config file) relative to {@code workspaceRoot}.
     *
     * @param workspaceRoot      workspace root directory
     * @param explicitConfigFile optional explicit config file path
     * @param strictTagsOverride whether CLI flags force strict tags on
     * @param watch              whether background watching is enabled
     * @return loaded configuration
     */
    public static WorkspaceConfig load(Path workspaceRoot,
                                       @Nullable Path explicitConfigFile,
                                       boolean strictTagsOverride,
                                       boolean watch) {
        Path root = Objects.requireNonNull(workspaceRoot, "workspaceRoot").toAbsolutePath().normalize();
        Path configFile;
        if (explicitConfigFile != null) {
            configFile = (explicitConfigFile.isAbsolute()
                    ? explicitConfigFile
                    : root.resolve(explicitConfigFile)).toAbsolutePath().normalize();
            if (!Files.isRegularFile(configFile)) {
                throw new IllegalArgumentException("Config file does not exist: " + configFile);
            }
        } else {
            configFile = root.resolve("pickleflow.json");
            if (!Files.isRegularFile(configFile)) {
                return new WorkspaceConfig(root, List.of(), List.of(), List.of(), Map.of(), strictTagsOverride, watch);
            }
        }

        String text;
        try {
            text = Files.readString(configFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading config file: " + configFile, e);
        }

        Map<String, @Nullable Object> data = JsonCodec.parseObject(text);
        List<String> features = stringList(data.get("features"), "features");
        List<String> vocabularies = stringList(data.get("vocabularies"), "vocabularies");
        List<String> diagnostics = stringList(data.get("diagnostics"), "diagnostics");
        List<String> catalogs = stringList(data.get("catalogs"), "catalogs");
        List<String> bindings = stringList(data.get("bindings"), "bindings");
        List<ProducerConfig> producers = parseProducers(data.get("producers"));
        Map<String, String> runners = parseRunners(data.get("runners"));
        boolean strictTags = strictTagsOverride || optionalBoolean(data.get("strictTags"), "strictTags");
        long commandTimeoutSeconds = optionalPositiveLong(
                data.get("commandTimeoutSeconds"), "commandTimeoutSeconds", DEFAULT_COMMAND_TIMEOUT_SECONDS);
        long maxCommandOutputBytes = optionalPositiveLong(
                data.get("maxCommandOutputBytes"), "maxCommandOutputBytes", DEFAULT_MAX_COMMAND_OUTPUT_BYTES);
        return new WorkspaceConfig(root, features, vocabularies, producers, runners, strictTags, watch,
                commandTimeoutSeconds, maxCommandOutputBytes, diagnostics, catalogs, bindings);
    }

    private static List<String> cleanStrings(List<String> values) {
        Objects.requireNonNull(values, "values");
        return values.stream()
                .map(item -> Objects.requireNonNull(item, "item").trim())
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static List<String> stringList(@Nullable Object raw, String field) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            throw new IllegalArgumentException("Config field '" + field + "' must be an array of strings");
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException("Config field '" + field + "' must contain only strings");
            }
            if (!text.isBlank()) {
                result.add(text.trim());
            }
        }
        return List.copyOf(result);
    }

    private static List<ProducerConfig> parseProducers(@Nullable Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            throw new IllegalArgumentException("Config field 'producers' must be an array of objects");
        }
        List<ProducerConfig> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Each entry in 'producers' must be a JSON object");
            }
            Object rawName = map.get("name");
            Object rawRun = map.get("run");
            if (!(rawName instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException("Producer entry requires a non-blank 'name'");
            }
            if (!(rawRun instanceof String run) || run.isBlank()) {
                throw new IllegalArgumentException("Producer '" + name + "' requires a non-blank 'run' command");
            }
            List<String> watch = stringList(map.get("watch"), "producers[].watch");
            result.add(new ProducerConfig(name.trim(), run.trim(), watch));
        }
        return List.copyOf(result);
    }

    private static Map<String, String> cleanRunners(Map<String, String> runners) {
        Objects.requireNonNull(runners, "runners");
        if (runners.isEmpty()) {
            return Map.of();
        }
        Map<String, String> cleaned = new LinkedHashMap<>();
        runners.forEach((key, value) -> {
            String name = Objects.requireNonNull(key, "runner name").trim();
            String command = Objects.requireNonNull(value, "runner command").trim();
            if (name.isEmpty() || command.isEmpty()) {
                throw new IllegalArgumentException("Runner names and commands must not be blank");
            }
            cleaned.put(name, command);
        });
        return Collections.unmodifiableMap(cleaned);
    }

    private static Map<String, String> parseRunners(@Nullable Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Config field 'runners' must be an object mapping names to commands");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException("Runner entry requires a non-blank name");
            }
            if (!(entry.getValue() instanceof String command) || command.isBlank()) {
                throw new IllegalArgumentException("Runner '" + name + "' requires a non-blank command template");
            }
            result.put(name.trim(), command.trim());
        }
        return Collections.unmodifiableMap(result);
    }

    private static boolean optionalBoolean(@Nullable Object raw, String field) {
        if (raw == null) {
            return false;
        }
        if (!(raw instanceof Boolean flag)) {
            throw new IllegalArgumentException("Config field '" + field + "' must be a boolean");
        }
        return flag;
    }

    private static long optionalPositiveLong(@Nullable Object raw, String field, long fallback) {
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException("Config field '" + field + "' must be a positive integer");
        }
        long value = number.longValue();
        if (value <= 0 || number.doubleValue() != (double) value) {
            throw new IllegalArgumentException("Config field '" + field + "' must be a positive integer");
        }
        return value;
    }
}
