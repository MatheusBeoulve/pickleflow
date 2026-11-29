/**
 * Default PickleFlow execution runtime ({@code DefaultSuite}, {@code DefaultSuiteFactory}, {@code DefaultEventBus},
 * {@code PropertiesConfiguration}, {@code FeatureLoader}, {@code GherkinSuiteAssembler},
 * {@code DefaultSpecificationBuilder}, and {@code PickleFlowRunner}).
 */
module io.pickleflow.platform {
    requires static io.avaje.spi;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.gherkin;
    requires transitive org.jspecify;
    requires org.opentest4j;

    exports io.pickleflow.platform;

    uses io.pickleflow.config.api.ConfigurationSource;
    uses io.pickleflow.injection.api.ObjectFactory;
    uses io.pickleflow.processor.api.GlueProvider;

    provides io.pickleflow.config.api.ConfigurationSource
            with io.pickleflow.platform.PropertiesConfigurationSource;
    provides io.pickleflow.processor.api.SpecificationProvider
            with io.pickleflow.platform.DefaultSpecificationProvider;
}
