package tck.tags;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.indexer.api.ConfiguredBy;
import io.pickleflow.indexer.api.Group;
import io.pickleflow.indexer.api.SharedResource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A tag locking a shared resource, in a pool, configured. */
@Retention(RetentionPolicy.RUNTIME)
@Meta
@SharedResource(value = "database", accessAttribute = "access")
@Group(value = "databases", strategy = Group.Strategy.POOL, concurrency = 2)
@ConfiguredBy(DatabaseConfigurer.class)
public @interface Database {

    String access() default "WRITE";
}
