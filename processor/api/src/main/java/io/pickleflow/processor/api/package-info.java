/**
 * What a PickleFlow processor is built from, all of it used at compile time only: the tag annotations giving
 * {@code @Meta} tags behavior ({@link io.pickleflow.processor.api.PolicyBy},
 * {@link io.pickleflow.processor.api.SharedResource}, {@link io.pickleflow.processor.api.Group}) and the processor's
 * extension points ({@link io.pickleflow.processor.api.FeatureSource},
 * {@link io.pickleflow.processor.api.GlueSource}). The annotations glue code is written with live
 * in {@code pickleflow-glue-annotation-api}.
 */
@NullMarked
package io.pickleflow.processor.api;

import org.jspecify.annotations.NullMarked;
