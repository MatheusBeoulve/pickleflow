package io.pickleflow.processor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class WhereAliasDefaultsTest {

    @TempDir
    Path directory;

    @Test
    void aComposedWhereAliasMustDeclareADefault() {
        Compilation compilation = new Compilation(directory)
                .source("alias.BadWhere", """
                        package alias;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Where;
                        import java.lang.annotation.*;

                        @Where("@smoke")
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface BadWhere {
                            @AliasFor(annotation = Where.class)
                            String value();
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR))
                .anyMatch(message -> message.contains("BadWhere.value()")
                        && message.contains("overrides @Where.value()")
                        && message.contains("must declare a default"));
    }

    @Test
    void aComposedWhereAliasWithADefaultIsAccepted() {
        Compilation compilation = new Compilation(directory)
                .source("alias.GoodWhere", """
                        package alias;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Where;
                        import java.lang.annotation.*;

                        @Where("@smoke")
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface GoodWhere {
                            @AliasFor(annotation = Where.class)
                            String value() default "";
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
    }

    @Test
    void aTransitivelyComposedWhereAliasMustAlsoDeclareADefault() {
        Compilation compilation = new Compilation(directory)
                .source("alias.BaseWhere", """
                        package alias;

                        import io.pickleflow.glue.annotation.api.Where;
                        import java.lang.annotation.*;

                        @Where("@smoke")
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.ANNOTATION_TYPE)
                        public @interface BaseWhere {
                        }
                        """)
                .source("alias.ComposedWhere", """
                        package alias;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Where;
                        import java.lang.annotation.*;

                        @BaseWhere
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface ComposedWhere {
                            @AliasFor(annotation = Where.class)
                            String value();
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR))
                .anyMatch(message -> message.contains("ComposedWhere.value()")
                        && message.contains("must declare a default"));
    }
}
