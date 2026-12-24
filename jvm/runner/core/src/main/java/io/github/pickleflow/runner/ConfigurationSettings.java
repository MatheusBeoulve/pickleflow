package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.reporting.api.ReportSettings;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A JVM run's {@link Configuration}, as its reporters read their settings.
 *
 * @param configuration the run's configuration
 */
record ConfigurationSettings(Configuration configuration) implements ReportSettings {

    ConfigurationSettings {
        Objects.requireNonNull(configuration, "configuration");
    }

    @Override
    public Optional<String> get(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), String.class);
    }

    @Override
    public List<String> list(String key) {
        return configuration.getList(Objects.requireNonNull(key, "key"), String.class);
    }
}
