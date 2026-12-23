package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Which features and which glue a piece of glue reaches: its visibility, with where it is declared.
 *
 * @param visibility  the visibility in effect
 * @param packageName the package of the class declaring it, empty for the default package
 * @param module      the build module it is compiled in, as the host names modules; {@code null} for a library's
 * @since 0.1.0
 */
public record Reach(Visibility visibility, String packageName, @Nullable String module) {

    /**
     * @throws NullPointerException if {@code visibility} or {@code packageName} is {@code null}
     */
    public Reach {
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(packageName, "packageName");
    }
}
