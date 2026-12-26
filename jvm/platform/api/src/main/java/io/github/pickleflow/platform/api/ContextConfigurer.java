package io.github.pickleflow.platform.api;

/**
 * A {@link Configurer} that gives a scenario its context: a framework's, such as a Spring or Micronaut application
 * context, which the scenario {@linkplain ConfigurationScope#runIn(io.github.pickleflow.injection.api.Lifetime) runs
 * in} and its glue comes from.
 *
 * <p>A scenario has one context. Of the context configurers that apply to it, one narrowed to it, by a tag or a
 * {@code @Where} filter, is chosen over those that apply everywhere; two narrowed ones, or two that apply everywhere,
 * are an error of the build, as two step definitions matching one step are. Other configurers add to whatever
 * context the scenario has, and any number of them apply.</p>
 *
 * @since 0.1.0
 */
public interface ContextConfigurer extends Configurer {
}
