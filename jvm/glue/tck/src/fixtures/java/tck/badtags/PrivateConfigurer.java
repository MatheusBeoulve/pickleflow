package tck.badtags;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;

/** A configurer with no public constructor. */
public class PrivateConfigurer implements Configurer {

    PrivateConfigurer() {}

    @Override
    public void configure(ConfigurationScope scope) {}
}
