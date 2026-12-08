/**
 * Internal: how features bind to their glue, {@link io.pickleflow.runtime.binding.TreeBuilder} building their execution
 * tree and {@link io.pickleflow.runtime.binding.FeaturePaths} the package glue reaches them by. The runtime binds with
 * it when a run starts, and the annotation processor, the only other module it is exported to, checks features with it
 * at compile time, so both report the same problems. Not API: it changes without notice.
 */
@NullMarked
package io.pickleflow.runtime.binding;

import org.jspecify.annotations.NullMarked;
