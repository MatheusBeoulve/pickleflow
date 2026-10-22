package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a package (on {@code package-info.java}) as a candidate package for discovering {@link Step} (including
 * meta-annotated step annotations), {@link Middleware}, {@link OnEvent}, and converter classes without requiring
 * {@link Glue} on every class.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PACKAGE)
public @interface GlueScanPackage {

    /**
     * @return {@code true} to include subpackages under the annotated package
     */
    boolean recursive() default true;

    /**
     * @return tooling visibility scope for glue discovered in this package
     */
    Glue.Visibility _visibility() default Glue.Visibility.PROJECT;
}
