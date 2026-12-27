package io.github.pickleflow.config.micronaut;

import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.convert.ConversionError;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.convert.exceptions.ConversionErrorException;
import io.micronaut.core.type.Argument;
import io.micronaut.core.value.PropertyResolver;
import io.github.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} backed by a Micronaut {@link PropertyResolver} (including
 * {@code io.micronaut.context.env.Environment}).
 */
public final class MicronautConfiguration implements Configuration {

    private final PropertyResolver resolver;
    private final ConversionService conversionService;

    private MicronautConfiguration(PropertyResolver resolver, ConversionService conversionService) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.conversionService = Objects.requireNonNull(conversionService, "conversionService");
    }

    /**
     * Wraps a Micronaut {@link PropertyResolver} using {@link ConversionService#SHARED}.
     *
     * @param resolver Micronaut property resolver or environment
     * @return configuration backed by {@code resolver}
     */
    public static MicronautConfiguration of(PropertyResolver resolver) {
        return new MicronautConfiguration(resolver, ConversionService.SHARED);
    }

    /**
     * Wraps a Micronaut {@link PropertyResolver} using a specific {@link ConversionService}.
     *
     * @param resolver          Micronaut property resolver or environment
     * @param conversionService conversion service used for typed value conversion
     * @return configuration backed by {@code resolver}
     */
    public static MicronautConfiguration of(PropertyResolver resolver, ConversionService conversionService) {
        return new MicronautConfiguration(resolver, conversionService);
    }

    /**
     * Returns the backing Micronaut {@link PropertyResolver}.
     *
     * @return backing property resolver
     */
    public PropertyResolver unwrap() {
        return resolver;
    }

    /**
     * {@inheritDoc}
     *
     * <p>An empty value is no value. Text is trimmed before it is converted to anything but a {@link String}; a
     * {@link Boolean} is read from {@code true}, {@code yes}, {@code on}, {@code 1} and their opposites only, and a
     * {@link Duration} in ISO-8601 as well as in Micronaut's forms. A value Micronaut converts to nothing fails.</p>
     */
    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        Optional<Object> raw = resolver.getProperty(key, Object.class);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        Object value = raw.get();
        if (value instanceof String text) {
            return text.isEmpty() ? Optional.empty() : Optional.of(convertText(key, text, clazz));
        }
        if (clazz.isInstance(value)) {
            return Optional.of(clazz.cast(value));
        }
        ArgumentConversionContext<T> context = ConversionContext.of(Argument.of(clazz));
        Optional<T> converted = conversionService.convert(value, context);
        if (converted.isPresent()) {
            return converted;
        }
        throw conversionFailure(key, clazz, context.getLastError().orElse(null));
    }

    private static boolean parseBoolean(String key, String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> throw new ClassCastException(
                    "Cannot convert configuration key '" + key + "' to java.lang.Boolean: '" + text + "'");
        };
    }

    /** Converts text, resolved already: what Micronaut converts, and the forms every configuration reads. */
    private <T> T convertText(String key, String text, Class<T> type) {
        if (type == String.class) {
            return type.cast(text);
        }
        String trimmed = text.trim();
        if (type == Boolean.class) {
            return type.cast(parseBoolean(key, trimmed));
        }
        if (type == Duration.class && (trimmed.startsWith("P") || trimmed.startsWith("-P"))) {
            try {
                return type.cast(Duration.parse(trimmed));
            } catch (DateTimeParseException e) {
                ClassCastException failure = new ClassCastException(
                        "Cannot convert configuration key '" + key + "' to java.time.Duration: " + e.getMessage());
                failure.initCause(e);
                throw failure;
            }
        }
        ArgumentConversionContext<T> context = ConversionContext.of(Argument.of(type));
        Optional<T> converted = conversionService.convert(trimmed, context);
        if (converted.isEmpty()) {
            throw conversionFailure(key, type, context.getLastError().orElse(null));
        }
        return converted.get();
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        if (!resolver.containsProperty(key) && !resolver.containsProperties(key)) {
            return List.of();
        }
        Optional<Object> raw = resolver.getProperty(key, Object.class);
        if (raw.isPresent() && raw.get() instanceof String text) {
            return convertCommaSeparated(key, text, elementType);
        }
        if (raw.isPresent() && raw.get() instanceof List<?> rawList) {
            return convertList(key, rawList, elementType);
        }
        ArgumentConversionContext<List<T>> context = ConversionContext.of(Argument.listOf(elementType));
        Optional<List<T>> converted = resolver.getProperty(key, context);
        if (converted.isPresent()) {
            return copyNonNullElements(key, elementType, converted.get());
        }
        Optional<ConversionError> error = context.getLastError();
        if (error.isPresent()) {
            throw conversionFailure(key, List.class, error.get());
        }
        return List.of();
    }

    private <T> List<T> convertList(String key, List<? extends @Nullable Object> rawList, Class<T> elementType) {
        List<T> result = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (item == null) {
                throw new ClassCastException("Configuration key '" + key + "' contains a null element");
            }
            if (elementType.isInstance(item)) {
                result.add(elementType.cast(item));
            } else {
                ArgumentConversionContext<T> context = ConversionContext.of(Argument.of(elementType));
                Optional<T> converted = conversionService.convert(item, context);
                if (converted.isEmpty()) {
                    throw conversionFailure(key, elementType, context.getLastError().orElse(null));
                }
                result.add(converted.get());
            }
        }
        return List.copyOf(result);
    }

    private static <T> List<T> copyNonNullElements(String key, Class<T> elementType,
                                                   List<? extends @Nullable Object> list) {
        List<T> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item == null) {
                throw new ClassCastException("Configuration key '" + key + "' contains a null element");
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

    private static ClassCastException conversionFailure(String key, Class<?> targetType,
                                                        @Nullable ConversionError error) {
        String message = error != null && error.getCause().getMessage() != null
                ? error.getCause().getMessage()
                : (error != null ? error.getCause().getClass().getSimpleName() : "conversion returned empty");
        ClassCastException failure = new ClassCastException(
                "Cannot convert configuration key '" + key + "' to " + targetType.getName() + ": " + message);
        if (error != null) {
            failure.initCause(new ConversionErrorException(Argument.of(targetType), error));
        }
        return failure;
    }
}
