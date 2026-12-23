package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * What a {@link GlueDialect} reads glue with: the host's backend, and where it reports what is wrong.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 * @since 0.1.0
 */
public interface DialectContext<C, M, A> {

    /**
     * @return the backend reading the host's code
     */
    GlueBackend<C, M, A> backend();

    /**
     * Reports an error of one of the dialect's {@link GlueDialect#problemCodes() codes}: the glue it is about is left
     * out.
     *
     * @param owner     the class it is in
     * @param method    the method it is about, or {@code null}
     * @param code      the code's name, such as {@code HOOK_SIGNATURE_INVALID}
     * @param message   what is wrong, for a person
     * @param arguments the code's text arguments
     * @param lists     the code's list arguments
     * @throws IllegalArgumentException if the dialect has no such code
     */
    void report(C owner, @Nullable M method, String code, String message, Map<String, String> arguments,
                Map<String, List<String>> lists);
}
