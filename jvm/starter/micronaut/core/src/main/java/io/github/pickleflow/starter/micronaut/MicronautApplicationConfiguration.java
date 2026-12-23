package io.github.pickleflow.starter.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.env.PropertySource;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.micronaut.MicronautConfiguration;
import io.github.pickleflow.runner.core.RunnerConfigurations;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.ServiceLoader;

/**
 * {@link Configuration} backed by a started Micronaut {@link ApplicationContext}.
 *
 * <p>Reads {@value #ENVIRONMENTS_KEY} (comma-separated Micronaut environment names) and
 * {@value #DEDUCE_ENVIRONMENT_KEY} ({@code false} by default) from overrides, system properties, environment variables,
 * or {@code pickleflow.properties}, and invokes any {@link ServiceLoader}-discovered
 * {@link ApplicationContextBuilderCustomizer}s before starting the context.</p>
 */
public final class MicronautApplicationConfiguration implements Configuration, AutoCloseable {

    /** Configuration key listing comma-separated Micronaut environment names. */
    public static final String ENVIRONMENTS_KEY = "pickleflow.micronaut.environments";
    /** Configuration key controlling whether Micronaut deduces environments ({@code false} by default). */
    public static final String DEDUCE_ENVIRONMENT_KEY = "pickleflow.micronaut.deduce-environment";

    private final ApplicationContext context;
    private final MicronautConfiguration delegate;

    private MicronautApplicationConfiguration(ApplicationContext context) {
        this.context = Objects.requireNonNull(context, "context");
        this.delegate = MicronautConfiguration.of(context.getEnvironment());
    }

    /**
     * Starts a Micronaut {@link ApplicationContext} using {@code loader} and {@code overrides}.
     *
     * @param loader    class loader for resource and customizer discovery
     * @param overrides highest-precedence configuration properties
     * @return started Micronaut configuration
     */
    public static MicronautApplicationConfiguration bootstrap(ClassLoader loader, Map<String, String> overrides) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");

        Map<String, Object> fileDefaults = new LinkedHashMap<>();
        loadClasspathProperties(loader, RunnerConfigurations.PICKLEFLOW_PROPERTIES, fileDefaults);

        Configuration bootstrapConfig = RunnerConfigurations.defaults(loader, overrides);
        String[] environments = resolveEnvironments(bootstrapConfig);
        boolean deduceEnvironment = bootstrapConfig.get(DEDUCE_ENVIRONMENT_KEY, Boolean.class).orElse(false);

        ApplicationContextBuilder builder = ApplicationContext.builder()
                .classLoader(loader)
                .deduceEnvironment(deduceEnvironment);
        if (environments.length > 0) {
            builder.environments(environments);
        }
        if (!fileDefaults.isEmpty()) {
            builder.propertySources(PropertySource.of("pickleflow-defaults", fileDefaults, -100));
        }
        if (!overrides.isEmpty()) {
            Map<String, Object> overrideMap = new LinkedHashMap<>(overrides);
            builder.propertySources(PropertySource.of("pickleflow-overrides", overrideMap, Integer.MAX_VALUE));
        }

        Map<String, String> immutableOverrides = Map.copyOf(overrides);
        ServiceLoader.load(ApplicationContextBuilderCustomizer.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .sorted(Comparator.comparingInt(ApplicationContextBuilderCustomizer::order))
                .forEach(customizer -> customizer.customize(builder, loader, immutableOverrides));

        ApplicationContext context = builder.start();
        MicronautApplicationConfiguration configuration = new MicronautApplicationConfiguration(context);
        context.registerSingleton(Configuration.class, configuration);
        return configuration;
    }

    @Override
    public void close() {
        if (context.isRunning()) {
            context.close();
        }
    }

    /**
     * Returns the started Micronaut {@link ApplicationContext}.
     *
     * @return running application context
     */
    public ApplicationContext context() {
        return context;
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        return delegate.get(key, clazz);
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        return delegate.getList(key, elementType);
    }

    private static String[] resolveEnvironments(Configuration bootstrapConfig) {
        Optional<String> raw = bootstrapConfig.get(ENVIRONMENTS_KEY, String.class);
        if (raw.isEmpty() || raw.get().isBlank()) {
            return new String[0];
        }
        List<String> environments = new ArrayList<>();
        for (String token : raw.get().split(",", -1)) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                environments.add(trimmed);
            }
        }
        return environments.toArray(new String[0]);
    }

    private static void loadClasspathProperties(ClassLoader loader, String resource, Map<String, Object> target) {
        try {
            Enumeration<URL> urls = loader.getResources(resource);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                Properties props = new Properties();
                try (InputStream in = url.openStream();
                     InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    props.load(reader);
                }
                for (String key : props.stringPropertyNames()) {
                    target.put(key, props.getProperty(key));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed loading classpath properties '" + resource + "'", e);
        }
    }
}
