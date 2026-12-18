package io.pickleflow.platform.api;

/**
 * Applies configuration to a scope before its arounds and children run.
 *
 * <p>A configurer is bound to a {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag by {@code @ConfiguredBy} or
 * used directly by a launcher. It runs inside the scope's {@link ConfigurationScope#lifetime() lifetime}; it may
 * register
 * objects there, for example a scoped
 * {@code Configuration} or an application context. Its context is read-only: the engine proceeds after the
 * configurer returns.</p>
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface Configurer {

    /**
     * @param scope the scope being configured, whose lifetime the configuration applies to
     * @throws Throwable if the configuration cannot be applied
     */
    void configure(ConfigurationScope scope) throws Throwable;
}
