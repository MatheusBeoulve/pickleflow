package io.pickleflow.reporting.junitxml;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.reporting.api.ReporterFactory;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link ReporterFactory} for {@link JUnitXmlReporter}.
 *
 * <p>Enabled when {@code pickleflow.reporting.junit-xml.enabled=true} or when
 * {@code pickleflow.reporting.junit-xml.output-dir} is configured (unless explicitly disabled).</p>
 */
@ServiceProvider(ReporterFactory.class)
public final class JUnitXmlReporterFactory implements ReporterFactory {

    /** Configuration key enabling or disabling JUnit XML output. */
    public static final String ENABLED_KEY = "pickleflow.reporting.junit-xml.enabled";
    /** Configuration key selecting the JUnit XML output directory. */
    public static final String OUTPUT_DIR_KEY = "pickleflow.reporting.junit-xml.output-dir";
    /** Default directory for JUnit XML reports. */
    public static final String DEFAULT_OUTPUT_DIR = "build/test-results/pickleflow";

    /** Creates a new JUnit XML reporter factory for {@link java.util.ServiceLoader}. */
    public JUnitXmlReporterFactory() {}

    @Override
    public String id() {
        return "junit-xml";
    }

    @Override
    public Optional<EventListener> create(Configuration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        Optional<Boolean> explicitEnabled = configuration.get(ENABLED_KEY, Boolean.class);
        Optional<String> configuredDir = configuration.get(OUTPUT_DIR_KEY, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty());
        boolean enabled = explicitEnabled.orElse(configuredDir.isPresent());
        if (!enabled) {
            return Optional.empty();
        }
        Path outputDir = Path.of(configuredDir.orElse(DEFAULT_OUTPUT_DIR));
        return Optional.of(new JUnitXmlReporter(outputDir));
    }
}
