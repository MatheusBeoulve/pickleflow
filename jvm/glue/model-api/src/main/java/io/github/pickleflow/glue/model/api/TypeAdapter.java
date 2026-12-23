package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * A static method adapting a value between PickleFlow's types and a dialect's, at run time.
 *
 * @param adapterClass  the binary name of the class declaring it
 * @param adapterMethod its name
 * @since 0.1.0
 */
public record TypeAdapter(String adapterClass, String adapterMethod) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public TypeAdapter {
        Objects.requireNonNull(adapterClass, "adapterClass");
        Objects.requireNonNull(adapterMethod, "adapterMethod");
    }
}
