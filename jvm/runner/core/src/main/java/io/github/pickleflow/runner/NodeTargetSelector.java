package io.github.pickleflow.runner;

import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Parses and evaluates {@code <path>[:<line>]} target selectors against a PickleFlow execution tree.
 *
 * <p>Matching uses classpath-relative feature paths (as carried by {@link Descriptor#id()}) rather than only
 * absolute filesystem paths so targets from editable source roots (for example {@code src/test/resources/features/a.feature})
 * match runtime descriptors loaded from build output directories.</p>
 */
public final class NodeTargetSelector {

    /** Configuration key holding comma- or semicolon-separated {@code <path>[:<line>]} targets. */
    public static final String SELECT_KEY = "pickleflow.select";

    private NodeTargetSelector() {}

    /**
     * A single parsed selection target.
     *
     * @param path normalized forward-slash feature or directory path
     * @param line 1-based line number within the feature file, or {@code 0} for the whole file or directory
     */
    public record Target(String path, int line) {

        /**
         * Validates and normalizes the target.
         *
         * @throws IllegalArgumentException if {@code path} is blank or {@code line} is negative
         */
        public Target {
            Objects.requireNonNull(path, "path");
            if (path.isBlank()) {
                throw new IllegalArgumentException("selection target path must not be blank");
            }
            if (line < 0) {
                throw new IllegalArgumentException("selection target line must not be negative: " + line);
            }
            path = normalizePath(path);
        }

        /**
         * Formats the target back into {@code <path>} or {@code <path>:<line>}.
         *
         * @return formatted target string
         */
        public String format() {
            return line > 0 ? path + ":" + line : path;
        }
    }

    /**
     * Parses a single {@code <path>[:<line>]} target specification.
     *
     * @param raw target string
     * @return parsed target
     * @throws IllegalArgumentException if {@code raw} is blank or has an invalid line suffix
     */
    public static Target parse(String raw) {
        Objects.requireNonNull(raw, "raw");
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("selection target must not be blank");
        }
        int colon = trimmed.lastIndexOf(':');
        // Avoid splitting a Windows drive prefix like "C:\foo" or "C:/foo"
        if (colon > 1) {
            String suffix = trimmed.substring(colon + 1);
            if (!suffix.isEmpty() && allDigits(suffix)) {
                int line;
                try {
                    line = Integer.parseInt(suffix);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid line number in selection target: " + raw, e);
                }
                if (line <= 0) {
                    throw new IllegalArgumentException("Line number must be positive in selection target: " + raw);
                }
                String pathPart = trimmed.substring(0, colon);
                return new Target(pathPart, line);
            }
        }
        return new Target(trimmed, 0);
    }

    /**
     * Parses comma- or semicolon-separated {@code <path>[:<line>]} targets, ignoring blank entries.
     *
     * @param raw raw target list string
     * @return parsed targets in order
     */
    public static List<Target> parseList(String raw) {
        Objects.requireNonNull(raw, "raw");
        List<Target> targets = new ArrayList<>();
        for (String part : raw.split("[,;]", -1)) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                targets.add(parse(trimmed));
            }
        }
        return List.copyOf(targets);
    }

    /**
     * Returns the feature file path a node id begins with, without its line, scenario, and duplicate suffix.
     *
     * @param node execution node
     * @return normalized feature path
     */
    public static String featurePath(Node node) {
        Objects.requireNonNull(node, "node");
        return InterchangeEvents.featurePath(node.descriptor());
    }

    /**
     * Checks whether {@code node} matches {@code target} (path and optional line).
     *
     * @param node   candidate execution node
     * @param target selection target
     * @return {@code true} if {@code node} matches
     */
    public static boolean matches(Node node, Target target) {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(target, "target");
        if (!matchesPath(node, target.path())) {
            return false;
        }
        if (target.line() <= 0) {
            return true;
        }
        return node.descriptor().location().line() == target.line();
    }

    /**
     * Evaluates {@code targets} against {@code runPlan}, returning the ids of matching nodes.
     *
     * <p>For line-targeted selectors, exact matches on {@code FEATURE}, {@code RULE}, {@code OUTLINE},
     * {@code EXAMPLES}, or {@code SCENARIO} win. If a line points to a {@code STEP} inside a scenario, the owning
     * {@code SCENARIO} id is selected.</p>
     *
     * @param runPlan assembled root {@code RUN} container
     * @param targets non-empty list of parsed targets
     * @return matched node ids
     */
    public static Set<String> matchingIds(Container runPlan, List<Target> targets) {
        Objects.requireNonNull(runPlan, "runPlan");
        Objects.requireNonNull(targets, "targets");
        Set<String> matches = new LinkedHashSet<>();
        for (Target target : targets) {
            collectForTarget(runPlan, target, matches);
        }
        return matches;
    }

    /**
     * Checks whether {@code node}'s path matches a target feature or directory path.
     *
     * @param node       candidate execution node
     * @param targetPath normalized target path (relative resource path, directory, or file path)
     * @return {@code true} if the path matches
     */
    public static boolean matchesPath(Node node, String targetPath) {
        Objects.requireNonNull(node, "node");
        return matchesPath(featurePath(node), node.descriptor().uri(), targetPath);
    }

    /**
     * Checks whether a feature file lies under any of {@code targets}, as its nodes would by
     * {@link #matchesPath(Node, String)}: the files a run of {@code targets} needs built.
     *
     * @param file    candidate feature file
     * @param targets parsed targets
     * @return {@code true} if a target's path matches the file
     */
    public static boolean matchesAny(Launcher.FeatureFile file, List<Target> targets) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(targets, "targets");
        for (Target target : targets) {
            if (matchesPath(file.path(), file.uri(), target.path())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPath(String featurePath, @Nullable URI uri, String targetPath) {
        String normalizedTarget = normalizePath(targetPath);
        if (normalizedTarget.isEmpty()) {
            return false;
        }
        String nodePath = normalizePath(featurePath);
        if (nodePath.equals(normalizedTarget)
                || nodePath.startsWith(normalizedTarget + "/")
                || nodePath.endsWith("/" + normalizedTarget)) {
            return true;
        }
        if (uri != null && "file".equalsIgnoreCase(uri.getScheme())) {
            try {
                Path nodeFile = Path.of(uri).normalize().toAbsolutePath();
                Path targetFile = Path.of(targetPath).normalize().toAbsolutePath();
                if (nodeFile.equals(targetFile) || nodeFile.startsWith(targetFile)) {
                    return true;
                }
                if (Files.exists(nodeFile) && Files.exists(targetFile)) {
                    if (Files.isSameFile(nodeFile, targetFile)
                            || nodeFile.toRealPath().startsWith(targetFile.toRealPath())) {
                        return true;
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Non-path targets or inaccessible paths simply do not match by filesystem path.
            }
        }
        return false;
    }

    private static void collectForTarget(Container runPlan, Target target, Set<String> matches) {
        if (target.line() <= 0) {
            for (Node child : runPlan.children()) {
                if (matchesPath(child, target.path())) {
                    matches.add(child.descriptor().id());
                }
            }
            return;
        }
        Set<String> exact = new LinkedHashSet<>();
        Set<String> viaStep = new LinkedHashSet<>();
        for (Node child : runPlan.children()) {
            if (matchesPath(child, target.path())) {
                collectLineMatches(child, target.line(), null, exact, viaStep);
            }
        }
        if (!exact.isEmpty()) {
            matches.addAll(exact);
        } else {
            matches.addAll(viaStep);
        }
    }

    private static void collectLineMatches(Node node, int line, @Nullable String currentScenarioId,
                                           Set<String> exact, Set<String> viaStep) {
        Descriptor descriptor = node.descriptor();
        Descriptor.Kind kind = descriptor.kind();
        String scenarioId = kind == Descriptor.Kind.SCENARIO ? descriptor.id() : currentScenarioId;
        if (descriptor.location().line() == line) {
            if (kind == Descriptor.Kind.STEP) {
                if (scenarioId != null) {
                    viaStep.add(scenarioId);
                }
            } else {
                exact.add(descriptor.id());
            }
            return;
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                collectLineMatches(child, line, scenarioId, exact, viaStep);
            }
        }
    }

    private static boolean allDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    static String normalizePath(String raw) {
        String path = raw.trim().replace('\\', '/');
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        while (path.endsWith("/") && path.length() > 1) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }
}
