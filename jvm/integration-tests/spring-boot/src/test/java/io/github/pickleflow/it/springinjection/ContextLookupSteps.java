package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A step class asking the context for glue: glue is no bean of the context, which has no step class to give. */
public class ContextLookupSteps {

    @Autowired
    ApplicationContext context;

    @Then("the context has no step class to give")
    public void noStepClass() {
        assertThatThrownBy(() -> context.getBean(ContextLookupSteps.class))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
    }
}
