package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.tag.TagType;

import java.util.List;
import java.util.Objects;

/**
 * Logical combinations of {@link QueryExpression}s, rendering as the query text that reads them back.
 *
 * @since 0.1.0
 */
public final class QueryExpressions {

    private QueryExpressions() {}

    /**
     * @param left  first expression
     * @param right second expression
     * @return expression matching targets both match; renders as {@code (left and right)}
     */
    public static QueryExpression and(QueryExpression left, QueryExpression right) {
        return new AndQueryExpression(left, right);
    }

    /**
     * @param left  first expression
     * @param right second expression
     * @return expression matching targets either matches; renders as {@code (left or right)}
     */
    public static QueryExpression or(QueryExpression left, QueryExpression right) {
        return new OrQueryExpression(left, right);
    }

    /**
     * @param expression expression to negate
     * @return expression matching targets {@code expression} does not; negating a negation returns its operand
     */
    public static QueryExpression not(QueryExpression expression) {
        Objects.requireNonNull(expression, "expression");
        return expression instanceof NotQueryExpression negated ? negated.operand() : new NotQueryExpression(expression);
    }

    /**
     * Expands every tag term naming a known tag type's canonical name or alias into an OR of all of its names, so
     * canonical and alias spellings match interchangeably. Terms naming no known type are left unchanged.
     *
     * @param expression expression to expand
     * @param tagTypes   the vocabulary's tag types
     * @return the alias-aware expression
     */
    public static QueryExpression withTagAliases(QueryExpression expression, List<TagType> tagTypes) {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(tagTypes, "tagTypes");
        if (tagTypes.isEmpty()) {
            return expression;
        }
        return switch (expression) {
            case AndQueryExpression and -> and(expandAliases(and.left(), tagTypes),
                    expandAliases(and.right(), tagTypes));
            case OrQueryExpression or -> or(expandAliases(or.left(), tagTypes),
                    expandAliases(or.right(), tagTypes));
            case NotQueryExpression not -> not(expandAliases(not.operand(), tagTypes));
            case TagQueryExpression tag -> aliasedTag(tag, tagTypes);
            default -> expression;
        };
    }

    private static QueryExpression expandAliases(QueryExpression expression, List<TagType> tagTypes) {
        return withTagAliases(expression, tagTypes);
    }

    private static QueryExpression aliasedTag(TagQueryExpression term, List<TagType> tagTypes) {
        for (TagType type : tagTypes) {
            for (String name : type.names()) {
                if (name.equalsIgnoreCase(term.name())) {
                    List<String> names = type.names();
                    QueryExpression result = term.withName(names.get(0));
                    for (int i = 1; i < names.size(); i++) {
                        result = or(result, term.withName(names.get(i)));
                    }
                    return result;
                }
            }
        }
        return term;
    }
}
