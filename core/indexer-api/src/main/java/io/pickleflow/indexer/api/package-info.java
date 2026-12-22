/**
 * What a PickleFlow indexer is built from, all of it used at compile/index time only: the tag annotations giving
 * {@code @Meta} tags behavior ({@link io.pickleflow.indexer.api.PolicyBy},
 * {@link io.pickleflow.indexer.api.SharedResource}, {@link io.pickleflow.indexer.api.Group}) and the indexer's
 * {@link io.pickleflow.indexer.api.FeatureSource} extension point. The annotations glue code is written with live
 * in {@code pickleflow-glue-annotation-api}.
 */
@NullMarked
package io.pickleflow.indexer.api;

import org.jspecify.annotations.NullMarked;
