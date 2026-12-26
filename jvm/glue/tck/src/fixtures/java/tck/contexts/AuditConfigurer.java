package tck.contexts;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;

/** Adds to whatever context a scenario has. */
public final class AuditConfigurer implements Configurer {

    public AuditConfigurer() {}

    @Override
    public void configure(ConfigurationScope scope) {}
}
