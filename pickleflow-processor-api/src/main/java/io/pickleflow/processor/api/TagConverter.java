package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Tag;

import java.lang.annotation.Annotation;

/**
 * Specialization of {@link Converter} binding an Extended Gherkin {@link Tag} (with structured attributes and
 * {@code ${...}} / {@code #{...}} expressions) into a typed {@link io.pickleflow.gherkin.model.tag.Meta @Meta}
 * annotation instance.
 *
 * @param <A> target {@code @Meta} annotation type
 */
@FunctionalInterface
public interface TagConverter<A extends Annotation> extends Converter<Tag, A> {
}
