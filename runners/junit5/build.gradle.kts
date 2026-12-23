plugins {
    id("pickleflow.library-conventions")
}

description = "JUnit 5 (JUnit Platform) TestEngine running PickleFlow ExecutableSpecifications."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(platform(libs.junit.bom))
    api(project(":pickleflow-runner-core"))
    implementation(project(":pickleflow-glue-rules"))
    api(libs.junit.platform.engine)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(libs.junit.platform.testkit)
}
