package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.interchange.catalog.CodeCatalog;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Set;

/**
 * Translates another framework's glue (such as Cucumber's) into PickleFlow glue declarations, over any
 * {@link GlueBackend}: the same translation runs where glue is indexed and where it is edited. A host finds dialects
 * as it finds services (the indexer by {@link java.util.ServiceLoader}, an editor among those it ships), and uses one
 * for a build module when the module's class path holds its {@link #marker()}.
 *
 * <p>A dialect reads names and values through the backend only: it needs neither the other framework nor any host's
 * code model on its own class path.</p>
 *
 * @since 0.1.0
 */
public interface GlueDialect {

    /**
     * @return the dialect's name, such as {@code cucumber}
     */
    String id();

    /**
     * @return the binary name of the class whose presence on a build module's class path turns the dialect on there
     */
    String marker();

    /**
     * @return the binary names of the annotations its glue is declared with, or composed with, for a host to find the
     *         classes declaring it (see {@link GlueBackend#classes})
     */
    Set<String> annotations();

    /**
     * @param <C>     what stands for a class
     * @param <M>     what stands for a method
     * @param <A>     what stands for an annotation
     * @param context what the dialect reads with
     * @param owner   a class
     * @return whether {@code owner} declares glue of the dialect: such glue reaches every build module, as a
     *         library's does
     */
    <C, M, A> boolean declaresGlue(DialectContext<C, M, A> context, C owner);

    /**
     * @param <C>     what stands for a class
     * @param <M>     what stands for a method
     * @param <A>     what stands for an annotation
     * @param context what the dialect reads with
     * @param owner   the class declaring {@code method}
     * @param method  a method
     * @return the glue {@code method} declares in the dialect, or {@link Contribution#EMPTY}
     */
    <C, M, A> Contribution read(DialectContext<C, M, A> context, C owner, M method);

    /**
     * The configurers {@code owner} binds, as the dialect's framework configures a run by such a class; a dialect
     * naming a configurer that is not on the class path reports it with one of its own codes and leaves it out.
     *
     * @param <C>     what stands for a class
     * @param <M>     what stands for a method
     * @param <A>     what stands for an annotation
     * @param context what the dialect reads with
     * @param owner   a class
     * @return what {@code owner} binds, each made with {@code owner}; empty for none
     * @since 0.1.0
     */
    <C, M, A> List<DialectConfigurer> configurers(DialectContext<C, M, A> context, C owner);

    /**
     * @param <C>       what stands for a class
     * @param <M>       what stands for a method
     * @param <A>       what stands for an annotation
     * @param context   what the dialect reads with
     * @param method    a step method
     * @param parameter the index of its trailing parameter
     * @return whether the dialect asks for that parameter's table to be transposed
     */
    <C, M, A> boolean isTransposed(DialectContext<C, M, A> context, M method, int parameter);

    /**
     * @param parameterType a step method's trailing parameter type
     * @return the adapter making it from a PickleFlow {@code DataTable}, when the dialect has a table type it is, else
     *         {@code null}
     */
    @Nullable TypeAdapter dataTableAdapter(JvmType parameterType);

    /**
     * @param parameterType a step method's trailing parameter type
     * @return the adapter making it from a PickleFlow {@code DocString}, when the dialect has a DocString type it is,
     *         else {@code null}
     */
    @Nullable TypeAdapter docStringAdapter(JvmType parameterType);

    /**
     * @return the codes of the problems it reports, owned by its {@link #id()}; {@code null} when it reports none
     */
    @Nullable CodeCatalog problemCodes();
}
