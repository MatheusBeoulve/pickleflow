package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

/**
 * How a step's table becomes the argument its step method takes.
 *
 * @param <C>              what stands for a class
 * @param <M>              what stands for a method
 * @param transpose        whether the table is transposed first
 * @param converter        the table converter converting it, or {@code null}
 * @param defaultConverter the default converter converting it when no table converter does, or {@code null}
 * @param adapter          the dialect adapter making the method's table type, or {@code null}
 * @since 0.1.0
 */
public record TableConversion<C, M>(boolean transpose, @Nullable Converter<C, M> converter,
                                    @Nullable Converter<C, M> defaultConverter, @Nullable TypeAdapter adapter) {}
