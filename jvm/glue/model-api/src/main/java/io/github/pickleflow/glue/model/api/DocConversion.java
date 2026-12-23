package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * How a step's DocString becomes the argument its step method takes.
 *
 * @param <C>              what stands for a class
 * @param <M>              what stands for a method
 * @param asIs             whether the method takes the DocString as it is
 * @param converters       the DocString converters converting it, by content type
 * @param defaultConverter the default converter converting it when none of them does, or {@code null}
 * @param adapter          the dialect adapter making the method's DocString type, or {@code null}
 * @since 0.1.0
 */
public record DocConversion<C, M>(boolean asIs, List<Converter<C, M>> converters,
                                  @Nullable Converter<C, M> defaultConverter, @Nullable TypeAdapter adapter) {

    /**
     * @throws NullPointerException if {@code converters} or one of them is {@code null}
     */
    public DocConversion {
        converters = List.copyOf(converters);
    }
}
