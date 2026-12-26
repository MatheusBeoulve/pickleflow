package tck.contexts;

import io.github.pickleflow.platform.api.ConfiguredBy;

/** Describes the context of every scenario too, through @ConfiguredBy itself. */
@ConfiguredBy(ShopContext.class)
public class OtherApp {
}
