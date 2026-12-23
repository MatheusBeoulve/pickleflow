package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.GherkinException;

import java.io.Serial;

/**
 * Thrown when PickleFlow Query Language text cannot be parsed.
 *
 * @since 0.1.0
 */
public class QuerySyntaxException extends GherkinException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The query text. */
    private final String query;
    /** The 0-based index into {@code query} where the problem starts. */
    private final int position;

    /**
     * @param message  what is wrong
     * @param query    the query text
     * @param position 0-based index into {@code query} where the problem starts
     */
    public QuerySyntaxException(String message, String query, int position) {
        super(message + " at position " + position + " in query '" + query + "'");
        this.query = query;
        this.position = position;
    }

    /**
     * @return the query text
     */
    public String query() {
        return query;
    }

    /**
     * @return 0-based index into {@link #query()} where the problem starts
     */
    public int position() {
        return position;
    }
}
