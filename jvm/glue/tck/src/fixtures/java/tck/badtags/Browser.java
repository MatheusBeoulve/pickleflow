package tck.badtags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
import io.github.pickleflow.glue.annotation.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A pool of no browsers, configured by what cannot be made: TAG_POOL_INVALID and CONFIGURED_BY_CLASS_INVALID. */
@Retention(RetentionPolicy.RUNTIME)
@Meta
@Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 0)
@ConfiguredBy(PrivateConfigurer.class)
public @interface Browser {}
