/**
 * What a PickleFlow indexer is built from, all of it used at compile/index time only: the tag annotations giving
 * {@code @Meta} tags behavior ({@link io.github.pickleflow.indexer.api.PolicyBy},
 * {@link io.github.pickleflow.indexer.api.SharedResource}, {@link io.github.pickleflow.indexer.api.Group}) and the indexer's
 * {@link io.github.pickleflow.indexer.api.FeatureSource} extension point. The annotations glue code is written with live
 * in {@code pickleflow-glue-annotation-api}.
 */
@NullMarked
package io.github.pickleflow.indexer.api;

import org.jspecify.annotations.NullMarked;
