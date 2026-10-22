package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Thread-scoped host override for {@link Configuration} (used by integrations such as JUnit Platform's
 * {@code ConfigurationParameters} during {@code @ExecutableSpecification} discovery).
 */
public final class PlatformConfigurationContext {

    private static final ThreadLocal<@Nullable Configuration> OVERRIDE = new ThreadLocal<>();

    private PlatformConfigurationContext() {}

    /**
     * Executes {@code action} with {@code override} active as the highest-precedence configuration layer on the
     * current thread, restoring any previous override afterward.
     *
     * @param override configuration override for the scope of {@code action}
     * @param action   callback invoked under the override
     * @param <T>      return type
     * @return action result
     */
    public static <T> T withOverride(Configuration override, Supplier<T> action) {
        Objects.requireNonNull(override, "override");
        Objects.requireNonNull(action, "action");
        @Nullable Configuration previous = OVERRIDE.get();
        OVERRIDE.set(override);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                OVERRIDE.remove();
            } else {
                OVERRIDE.set(previous);
            }
        }
    }

    /**
     * @return active thread-scoped override, or {@code null} if none is set
     */
    public static @Nullable Configuration currentOverride() {
        return OVERRIDE.get();
    }
}
