package io.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

/**
 * Resolves the {@code ${...}} placeholders and {@code #{...}} expressions of text written in a feature file, such as a
 * step's text, a table cell or a tag attribute, for the node running now. The engine puts one in the lifetime of every
 * feature, rule and scenario, with that element bound ({@code #feature}, {@code #rule}, {@code #scenario}, and
 * {@code feature.name}-style placeholders); generated code gets it with {@code lifetime.getInstance(Resolver.class)}.
 */
public interface Resolver {

    /**
     * @param raw the text as written
     * @return the text with every placeholder and expression replaced by its value
     */
    String text(String raw);

    /**
     * @param raw the text as written
     * @return the typed value when {@code raw} is a single placeholder or expression (such as a number), the resolved
     *         text otherwise, or {@code null} when it resolves to nothing
     */
    @Nullable Object value(String raw);
}
