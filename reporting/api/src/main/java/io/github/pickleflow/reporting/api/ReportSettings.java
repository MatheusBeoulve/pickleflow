package io.github.pickleflow.reporting.api;

import java.util.List;
import java.util.Optional;

/**
 * A run's settings, as its host has them, for its reporters.
 *
 * @since 0.1.0
 */
public interface ReportSettings {

    /**
     * @param key a setting, such as {@code pickleflow.reporting.output-dir}
     * @return its value, as it was set
     */
    Optional<String> get(String key);

    /**
     * @param key a setting holding several values
     * @return its values, in order; empty when it is not set
     */
    List<String> list(String key);
}
