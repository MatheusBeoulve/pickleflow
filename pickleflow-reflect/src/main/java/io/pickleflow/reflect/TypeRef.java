package io.pickleflow.reflect;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Objects;

/**
 * Super-type token for capturing generic {@link Type} definitions at runtime (for example
 * {@code new TypeRef<List<Scenario>>() {}.type()}).
 *
 * <p>Intended for use with PickleFlow's {@code ObjectFactory},
 * {@code Converter}, and
 * {@code EvaluationResult} {@code Type}-based lookups.</p>
 *
 * @param <T> captured target type
 * @since 1.0.0
 */
public abstract class TypeRef<T> {

    private final Type type;
    private final Class<T> rawType;

    @SuppressWarnings("unchecked")
    protected TypeRef() {
        Type superclass = getClass().getGenericSuperclass();
        if (!(superclass instanceof ParameterizedType pt)) {
            throw new IllegalArgumentException(
                    "TypeRef must be constructed with an actual type argument, e.g. new TypeRef<List<String>>() {}");
        }
        this.type = pt.getActualTypeArguments()[0];
        this.rawType = (Class<T>) Types.rawClass(this.type);
    }

    /**
     * Returns the captured runtime {@link Type}.
     *
     * @return captured type
     */
    public final Type type() {
        return type;
    }

    /**
     * Returns the erased raw {@link Class} corresponding to {@link #type()}.
     *
     * @return erased raw class
     */
    public final Class<T> rawType() {
        return rawType;
    }

    @Override
    public final boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TypeRef<?> that)) {
            return false;
        }
        return Objects.equals(type, that.type);
    }

    @Override
    public final int hashCode() {
        return Objects.hashCode(type);
    }

    @Override
    public final String toString() {
        return "TypeRef<" + type.getTypeName() + ">";
    }
}
