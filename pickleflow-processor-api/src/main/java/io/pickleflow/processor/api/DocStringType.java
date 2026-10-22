package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the DocString content types handled by a converter method or {@link DocStringConverter} implementation
 * (for example {@code "json"}, {@code "application/json"}, {@code "xml"}).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface DocStringType {

    /**
     * @return DocString content types accepted by this converter
     */
    String[] value();
}
