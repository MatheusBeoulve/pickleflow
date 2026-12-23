package com.acme.shop.glue;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.tags.Env;
import io.github.pickleflow.glue.annotation.api.When;

/**
 * Steps narrowed by {@code @Meta} attribute values ({@code @Env("prod")} vs {@code @Env("dev")}).
 */
public class EnvSteps {

    private final RunRecorder recorder;

    public EnvSteps(RunRecorder recorder) {
        this.recorder = recorder;
    }

    @Env("prod")
    @When("the deployment verification runs")
    public void verifyProd() {
        recorder.record("env:prod");
    }

    @Env("dev")
    @When("the deployment verification runs")
    public void verifyDev() {
        recorder.record("env:dev");
    }
}
