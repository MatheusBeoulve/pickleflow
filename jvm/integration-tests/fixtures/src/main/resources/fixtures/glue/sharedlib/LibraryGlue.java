package sharedlib;

import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.platform.api.Execution;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Glue(visibility = Glue.Visibility.LIBRARY)
public class LibraryGlue {

    public static final List<String> LOG = new CopyOnWriteArrayList<>();

    public record Token(String value) {}

    @ParameterType(value = "{token}", regexps = "TOK-\\d+")
    public Token token(String raw) {
        return new Token(raw);
    }

    @Given("a shared library token {token}")
    public void useToken(Token token) {
        LOG.add("lib:step:" + token.value());
    }

    @Around(scope = "run", order = -10)
    public void libraryRun(Execution run) throws Throwable {
        LOG.add("lib:around:before");
        try {
            run.proceed();
        } finally {
            LOG.add("lib:around:after");
        }
    }
}
