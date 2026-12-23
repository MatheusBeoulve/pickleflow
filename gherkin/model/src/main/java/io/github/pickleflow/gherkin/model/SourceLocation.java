package io.github.pickleflow.gherkin.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;

/**
 * Where something a vocabulary describes, such as a step definition or a tag type, is declared in its producer's
 * sources: written by whatever produced the vocabulary, in any language, and only shown or followed by its consumers.
 *
 * @param uri    the source, as a URI reference: a relative one (such as {@code ../../src/shop/PaySteps.java}) is
 *               resolved against the vocabulary file holding it; never blank
 * @param at     the line and column of the declaration in it, {@link Location#UNKNOWN} when not known
 * @param symbol the declaration's name in its own language (such as {@code PaySteps.pay}), for display only and never
 *               to be parsed; empty when not known
 * @since 0.1.0
 */
public record SourceLocation(String uri, Location at, String symbol) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code uri} is blank or not a URI reference
     */
    public SourceLocation {
        Objects.requireNonNull(uri, "uri");
        if (uri.isBlank()) {
            throw new IllegalArgumentException("a source location needs a uri");
        }
        try {
            new URI(uri);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("not a URI reference: " + uri, e);
        }
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(symbol, "symbol");
    }

    /**
     * @param uri the source, as a URI reference
     * @return the source with no known position or symbol
     */
    public static SourceLocation of(String uri) {
        return new SourceLocation(uri, Location.UNKNOWN, "");
    }
}
