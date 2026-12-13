package io.pickleflow.reporting.console;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.reporting.api.ReporterFactory;

import java.util.Objects;
import java.util.Optional;

/**
 * {@link ReporterFactory} for {@link ConsoleReporter}, enabled by default unless
 * {@code pickleflow.reporting.console.enabled=false}.
 */
@ServiceProvider(ReporterFactory.class)
public final class ConsoleReporterFactory implements ReporterFactory {

    /** Configuration property controlling whether the console reporter is active. */
    public static final String ENABLED_KEY = "pickleflow.reporting.console.enabled";

    /** Creates a new console reporter factory for {@link java.util.ServiceLoader}. */
    public ConsoleReporterFactory() {}

    @Override
    public String id() {
        return "console";
    }

    @Override
    public Optional<EventListener> create(Configuration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        boolean enabled = configuration.get(ENABLED_KEY, Boolean.class).orElse(true);
        return enabled ? Optional.of(new ConsoleReporter()) : Optional.empty();
    }
}
