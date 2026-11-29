package io.pickleflow.injection.api;

import java.io.Closeable;
import java.util.Optional;
import java.util.function.Function;

/**
 * Minimal dependency-injection container supporting typed/named lookup, binding registration, and nested
 * {@link AutoCloseable} execution scopes (for example run, feature, or scenario scopes).
 */
public interface ObjectFactory extends Closeable {

    /**
     * Resolves an instance matching {@code type} in this scope or its parent scopes.
     *
     * @param type expected type
     * @param <T>  expected type
     * @return an instance of {@code type}, or empty when no matching binding exists
     * @throws InjectionException if instantiation, wiring, or resolution fails (for example due to ambiguity)
     */
    <T> Optional<T> get(Class<T> type) throws InjectionException;

    /**
     * Resolves a named instance matching {@code type} and {@code name} in this scope or its parent scopes.
     *
     * @param type expected type
     * @param name binding name
     * @param <T>  expected type
     * @return the matching instance, or empty when absent
     * @throws InjectionException if instantiation, wiring, or resolution fails
     */
    <T> Optional<T> get(Class<T> type, String name) throws InjectionException;

    /**
     * Registers a managed class in the current scope so it can be resolved on demand.
     *
     * @param type class to bind in this scope
     * @throws InjectionException if the type cannot be registered or conflicts with existing bindings
     */
    void register(Class<?> type) throws InjectionException;

    /**
     * Registers {@code factory} as the way to create {@code type} in the current scope: the first lookup of
     * {@code type} in this scope or its child scopes calls {@code factory} once with this scope, so it can resolve its
     * own dependencies, and the instance is then reused within this scope. Like {@link #register(Class)}, nothing
     * changes when {@code type} is already bound here or in a parent scope.
     *
     * @param type    binding type
     * @param factory creates the instance from this scope
     * @param <T>     binding type
     * @throws InjectionException if registration fails, or later if {@code factory} fails or needs {@code type}
     *                            itself while creating it
     */
    <T> void registerFactory(Class<T> type, Function<? super ObjectFactory, ? extends T> factory)
            throws InjectionException;

    /**
     * Registers an existing instance for {@code type} in the current scope.
     *
     * @param type     binding type
     * @param instance instance to bind
     * @param <T>      binding type
     * @throws InjectionException if registration fails
     */
    <T> void register(Class<T> type, T instance) throws InjectionException;

    /**
     * Registers a named instance for {@code type} and {@code name} in the current scope.
     *
     * @param type     binding type
     * @param name     binding name
     * @param instance instance to bind
     * @param <T>      binding type
     * @throws InjectionException if registration fails
     */
    <T> void register(Class<T> type, String name, T instance) throws InjectionException;

    /**
     * Opens an isolated child scope that inherits bindings from this factory without mutating the parent scope.
     * Safe to use across concurrent child executions when implementations isolate scope state.
     *
     * @return a new child scope that should be closed when done (for example via try-with-resources)
     */
    ObjectFactory openScope();

    /**
     * Closes this scope and disposes any resources created within it, without affecting parent scopes.
     *
     * @throws InjectionException if disposal of scoped instances fails
     */
    @Override
    void close() throws InjectionException;
}
