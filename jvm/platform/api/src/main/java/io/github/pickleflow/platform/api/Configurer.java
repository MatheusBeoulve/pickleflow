package io.github.pickleflow.platform.api;

/**
 * Applies configuration to a scope before its arounds and children run.
 *
 * <p>A configurer is bound to a {@code @Meta} tag by {@code @ConfiguredBy} or
 * used directly by a launcher. It runs inside the scope's {@link ConfigurationScope#lifetime() lifetime}; it may
 * register objects there, for example a scoped {@code Configuration} or an application context, and hands what it
 * opens to {@link io.github.pickleflow.injection.api.Lifetime#onClose(AutoCloseable) onClose} so that it is closed when the
 * scope ends. Its context is read-only: the engine proceeds after the configurer returns.</p>
 *
 * <p>One that gives a scenario a framework's context is a {@link ContextConfigurer}: a scenario has one.</p>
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
