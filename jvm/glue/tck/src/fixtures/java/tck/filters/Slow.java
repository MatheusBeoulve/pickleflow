package tck.filters;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.glue.annotation.api.Where;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A filter annotation whose query has no default: WHERE_MEMBER_DEFAULT_MISSING. */
@Retention(RetentionPolicy.RUNTIME)
@Where("@slow")
public @interface Slow {

    @AliasFor(annotation = Where.class, attribute = "value")
    String value();
}
