package io.github.pickleflow.injection.api;

/**
 * What a dependency-injection framework implements to provide PickleFlow's objects: it is told the glue classes and
 * the instances the run provides, constructs the glue and its dependencies itself, and opens a {@link Lifetime} for each
 * run of a scope. Which scope an object belongs to is the framework's own decision, made by its own means.
 *
 * <p>Classes and instances are added before the first {@link #open(String) open}. Implementations are safe for
 * concurrent use: lifetimes opened side by side may be used from different threads at once.</p>
 */
public interface ObjectContainer {

    /**
     * Makes {@code glueClass} available, constructed by the framework with its dependencies.
     *
     * @param glueClass the class
     * @throws IllegalArgumentException if the framework cannot construct it
     * @throws IllegalStateException    if a lifetime was already opened
     */
    void addClass(Class<?> glueClass);

    /**
     * Makes {@code instance} available as a {@code type} in every lifetime.
     *
     * @param type     the type it is looked up by
     * @param instance the instance
     * @param <T>      the type it is looked up by
     * @throws IllegalStateException if a lifetime was already opened
     */
    <T> void addInstance(Class<T> type, T instance);

    /**
     * Begins a lifetime of {@code scope}.
     *
     * @param scope the name of a scope the framework knows
     * @return the lifetime, to close when it ends
     * @throws IllegalArgumentException if the framework knows no scope named {@code scope}
     */
    Lifetime open(String scope);
}
