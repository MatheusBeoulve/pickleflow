/**
 * Internal: how features bind to their glue, {@link io.github.pickleflow.platform.tree.TreeBuilder} building their execution
 * tree, with {@link io.github.pickleflow.glue.rules.FeaturePaths} giving the package glue reaches them by. The runtime binds
 * with it when a run starts, and the indexer, the only other module it is exported to, checks features with it at build
 * time, so both report the same problems. Not API: it changes without notice.
 */
@NullMarked
package io.github.pickleflow.platform.tree;

import org.jspecify.annotations.NullMarked;

