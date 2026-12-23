package books;

import io.github.pickleflow.glue.annotation.api.ParameterType;

public class BookTypes {

    @ParameterType(value = "{code}", regexps = "[A-Z]{3}")
    public String code(String raw) {
        return raw;
    }
}
