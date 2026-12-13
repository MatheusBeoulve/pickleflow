package io.pickleflow.starter.springboot;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.spring.SpringConfiguration;
import io.pickleflow.injection.spring.SpringObjectContainer;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.Banner;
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
 * {@code pickleflow.properties}, or {@code junit-platform.properties}, and invokes any
 * {@link ServiceLoader}-discovered {@link SpringApplicationCustomizer}s before starting the context.</p>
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
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");

        Map<String, Object> fileDefaults = new LinkedHashMap<>();
        loadClasspathProperties(loader, "junit-platform.properties", fileDefaults);
        loadClasspathProperties(loader, "pickleflow.properties", fileDefaults);

        Map<String, Object> overrideMap = new LinkedHashMap<>(overrides);
        Class<?>[] sources = resolveSources(loader, overrideMap, fileDefaults);
        WebApplicationType webType = resolveWebType(overrideMap, fileDefaults);
        String[] profiles = resolveProfiles(overrideMap, fileDefaults);

        SpringApplicationBuilder builder = new SpringApplicationBuilder(sources)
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
        ConfigurableApplicationContext context = builder.run();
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

    private static Class<?>[] resolveSources(ClassLoader loader, Map<String, Object> overrides,
                                             Map<String, Object> defaults) {
        String raw = setting(CLASSES_KEY, overrides, defaults);
        if (raw == null || raw.isBlank()) {
            LOG.log(System.Logger.Level.WARNING,
                    "No Spring configuration classes specified via '" + CLASSES_KEY
                            + "'; booting empty Spring Boot application context");
            return new Class<?>[] {EmptySpringConfiguration.class};
        }
        List<Class<?>> classes = new ArrayList<>();
        for (String token : raw.split(",", -1)) {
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
        if (classes.isEmpty()) {
            LOG.log(System.Logger.Level.WARNING,
                    "No non-blank Spring configuration classes specified via '" + CLASSES_KEY
                            + "'; booting empty Spring Boot application context");
            return new Class<?>[] {EmptySpringConfiguration.class};
        }
        return classes.toArray(new Class<?>[0]);
    }

    private static WebApplicationType resolveWebType(Map<String, Object> overrides, Map<String, Object> defaults) {
        String raw = setting(WEB_TYPE_KEY, overrides, defaults);
        if (raw == null || raw.isBlank()) {
            return WebApplicationType.NONE;
        }
        return WebApplicationType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static String[] resolveProfiles(Map<String, Object> overrides, Map<String, Object> defaults) {
        String raw = setting(PROFILES_KEY, overrides, defaults);
        if (raw == null || raw.isBlank()) {
            return new String[0];
        }
        List<String> profiles = new ArrayList<>();
        for (String token : raw.split(",", -1)) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                profiles.add(trimmed);
            }
        }
        return profiles.toArray(new String[0]);
    }

    private static @Nullable String setting(String key, Map<String, Object> overrides, Map<String, Object> defaults) {
        Object override = overrides.get(key);
        if (override != null) {
            return override.toString();
        }
        String sys = System.getProperty(key);
        if (sys != null) {
            return sys;
        }
        Object fallback = defaults.get(key);
        return fallback != null ? fallback.toString() : null;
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
