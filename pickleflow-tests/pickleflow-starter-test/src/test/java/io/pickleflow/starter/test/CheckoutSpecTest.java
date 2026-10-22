package io.pickleflow.starter.test;

import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Specification;
import io.pickleflow.platform.api.TestNode;

import java.util.stream.Stream;

class CheckoutSpecTest {

    @ExecutableSpecification
    Stream<TestNode> checkout() {
        return Specification.builder("CheckoutStarterSuite")
                .features("classpath:features")
                .config("classpath:checkout-test.properties")
                .parallel()
                .build();
    }
}
