/**
 * The JVM glue contract. A host (the indexer reading bytecode, an editor reading source) implements
 * {@link io.github.pickleflow.glue.model.api.GlueBackend} over its own view of code; the shared rules read glue through it
 * and yield a {@link io.github.pickleflow.glue.model.api.Glue}, the same for every host. Other frameworks' glue reaches the
 * rules through a {@link io.github.pickleflow.glue.model.api.GlueDialect}.
 *
 * <p>Types are neutral ({@link io.github.pickleflow.glue.model.api.JvmType}) and classes are named by their binary names,
 * nested ones with {@code $}, as the JVM names them.</p>
 */
@NullMarked
package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.NullMarked;
