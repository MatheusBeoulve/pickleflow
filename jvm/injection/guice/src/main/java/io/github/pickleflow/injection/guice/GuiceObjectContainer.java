package io.github.pickleflow.injection.guice;

import com.google.inject.Module;
import com.google.inject.Scope;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.guice.internal.GuiceContainer;

import java.util.List;

/**
 * {@link ObjectContainer} backed by Google Guice 7.
 *
 * <p>Supports PickleFlow's hierarchical scopes ({@code run}, {@code feature}, {@code rule}, {@code scenario}) via
 * {@link RunScoped}, {@link FeatureScoped}, {@link RuleScoped}, and {@link ScenarioScoped}. Unscoped glue classes
 * added through {@link #addClass(Class)} live in the {@link Lifetime} that resolves them, as do the classes their
 * constructors take, and those classes' constructors take in turn, when Guice would build them just in time: the glue
 * of a scenario shares one of each. Any {@link AutoCloseable} instances created within a lifetime are closed in reverse
 * creation order when that lifetime closes.</p>
 */
public final class GuiceObjectContainer implements ObjectContainer {

    private final GuiceContainer container;

    /**
     * Creates a container with no extra Guice modules.
     */
    public GuiceObjectContainer() {
        this(List.of());
    }

    /**
     * Creates a container configured with additional Guice {@link Module}s.
     *
     * @param modules user Guice modules
     */
    public GuiceObjectContainer(List<? extends Module> modules) {
        this.container = new GuiceContainer(modules);
    }

    @Override
    public void addClass(Class<?> glueClass) {
        container.addClass(glueClass);
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        container.addInstance(type, instance);
    }

    @Override
    public Lifetime open(String scope) {
        return container.open(scope);
    }

    /**
     * The Guice scope keeping an object in the {@link Lifetime} of {@code scope} that is active where it is looked up,
     * as {@link ScenarioScoped} and the other PickleFlow scope annotations do: for a module binding a scope annotation
     * of another library to one of PickleFlow's.
     *
     * @param scope {@code run}, {@code feature}, {@code rule} or {@code scenario}
     * @return the scope
     * @throws IllegalArgumentException if {@code scope} is none of them
     */
    public static Scope lifetimeScope(String scope) {
        return GuiceContainer.lifetimeScope(scope);
    }
}
