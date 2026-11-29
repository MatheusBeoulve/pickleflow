package io.pickleflow.starter.test;

import io.pickleflow.junit.jupiter.ExecutableSpecification;
import io.pickleflow.processor.api.Specification;
import io.pickleflow.platform.api.Node;

import java.util.stream.Stream;

class CheckoutSpecTest {

    @ExecutableSpecification
    Stream<Node> checkout() {
        return Specification.builder("CheckoutStarterSuite")
                .features("classpath:features")
                .config("classpath:checkout-test.properties")
                .parallel()
                .build();
    }
}
