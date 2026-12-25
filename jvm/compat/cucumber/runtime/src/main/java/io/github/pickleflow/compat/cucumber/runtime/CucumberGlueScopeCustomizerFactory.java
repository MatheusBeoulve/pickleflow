package io.github.pickleflow.compat.cucumber.runtime;

import io.cucumber.spring.CucumberContextConfiguration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.Scope;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

import java.util.List;

/**
 * Gives the Spring test context of a {@code @CucumberContextConfiguration} class Cucumber's scenario scope,
 * {@code cucumber-glue}, which {@code @ScenarioScope} beans live in: there it is PickleFlow's scenario scope, so such
 * a bean lives as long as the scenario that made it. Spring finds it through {@code META-INF/spring.factories}; the
 * contexts of other test classes are left as they are.
 *
 * @since 0.1.0
 */
public final class CucumberGlueScopeCustomizerFactory implements ContextCustomizerFactory {

    /** Cucumber's scenario scope. */
    static final String CUCUMBER_GLUE = "cucumber-glue";
    /** PickleFlow's scenario scope, which {@code pickleflow-injection-spring} registers. */
    static final String PICKLEFLOW_SCENARIO = "pickleflow-scenario";

    /** Creates the factory, for Spring. */
    public CucumberGlueScopeCustomizerFactory() {}

    @Override
    public @Nullable ContextCustomizer createContextCustomizer(Class<?> testClass,
                                                               List<ContextConfigurationAttributes> configAttributes) {
        return AnnotatedElementUtils.hasAnnotation(testClass, CucumberContextConfiguration.class)
                ? new GlueScopeCustomizer() : null;
    }

    /** Registers the scope; all alike, so contexts are cached as without it. */
    private record GlueScopeCustomizer() implements ContextCustomizer {
        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration merged) {
            context.addBeanFactoryPostProcessor(beanFactory -> {
                if (beanFactory.getRegisteredScope(CUCUMBER_GLUE) == null) {
                    beanFactory.registerScope(CUCUMBER_GLUE, new ScenarioScope(beanFactory));
                }
            });
        }
    }

    /** Cucumber's scenario scope as PickleFlow's, found when used: PickleFlow registers its own once refreshed. */
    private record ScenarioScope(ConfigurableListableBeanFactory beanFactory) implements Scope {

        private Scope target() {
            Scope target = beanFactory.getRegisteredScope(PICKLEFLOW_SCENARIO);
            if (target == null) {
                throw new IllegalStateException("A @ScenarioScope bean is used outside a PickleFlow scenario: the "
                        + CUCUMBER_GLUE + " scope is PickleFlow's " + PICKLEFLOW_SCENARIO + " scope, not registered "
                        + "in this context");
            }
            return target;
        }

        @Override
        public Object get(String name, ObjectFactory<?> objectFactory) {
            return target().get(name, objectFactory);
        }

        @Override
        public @Nullable Object remove(String name) {
            return target().remove(name);
        }

        @Override
        public void registerDestructionCallback(String name, Runnable callback) {
            target().registerDestructionCallback(name, callback);
        }

        @Override
        public @Nullable Object resolveContextualObject(String key) {
            return target().resolveContextualObject(key);
        }

        @Override
        public @Nullable String getConversationId() {
            return target().getConversationId();
        }
    }
}
