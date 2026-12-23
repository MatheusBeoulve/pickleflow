package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * How a step capture becomes the argument its step method takes.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @since 0.1.0
 */
public sealed interface Conversion<C, M> {

    /**
     * As it is: the method takes the captured {@code String}.
     *
     * @param <C> what stands for a class
     * @param <M> what stands for a method
     */
    record Raw<C, M>() implements Conversion<C, M> {}

    /**
     * Parsed by a JDK method, such as {@code Integer.parseInt}.
     *
     * @param <C>  what stands for a class
     * @param <M>  what stands for a method
     * @param call the parsing call, a static method of a {@code java.lang} or {@code java.math} type such as
     *             {@code Integer.parseInt}, or a constructor such as {@code new java.math.BigDecimal}
     */
    record Parsed<C, M>(String call) implements Conversion<C, M> {

        /**
         * @throws NullPointerException if {@code call} is {@code null}
         */
        public Parsed {
            Objects.requireNonNull(call, "call");
        }
    }

    /**
     * By the parameter type of its placeholder.
     *
     * @param <C>       what stands for a class
     * @param <M>       what stands for a method
     * @param converter the parameter type
     */
    record Converted<C, M>(Converter<C, M> converter) implements Conversion<C, M> {

        /**
         * @throws NullPointerException if {@code converter} is {@code null}
         */
        public Converted {
            Objects.requireNonNull(converter, "converter");
        }
    }

    /**
     * By a default converter.
     *
     * @param <C>       what stands for a class
     * @param <M>       what stands for a method
     * @param converter the default converter
     * @param parameter the index of the method parameter it converts into
     */
    record Defaulted<C, M>(Converter<C, M> converter, int parameter) implements Conversion<C, M> {

        /**
         * @throws NullPointerException if {@code converter} is {@code null}
         */
        public Defaulted {
            Objects.requireNonNull(converter, "converter");
        }
    }
}
