package io.github.pickleflow.gherkin.model.query;

import java.net.URI;
import java.util.Objects;

/**
 * {@code file:pattern}: the source of the feature (or, without one, of the scenario)
 * matches by file name, path, or whole URI. Globs such as {@code **}{@code /billing/**} match across
 * directories, since {@code *} spans {@code /}.
 *
 * @param pattern path pattern
 * @since 0.1.0
 */
public record FileQueryExpression(NamePattern pattern) implements QueryExpression {

    /** @throws NullPointerException if {@code pattern} is {@code null} */
    public FileQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        URI source = target.feature().sourceUri();
        if (source == null) {
            source = target.scenario().map(scenario -> scenario.sourceUri()).orElse(null);
        }
        if (source == null) {
            return false;
        }
        String path = source.getPath();
        if (path == null || path.isBlank()) {
            path = source.getSchemeSpecificPart();
        }
        if (path == null) {
            path = source.toString();
        }
        path = path.replace('\\', '/');
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        return pattern.matches(fileName) || pattern.matches(path) || pattern.matches(source.toString());
    }

    @Override
    public String toString() {
        return "file:" + QueryText.literal(pattern.text());
    }
}
