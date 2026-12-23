package io.github.pickleflow.it.springboot;

import io.github.pickleflow.starter.springboot.SpringApplicationCustomizer;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Map;

public final class DemoShopCustomizer implements SpringApplicationCustomizer {

    @Override
    public void customize(SpringApplicationBuilder builder, ClassLoader loader, Map<String, String> overrides) {
        builder.sources(DemoShopApplication.class);
    }
}
