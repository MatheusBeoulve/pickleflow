package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Java expressions rebuilding values of the Gherkin model and the platform API in generated code: records through
 * their canonical constructors, and the lists, maps, text, numbers, enum constants and URIs they hold.
 */
final class ModelLiterals {

    private ModelLiterals() {}

    /**
     * @param value a value: a record, list or map of such values, text, a number, a boolean, a character, an enum
     *              constant, a URI, or {@code null}
     * @return an expression of an equal value
     * @throws IllegalArgumentException for a value of another type
     */
    static CodeBlock literal(@Nullable Object value) {
        return switch (value) {
            case null -> CodeBlock.of("null");
            case String text -> CodeBlock.of("$S", text);
            case Boolean bool -> CodeBlock.of("$L", bool);
            case Integer number -> CodeBlock.of("$L", number);
            case Long number -> CodeBlock.of("$LL", number);
            case Short number -> CodeBlock.of("(short) $L", number);
            case Byte number -> CodeBlock.of("(byte) $L", number);
            case Float number -> CodeBlock.of("$T.intBitsToFloat($L)", Float.class, Float.floatToRawIntBits(number));
            case Double number -> CodeBlock.of("$T.longBitsToDouble($LL)", Double.class,
                    Double.doubleToRawLongBits(number));
            case Character character -> CodeBlock.of("(char) $L", (int) character);
            case BigDecimal number -> CodeBlock.of("new $T($S)", BigDecimal.class, number.toString());
            case BigInteger number -> CodeBlock.of("new $T($S)", BigInteger.class, number.toString());
            case URI uri -> CodeBlock.of("$T.create($S)", URI.class, uri.toString());
            case Enum<?> constant -> CodeBlock.of("$T.$N", ClassName.get(constant.getDeclaringClass()), constant.name());
            case List<?> list -> list(list);
            case Map<?, ?> map -> map(map);
            case Record record -> record(record);
            default -> throw new IllegalArgumentException("a value PickleFlow cannot write: " + value + " ("
                    + value.getClass().getName() + ")");
        };
    }

    private static CodeBlock list(List<? extends @Nullable Object> list) {
        List<CodeBlock> items = new ArrayList<>(list.size());
        boolean nulls = false;
        for (Object item : list) {
            nulls |= item == null;
            items.add(literal(item));
        }
        return nulls ? CodeBlock.of("$T.asList($L)", Arrays.class, CodeBlock.join(items, ", "))
                : CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(items, ", "));
    }

    private static CodeBlock map(Map<?, ?> map) {
        if (map.isEmpty()) {
            return CodeBlock.of("$T.of()", Map.class);
        }
        List<CodeBlock> entries = new ArrayList<>(map.size());
        map.forEach((key, item) -> entries.add(CodeBlock.of("$T.entry($L, $L)", Map.class, literal(key),
                literal(item))));
        return CodeBlock.of("$T.ofEntries($L)", Map.class, CodeBlock.join(entries, ", "));
    }

    private static CodeBlock record(Record record) {
        RecordComponent[] components = record.getClass().getRecordComponents();
        List<CodeBlock> arguments = new ArrayList<>(components.length);
        for (RecordComponent component : components) {
            try {
                arguments.add(literal(component.getAccessor().invoke(record)));
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalArgumentException("cannot read " + component.getName() + " of " + record, e);
            }
        }
        return CodeBlock.of("new $T($L)", ClassName.get(Objects.requireNonNull(record.getClass())),
                CodeBlock.join(arguments, ", "));
    }
}
