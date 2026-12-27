package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Lookup;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A step class asking the context for glue: glue is no bean of the context, which has no step class to give and
 * overrides no {@code @Lookup} method of one.
 */
public class ContextLookupSteps {

    @Autowired
    ApplicationContext context;

    /** Spring overrides a {@code @Lookup} method only on a bean it makes itself, so this body runs. */
    @Lookup
    @Nullable Greeter greeter() {
        return null;
    }

    @Then("the context has no step class to give")
    public void noStepClass() {
        assertThatThrownBy(() -> context.getBean(ContextLookupSteps.class))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
    }

    @Then("a step class's @Lookup method runs its own body")
    public void lookupNotOverridden() {
        assertThat(greeter()).isNull();
    }
}
