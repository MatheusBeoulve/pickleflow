package io.github.pickleflow.injection.api;

import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * One run of a scope, begun by {@link ObjectContainer#open(String)} or by {@link #open(String)} on an enclosing
 * lifetime. It gives out the objects that belong to it or to a lifetime enclosing it, and closing it ends it: the
 * framework disposes of the objects it created for it.
 *
 * <p>Implementations are safe for concurrent use: the lifetimes opened from one lifetime may run on different threads
 * at once, opening from it and getting its objects through it.</p>
 */
public interface Lifetime extends AutoCloseable {

    /**
     * Returns the object of {@code type} for this lifetime: the one already created for it or for an enclosing
     * lifetime, or one the framework creates now. Any object assignable to {@code type} matches.
     *
     * @param type the wanted type
     * @param <T>  the wanted type
     * @return the object
     * @throws NoSuchElementException if no object of {@code type} is available
     * @throws IllegalStateException  if more than one is, or the lifetime is closed
     */
    <T> T getInstance(Class<T> type);

    /**
     * Returns the object of {@code type} that is already available: one added to this lifetime or an enclosing one,
     * one the framework created for them, or one the framework shares as a single instance. Unlike
     * {@link #getInstance(Class)}, it creates no object of a narrower scope, so looking up never has side effects on the
     * scope, and absence is not a failure.
     *
     * @param type the wanted type
     * @param <T>  the wanted type
     * @return the object, or empty if none is available
     * @throws IllegalStateException if more than one is available or the lifetime is closed
     */
    <T> Optional<T> findInstance(Class<T> type);

    /**
     * Looks up a named object or binding visible from this lifetime (for example, a container-managed bean name or
     * named qualifier), or empty if none matches or the container does not support named lookup.
     *
     * @param name bean or binding name
     * @return matching object if present
     */
    default Optional<Object> findInstance(String name) {
        return Optional.empty();
    }

    /**
     * Makes {@code instance} available as a {@code type} in this lifetime and the lifetimes opened from it, such as
     * what the run knows only once the lifetime begins. It hides an instance of the same type added to an enclosing
     * lifetime.
     *
     * @param type     the type it is looked up by
     * @param instance the instance
     * @param <T>      the type it is looked up by
     * @throws IllegalStateException if the lifetime is closed
     */
    <T> void addInstance(Class<T> type, T instance);

    /**
     * Hands {@code resource} to this lifetime to close when it ends. Resources are closed in the reverse order they were
     * handed over, after the lifetimes opened from this one and after the objects the framework created for it, which
     * may use them while they are disposed of. An instance given to {@link #addInstance(Class, Object)} is not closed
     * unless it is also handed over here.
     *
     * @param resource the resource to close when the lifetime ends
     * @throws IllegalStateException if the lifetime is closed
     */
    void onClose(AutoCloseable resource);

    /**
     * Begins a lifetime of {@code scope} inside this one.
     *
     * @param scope the name of a scope the framework knows
     * @return the nested lifetime, to close before this one
     * @throws IllegalArgumentException if the framework knows no scope named {@code scope}
     * @throws IllegalStateException    if the lifetime is closed
     */
    Lifetime open(String scope);

    /**
     * Ends this lifetime, first closing the lifetimes opened from it that are still open. Closing it again does nothing.
     */
    @Override
    void close();

    /**
     * Binds this lifetime as the active lifetime on the current thread so container-managed scoped proxies and
     * providers resolve against it until the returned {@link Scope} is closed.
     *
     * @return an idempotent guard restoring the previous active lifetime on close
     * @throws IllegalStateException if the lifetime is closed
     */
    default Scope enter() {
        return () -> {};
    }

    /**
     * Thread-binding guard returned by {@link #enter()}.
     */
    interface Scope extends AutoCloseable {

        /**
         * Restores the previously active lifetime on the current thread. Closing more than once has no effect.
         */
        @Override
        void close();
    }
}
