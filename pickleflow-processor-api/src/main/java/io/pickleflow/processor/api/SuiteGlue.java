package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Suite;

import java.util.List;

/**
 * The glue of a class that belongs to the whole run rather than to one feature: its
 * {@code @Around(scope = SUITE)} methods and its {@code @OnEvent} listeners. The processor generates one for each
 * glue class having either and lists it in {@code META-INF/services}.
 */
public interface SuiteGlue {

    /**
     * @param suite    the run's root suite
     * @param features the features the run selected, which a suite hook's {@code @Where} is matched against
     * @return {@code suite} wrapped by the class's suite hooks that apply
     */
    Suite wire(Suite suite, List<Feature> features);

    /**
     * Subscribes the class's {@code @OnEvent} methods.
     *
     * @param events  the run's events
     * @param objects the run's root objects, which the listeners' owner is resolved from
     */
    void subscribe(EventSource events, ObjectFactory objects);
}
