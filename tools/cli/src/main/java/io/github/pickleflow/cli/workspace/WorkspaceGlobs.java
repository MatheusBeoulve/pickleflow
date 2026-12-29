package io.github.pickleflow.cli.workspace;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The globs {@code pickleflow.json} names workspace files with, matched against paths relative to the workspace. */
final class WorkspaceGlobs {

    private WorkspaceGlobs() {}

    /**
     * Compiles a {@link PathMatcher} list where {@code ** /} matches zero or more directories.
     */
    static List<PathMatcher> compileGlobs(List<String> patterns) {
        Set<String> expanded = new LinkedHashSet<>();
        for (String pattern : patterns) {
            String normalized = pattern.replace('\\', '/').trim();
            if (normalized.isEmpty()) {
                continue;
            }
            expandGlob(normalized, expanded);
        }
        List<PathMatcher> matchers = new ArrayList<>(expanded.size());
        for (String glob : expanded) {
            matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        }
        return List.copyOf(matchers);
    }

    private static void expandGlob(String pattern, Set<String> sink) {
        if (!sink.add(pattern)) {
            return;
        }
        if (pattern.startsWith("**/")) {
            expandGlob(pattern.substring(3), sink);
        }
        int idx = pattern.indexOf("/**/");
        while (idx >= 0) {
            String collapsed = pattern.substring(0, idx) + "/" + pattern.substring(idx + 4);
            expandGlob(collapsed, sink);
            idx = pattern.indexOf("/**/", idx + 1);
        }
    }

    static boolean matchesAnyGlob(List<PathMatcher> matchers, String relativeSlashPath) {
        if (matchers.isEmpty()) {
            return false;
        }
        Path candidate = Path.of(relativeSlashPath);
        for (PathMatcher matcher : matchers) {
            if (matcher.matches(candidate)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a configured entry is a glob rather than a path. */
    static boolean isGlob(String text) {
        return text.indexOf('*') >= 0 || text.indexOf('?') >= 0
                || text.indexOf('{') >= 0 || text.indexOf('[') >= 0;
    }
}
