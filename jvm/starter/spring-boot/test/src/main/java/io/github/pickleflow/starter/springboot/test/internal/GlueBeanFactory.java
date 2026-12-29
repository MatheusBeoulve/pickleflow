package io.github.pickleflow.starter.springboot.test.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeansException;
import org.springframework.beans.TypeConverter;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.AutowiredAnnotationBeanPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.DependencyDescriptor;
import org.springframework.beans.factory.support.AbstractBeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.MethodParameter;

import java.io.Serial;
import java.lang.reflect.Parameter;
import java.util.Set;
import java.util.function.Function;

/**
 * Gives one lifetime's glue objects the life of a Spring bean in the shared cached context without registering them
 * there: field and setter injection, {@code @Value}, the {@code Aware} callbacks, the bean post processors with
 * {@code @PostConstruct}, and on destruction {@code @PreDestroy} and {@link DisposableBean}.
 *
 * <p>A dependency resolves as the shared context resolves it, beans, resolvable dependencies and {@code @Value}
 * included, and what the context lacks from the lifetime the glue belongs to: another glue object of the same
 * lifetime, or what the run handed it. {@link #getBean(Class)}, for glue handed this factory, falls back alike.</p>
 */
final class GlueBeanFactory extends DefaultListableBeanFactory {

    @Serial
    private static final long serialVersionUID = 1L;

    // a bean factory serializes as a reference to its id, never its state
    private final transient ConfigurableListableBeanFactory shared;
    private final transient Function<Class<?>, @Nullable Object> fromLifetime;

    /**
     * @param shared       the shared context's bean factory, this one's parent
     * @param fromLifetime what the lifetime holds of a type the shared context lacks, or {@code null}
     */
    GlueBeanFactory(ConfigurableListableBeanFactory shared, Function<Class<?>, @Nullable Object> fromLifetime) {
        super(shared);
        this.shared = shared;
        this.fromLifetime = fromLifetime;
        setBeanClassLoader(shared.getBeanClassLoader());
        if (shared instanceof AbstractBeanFactory processors) {
            for (BeanPostProcessor processor : processors.getBeanPostProcessors()) {
                // the shared one injects what the shared factory resolves; this one's, what this factory does
                addBeanPostProcessor(processor instanceof AutowiredAnnotationBeanPostProcessor
                        ? ownAutowiring() : processor);
            }
        } else {
            addBeanPostProcessor(ownAutowiring());
        }
    }

    private AutowiredAnnotationBeanPostProcessor ownAutowiring() {
        AutowiredAnnotationBeanPostProcessor autowiring = new AutowiredAnnotationBeanPostProcessor();
        autowiring.setBeanFactory(this);
        return autowiring;
    }

    /**
     * Injects and initializes {@code glue}, made by its constructor.
     *
     * @param glue the glue object
     * @return what stands for it from now on: the object, or what a post processor wrapped it in, such as a proxy
     */
    Object initialize(Object glue) {
        autowireBean(glue);
        return initializeBean(glue, "pickleflow.glue." + glue.getClass().getName());
    }

    /**
     * Destroys {@code glue}: its {@code @PreDestroy} methods and {@link DisposableBean#destroy()}, else
     * {@link AutoCloseable#close()}.
     *
     * @param glue the glue object {@link #initialize(Object)} gave
     * @throws Exception what destroying it threw
     */
    void destroy(Object glue) throws Exception {
        destroyBean(glue);
        if (!(glue instanceof DisposableBean) && glue instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }

    /**
     * A bean of {@code requiredType}, or else the lifetime's glue of it: what glue handed this factory, as a
     * {@code BeanFactoryAware} one is, finds the other glue of its lifetime as it would find a bean.
     */
    @Override
    public <T> T getBean(Class<T> requiredType) throws BeansException {
        try {
            return super.getBean(requiredType);
        } catch (NoSuchBeanDefinitionException missing) {
            Object own = fromLifetime.apply(requiredType);
            if (own == null) {
                throw missing;
            }
            return requiredType.cast(own);
        }
    }

    /**
     * Resolves a glue constructor's parameter as this factory resolves a bean constructor's: its qualifiers, a
     * {@code @Value} and its generic type honoured.
     *
     * @param parameter the parameter
     * @return what it takes, or {@code null} when nothing can be given
     */
    @Nullable Object resolveParameter(Parameter parameter) {
        return resolveDependency(new DependencyDescriptor(MethodParameter.forParameter(parameter), true), null);
    }

    @Override
    public @Nullable Object resolveDependency(DependencyDescriptor descriptor, @Nullable String requestingBeanName,
                                              @Nullable Set<String> autowiredBeanNames,
                                              @Nullable TypeConverter typeConverter) throws BeansException {
        Object resolved;
        try {
            resolved = shared.resolveDependency(descriptor, requestingBeanName, autowiredBeanNames, typeConverter);
        } catch (NoSuchBeanDefinitionException missing) {
            Object own = fromLifetime.apply(descriptor.getDependencyType());
            if (own == null) {
                throw missing;
            }
            return own;
        }
        // an optional dependency the shared context lacks
        return resolved != null ? resolved : fromLifetime.apply(descriptor.getDependencyType());
    }
}
