package io.pickleflow.reflect;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Objects;

/**
 * Creates dynamic {@link Annotation} proxy instances backed by an explicit value array, honouring the
 * {@link Annotation} contract for {@code equals}, {@code hashCode}, {@code toString}, and defensive
 * array cloning so synthesized instances interoperate seamlessly with JDK-created annotations.
 *
 * @since 1.0.0
 */
final class SynthesizedAnnotations {

    private SynthesizedAnnotations() {}

    @SuppressWarnings("unchecked")
    static <A extends Annotation> A create(Class<A> type, AnnotationAttributes attributes, Object[] values) {
        InvocationHandler handler = new Handler(type, attributes, values);
        return (A) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    static Object copyIfArray(Object value) {
        if (value != null && value.getClass().isArray()) {
            int length = Array.getLength(value);
            Object copy = Array.newInstance(value.getClass().getComponentType(), length);
            System.arraycopy(value, 0, copy, 0, length);
            return copy;
        }
        return value;
    }

    /**
     * Answers attribute calls by the position of the called {@link Method} (no name lookup), and caches the hash code,
     * since the values never change.
     */
    private static final class Handler implements InvocationHandler {

        private final Class<? extends Annotation> type;
        private final AnnotationAttributes attributes;
        private final Object[] values;
        private int hash;   // 0 until computed, then cached as String does: one racy, idempotent write

        Handler(Class<? extends Annotation> type, AnnotationAttributes attributes, Object[] values) {
            this.type = type;
            this.attributes = attributes;
            this.values = values;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if (method.getDeclaringClass() == type) {
                int index = attributes.indexOf(method);
                if (index >= 0) {
                    return copyIfArray(values[index]);
                }
                throw new UnsupportedOperationException(method.toString());
            }
            int argCount = args == null ? 0 : args.length;
            if (argCount == 0) {
                return switch (method.getName()) {
                    case "annotationType" -> type;
                    case "hashCode" -> hash();
                    case "toString" -> describe();
                    default -> throw new UnsupportedOperationException(method.toString());
                };
            }
            if (argCount == 1 && "equals".equals(method.getName())) {
                return sameAs(proxy, args[0]);
            }
            throw new UnsupportedOperationException(method.toString());
        }

        @SuppressWarnings("ReferenceEquality") // proxy equality identity fast path
        private boolean sameAs(Object proxy, Object other) {
            if (proxy == other) {
                return true;
            }
            if (!(other instanceof Annotation a) || a.annotationType() != type) {
                return false;
            }
            Object[] otherValues;
            try {
                otherValues = attributes.values(a);
            } catch (IllegalStateException conflictingAliases) {
                return false; // equals must never throw
            }
            for (int i = 0; i < values.length; i++) {
                if (!Objects.deepEquals(values[i], otherValues[i])) {
                    return false;
                }
            }
            return true;
        }

        private int hash() {
            if (hash != 0) {
                return hash;
            }
            int result = 0;
            var list = attributes.attributes();
            for (int i = 0; i < values.length; i++) {
                result += (127 * list.get(i).name().hashCode()) ^ valueHash(values[i]);
            }
            hash = result;
            return result;
        }

        private String describe() {
            StringBuilder sb = new StringBuilder("@").append(type.getName()).append('(');
            var list = attributes.attributes();
            for (int i = 0; i < values.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(list.get(i).name()).append('=').append(valueString(values[i]));
            }
            return sb.append(')').toString();
        }
    }

    private static int valueHash(Object v) {
        return switch (v) {
            case Object[] o -> Arrays.hashCode(o);
            case int[] a -> Arrays.hashCode(a);
            case long[] a -> Arrays.hashCode(a);
            case short[] a -> Arrays.hashCode(a);
            case byte[] a -> Arrays.hashCode(a);
            case char[] a -> Arrays.hashCode(a);
            case boolean[] a -> Arrays.hashCode(a);
            case float[] a -> Arrays.hashCode(a);
            case double[] a -> Arrays.hashCode(a);
            case null, default -> Objects.hashCode(v);
        };
    }

    private static String valueString(Object v) {
        return switch (v) {
            case Object[] o -> Arrays.deepToString(o);
            case int[] a -> Arrays.toString(a);
            case long[] a -> Arrays.toString(a);
            case short[] a -> Arrays.toString(a);
            case byte[] a -> Arrays.toString(a);
            case char[] a -> Arrays.toString(a);
            case boolean[] a -> Arrays.toString(a);
            case float[] a -> Arrays.toString(a);
            case double[] a -> Arrays.toString(a);
            case null, default -> String.valueOf(v);
        };
    }
}
