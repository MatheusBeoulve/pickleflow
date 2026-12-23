package io.github.pickleflow.gherkin.model.step;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Which feature files a definition limited to some directories applies to, as a vocabulary or its bindings name them:
 * the directories, each relative to a features root, whose feature files alone it applies to, such as {@code shop} or
 * {@code shop/card}; none for every feature file.
 *
 * <p>A reader seldom knows the features root, so a directory holds a feature file when it ends the file's directory:
 * {@code shop} holds {@code src/test/resources/shop/cart.feature}. The root itself, written {@code ""}, cannot be told
 * apart from any other directory, so it holds every feature file, as does any definition when the file's directory is
 * not known.</p>
 *
 * @since 0.1.0
 */
public final class FeatureDirectories {

    private FeatureDirectories() {}

    /**
     * @param directories the directories a definition is limited to; empty when it is not
     * @param directory   a feature file's directory, {@code /}-separated, relative to any root; {@code null} when not
     *                    known
     * @return whether the definition applies to the file: it is not limited, the file's place is not known, one of the
     *         directories is the root, or {@linkplain #places one of them ends} the file's directory
     */
    public static boolean holds(List<String> directories, @Nullable String directory) {
        return directories.isEmpty() || directory == null || directories.contains("")
                || places(directories, directory);
    }

    /**
     * @param directories the directories a definition is limited to
     * @param directory   a feature file's directory, {@code /}-separated, relative to any root
     * @return whether one of the directories, the root aside, ends {@code directory}: the file is known to be in it
     */
    public static boolean places(List<String> directories, String directory) {
        for (String name : directories) {
            if (!name.isEmpty() && (directory.equals(name) || directory.endsWith("/" + name))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param path a feature file's path, {@code /}-separated
     * @return its directory: what precedes its last {@code /}, or {@code ""} when there is none
     */
    public static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /**
     * @param directories directories as written
     * @return them, each {@code /}-separated with no leading or trailing {@code /}, once each
     * @throws IllegalArgumentException if one is blank but not empty, or breaks a line
     */
    public static List<String> normalize(List<String> directories) {
        return directories.stream().map(FeatureDirectories::normalize).distinct().toList();
    }

    private static String normalize(String directory) {
        if (directory.indexOf('\n') >= 0 || directory.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("a feature directory cannot break a line");
        }
        String normalized = directory.replace('\\', '/');
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isBlank() && !normalized.isEmpty()) {
            throw new IllegalArgumentException("a feature directory cannot be blank");
        }
        return normalized;
    }
}
