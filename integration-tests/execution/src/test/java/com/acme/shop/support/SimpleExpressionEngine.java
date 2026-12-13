package com.acme.shop.support;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;

import java.util.Map;
import java.util.Optional;

/**
 * Simple expression engine handling integer sums ({@code #{1 + 2}}), context variables ({@code #{#var}}), and nested
 * map lookups ({@code #{#feature.name}}).
 */
public final class SimpleExpressionEngine implements ExpressionEngine {

    @Override
    public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> expectedType) {
        String body = expression.strip();
        Object value;
        if (body.contains("+")) {
            String[] parts = body.split("\\+", 2);
            int left = Integer.parseInt(parts[0].strip());
            int right = Integer.parseInt(parts[1].strip());
            value = left + right;
        } else if (body.startsWith("#")) {
            String[] path = body.substring(1).split("\\.", 2);
            value = context.variable(path[0])
                    .orElseThrow(() -> new ExpressionException("Unknown variable: " + path[0]));
            if (path.length == 2 && value instanceof Map<?, ?> map) {
                value = map.get(path[1]);
            }
        } else {
            throw new ExpressionException("Unsupported expression: " + expression);
        }
        return Optional.ofNullable(value).map(v -> convert(v, expectedType));
    }

    private static <T> T convert(Object value, Class<T> expectedType) {
        if (expectedType == String.class) {
            return expectedType.cast(String.valueOf(value));
        }
        return expectedType.cast(value);
    }
}
