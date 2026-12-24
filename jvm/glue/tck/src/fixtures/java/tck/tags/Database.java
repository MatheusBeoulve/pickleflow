package tck.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
import io.github.pickleflow.glue.annotation.api.Group;
import io.github.pickleflow.glue.annotation.api.SharedResource;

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
