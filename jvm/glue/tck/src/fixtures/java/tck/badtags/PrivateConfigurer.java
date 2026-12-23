package tck.badtags;

import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Configurer;

/** A configurer with no public constructor. */
public class PrivateConfigurer implements Configurer {

    PrivateConfigurer() {}

    @Override
    public void configure(ConfigurationScope scope) {}
}
