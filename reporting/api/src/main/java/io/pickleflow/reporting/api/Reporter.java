package io.pickleflow.reporting.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.Lifetime;

/**
 * Runtime {@link java.util.ServiceLoader} SPI for pluggable PickleFlow reporters.
 *
 * <p>Implementations should be stateless and expose a public no-argument constructor. {@link #open(Lifetime)} is
 * invoked once per run so concurrent runs remain isolated.</p>
 */
public interface Reporter {

    /**
     * Returns the unique identifier of this reporter (for example {@code console} or {@code junit-xml}).
     *
     * @return reporter identifier
     */
    String id();

    /**
     * Ordering priority when multiple reporters are active (lower runs first).
     *
     * @return reporter order
     */
    default int order() {
        return 0;
    }

    /**
     * Returns whether this reporter should be enabled by default for {@code configuration} when not overridden by
     * centralized {@code pickleflow.reporting.*} flags.
     *
     * @param configuration active run configuration
     * @return {@code true} if enabled
     */
    default boolean enabled(Configuration configuration) {
        return true;
    }

    /**
     * Opens a run-isolated {@link ReportSession} for a single PickleFlow run.
     *
     * @param lifetime active run lifetime (provides {@code Configuration}, {@code Resolver}, and DI beans)
     * @return opened reporting session
     * @throws Exception if opening the session fails
     */
    ReportSession open(Lifetime lifetime) throws Exception;
}
