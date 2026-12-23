package tck.badtags;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.indexer.api.ConfiguredBy;
import io.pickleflow.indexer.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A pool of no browsers, configured by what cannot be made: TAG_POOL_INVALID and CONFIGURED_BY_CLASS_INVALID. */
@Retention(RetentionPolicy.RUNTIME)
@Meta
@Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 0)
@ConfiguredBy(PrivateConfigurer.class)
public @interface Browser {}
