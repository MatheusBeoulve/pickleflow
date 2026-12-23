package io.github.pickleflow.starter.springboot;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.spring.SpringConfiguration;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.runner.core.RunnerConfigurations;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.DefaultResourceLoader;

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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.ServiceLoader;

/**
 * {@link Configuration} backed by a bootstrapped Spring Boot {@link ConfigurableApplicationContext}.
 *
 * <p>Reads {@value #CLASSES_KEY} (comma-separated Spring Boot / {@code @Configuration} class names),
 * {@value #PROFILES_KEY}, and {@value #WEB_TYPE_KEY} ({@code NONE} by default) from overrides, system properties,
 * environment variables, {@code pickleflow.properties}, or profile-specific {@code pickleflow-<profile>.properties},
 * and invokes any {@link ServiceLoader}-discovered {@link SpringApplicationCustomizer}s before starting the
 * context.</p>
 */
public final class SpringBootConfiguration implements Configuration, AutoCloseable {

    private static final System.Logger LOG = System.getLogger(SpringBootConfiguration.class.getName());

    /** Configuration key listing comma-separated Spring Boot source classes to run. */
    public static final String CLASSES_KEY = "pickleflow.spring.classes";
    /** Configuration key listing comma-separated Spring active profiles. */
    public static final String PROFILES_KEY = "pickleflow.spring.profiles";
    /** Configuration key selecting Spring Boot's {@link WebApplicationType} ({@code NONE} by default). */
    public static final String WEB_TYPE_KEY = "pickleflow.spring.web-application-type";

    private final ConfigurableApplicationContext context;
    private final SpringConfiguration delegate;

    private SpringBootConfiguration(ConfigurableApplicationContext context) {
        this.context = Objects.requireNonNull(context, "context");
        this.delegate = SpringConfiguration.of(context.getEnvironment());
    }

    /**
     * Bootstraps a Spring Boot {@link ConfigurableApplicationContext} using {@code loader} and {@code overrides}.
     *
     * @param loader    class loader for resource and class resolution
     * @param overrides highest-precedence configuration properties
     * @return bootstrapped Spring Boot configuration
     */
    public static SpringBootConfiguration bootstrap(ClassLoader loader, Map<String, String> overrides) {
        return bootstrap(loader, overrides, new Class<?>[0]);
    }

    /**
     * Bootstraps a Spring Boot {@link ConfigurableApplicationContext} using explicit {@code sources}, {@code loader},
     * and {@code overrides}. When {@code sources} is empty, falls back to {@value #CLASSES_KEY} and any sources added
     * by {@link SpringApplicationCustomizer}s before warning and booting an empty context.
     *
     * @param loader    class loader for resource and class resolution
     * @param overrides highest-precedence configuration properties
     * @param sources   programmatic Spring Boot / {@code @Configuration} source classes
     * @return bootstrapped Spring Boot configuration
     */
    public static SpringBootConfiguration bootstrap(ClassLoader loader, Map<String, String> overrides,
                                                    Class<?>... sources) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        Objects.requireNonNull(sources, "sources");

        Map<String, Object> fileDefaults = new LinkedHashMap<>();
        loadClasspathProperties(loader, RunnerConfigurations.PICKLEFLOW_PROPERTIES, fileDefaults);

        Configuration bootstrapConfig = RunnerConfigurations.defaults(loader, overrides);
        Map<String, Object> overrideMap = new LinkedHashMap<>(overrides);
        Class<?>[] initialSources = sources.length > 0
                ? sources.clone()
                : resolveConfiguredSources(loader, bootstrapConfig);
        WebApplicationType webType = resolveWebType(bootstrapConfig);
        String[] profiles = resolveProfiles(bootstrapConfig);

        SpringApplicationBuilder builder = new SpringApplicationBuilder(initialSources)
                .resourceLoader(new DefaultResourceLoader(loader))
                .web(webType)
                .bannerMode(Banner.Mode.OFF)
                .initializers(ctx -> {
                    SpringObjectContainer.registerScopes(ctx.getBeanFactory());
                    ConfigurableEnvironment env = ctx.getEnvironment();
                    if (!fileDefaults.isEmpty()) {
                        env.getPropertySources().addLast(new MapPropertySource("pickleflow-defaults", fileDefaults));
                    }
                    if (!overrideMap.isEmpty()) {
                        env.getPropertySources().addFirst(new MapPropertySource("pickleflow-overrides", overrideMap));
                    }
                });
        if (profiles.length > 0) {
            builder.profiles(profiles);
        }
        Map<String, String> immutableOverrides = Map.copyOf(overrides);
        ServiceLoader.load(SpringApplicationCustomizer.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .sorted(Comparator.comparingInt(SpringApplicationCustomizer::order))
                .forEach(customizer -> customizer.customize(builder, loader, immutableOverrides));
        SpringApplication application = builder.build();
        if (application.getAllSources().isEmpty()) {
            LOG.log(System.Logger.Level.WARNING,
                    "No Spring configuration classes specified programmatically or via '" + CLASSES_KEY
                            + "'; booting empty Spring Boot application context");
            application.addPrimarySources(List.of(EmptySpringConfiguration.class));
        }
        ConfigurableApplicationContext context = application.run();
        return new SpringBootConfiguration(context);
    }

    @Override
    public void close() {
        if (context.isActive()) {
            context.close();
        }
    }

    /**
     * Returns the bootstrapped Spring {@link ConfigurableApplicationContext}.
     *
     * @return active application context
     */
    public ConfigurableApplicationContext context() {
        return context;
    }

    /**
     * Looks up a Spring bean by {@code name} when present in the application context.
     *
     * @param name bean name
     * @return bean instance if present
     */
    public Optional<Object> findBean(String name) {
        Objects.requireNonNull(name, "name");
        if (!context.containsBean(name)) {
            return Optional.empty();
        }
        return Optional.of(context.getBean(name));
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        return delegate.get(key, clazz);
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        return delegate.getList(key, elementType);
    }

    private static Class<?>[] resolveConfiguredSources(ClassLoader loader, Configuration bootstrapConfig) {
        Optional<String> raw = bootstrapConfig.get(CLASSES_KEY, String.class);
        if (raw.isEmpty() || raw.get().isBlank()) {
            return new Class<?>[0];
        }
        List<Class<?>> classes = new ArrayList<>();
        for (String token : raw.get().split(",", -1)) {
            String name = token.trim();
            if (!name.isEmpty()) {
                try {
                    classes.add(Class.forName(name, true, loader));
                } catch (ClassNotFoundException e) {
                    throw new IllegalArgumentException(
                            "Cannot load Spring class '" + name + "' declared in " + CLASSES_KEY, e);
                }
            }
        }
        return classes.toArray(new Class<?>[0]);
    }

    private static WebApplicationType resolveWebType(Configuration bootstrapConfig) {
        Optional<String> raw = bootstrapConfig.get(WEB_TYPE_KEY, String.class);
        if (raw.isEmpty() || raw.get().isBlank()) {
            return WebApplicationType.NONE;
        }
        return WebApplicationType.valueOf(raw.get().trim().toUpperCase(Locale.ROOT));
    }

    private static String[] resolveProfiles(Configuration bootstrapConfig) {
        Optional<String> raw = bootstrapConfig.get(PROFILES_KEY, String.class);
        if (raw.isEmpty() || raw.get().isBlank()) {
            return new String[0];
        }
        List<String> profiles = new ArrayList<>();
        for (String token : raw.get().split(",", -1)) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                profiles.add(trimmed);
            }
        }
        return profiles.toArray(new String[0]);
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

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class EmptySpringConfiguration {}
}
