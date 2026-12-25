package io.github.pickleflow.config.spring;

import io.github.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.ConversionException;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;

import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} backed by a Spring {@link Environment}.
 */
public final class SpringConfiguration implements Configuration {

    private final Environment environment;
    private final ConversionService conversionService;

    private SpringConfiguration(Environment environment) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.conversionService = environment instanceof ConfigurableEnvironment configurable
                ? configurable.getConversionService()
                : DefaultConversionService.getSharedInstance();
    }

    /**
     * Wraps a Spring {@link Environment} as a {@link Configuration}.
     *
     * @param environment Spring environment
     * @return configuration backed by {@code environment}
     */
    public static SpringConfiguration of(Environment environment) {
        return new SpringConfiguration(environment);
    }

    /**
     * Returns the backing Spring {@link Environment}.
     *
     * @return backing environment
     */
    public Environment unwrap() {
        return environment;
    }

    /**
     * {@inheritDoc}
     *
     * <p>An empty value is no value. Text Spring has no converter for is still read as a {@link Duration} in
     * ISO-8601 and as a {@link Path}.</p>
     */
    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        if (!environment.containsProperty(key)) {
            return Optional.empty();
        }
        Object raw;
        try {
            raw = environment.getProperty(key, Object.class);
        } catch (ConversionException | IllegalArgumentException e) {
            throw conversionFailure(key, clazz, e);
        }
        if (raw instanceof String text) {
            return text.isEmpty() ? Optional.empty() : Optional.of(convertText(key, text, clazz));
        }
        try {
            return Optional.ofNullable(environment.getProperty(key, clazz));
        } catch (ConversionException | IllegalArgumentException e) {
            throw conversionFailure(key, clazz, e);
        }
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        if (!environment.containsProperty(key)) {
            return List.of();
        }
        Object raw;
        try {
            raw = environment.getProperty(key, Object.class);
        } catch (ConversionException | IllegalArgumentException e) {
            throw conversionFailure(key, elementType, e);
        }
        if (raw == null) {
            return List.of();
        }
        try {
            if (raw instanceof String text) {
                return convertCommaSeparated(key, text, elementType);
            }
            TypeDescriptor sourceType = TypeDescriptor.forObject(raw);
            TypeDescriptor targetType = TypeDescriptor.collection(List.class, TypeDescriptor.valueOf(elementType));
            Object converted = conversionService.convert(raw, sourceType, targetType);
            if (!(converted instanceof List<?> list)) {
                throw new ClassCastException("Cannot convert configuration key '" + key + "' to List<"
                        + elementType.getName() + ">");
            }
            return copyNonNullElements(key, elementType, list);
        } catch (ConversionException | IllegalArgumentException e) {
            throw conversionFailure(key, elementType, e);
        }
    }

    private static <T> List<T> copyNonNullElements(String key, Class<T> elementType,
                                                   List<? extends @Nullable Object> list) {
        List<T> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item == null) {
                throw new ClassCastException(
                        "Configuration key '" + key + "' contains a null element");
            }
            result.add(elementType.cast(item));
        }
        return List.copyOf(result);
    }

    private <T> List<T> convertCommaSeparated(String key, String text, Class<T> elementType) {
        if (text.trim().isEmpty()) {
            return List.of();
        }
        String[] parts = text.split(",", -1);
        List<T> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            result.add(convertText(key, trimmed, elementType));
        }
        return List.copyOf(result);
    }

    /** Converts text, resolved already: what Spring converts, and the forms every configuration reads. */
    private <T> T convertText(String key, String text, Class<T> type) {
        if (type == String.class) {
            return type.cast(text);
        }
        try {
            if (!conversionService.canConvert(String.class, type)) {
                if (type == Duration.class) {
                    return type.cast(Duration.parse(text.trim()));
                }
                if (type == Path.class) {
                    return type.cast(Path.of(text.trim()));
                }
            }
            T converted = conversionService.convert(text, type);
            if (converted == null) {
                throw new ClassCastException("Cannot convert configuration key '" + key + "' to " + type.getName()
                        + ": '" + text + "' converts to nothing");
            }
            return converted;
        } catch (ConversionException | IllegalArgumentException | DateTimeParseException e) {
            throw conversionFailure(key, type, e);
        }
    }

    private static ClassCastException conversionFailure(String key, Class<?> targetType, Throwable cause) {
        ClassCastException failure = new ClassCastException(
                "Cannot convert configuration key '" + key + "' to " + targetType.getName() + ": " + cause.getMessage());
        failure.initCause(cause);
        return failure;
    }
}
