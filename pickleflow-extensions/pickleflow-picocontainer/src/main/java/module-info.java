/**
 * PicoContainer-backed scoped {@link io.pickleflow.injection.api.ObjectFactory} extension.
 */
module io.pickleflow.picocontainer {
    requires static io.avaje.spi;
    requires transitive io.pickleflow.injection.api;
    requires picocontainer;
    requires transitive org.jspecify;

    exports io.pickleflow.picocontainer;

    provides io.pickleflow.injection.api.ObjectFactory
            with io.pickleflow.picocontainer.PicoObjectFactory;
}
