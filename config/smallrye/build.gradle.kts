plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.config"
description = "SmallRye Config implementation of PickleFlow's Configuration and ConfigurationSource contracts."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic")
}

dependencies {
    api(project(":pickleflow-config-api"))
    implementation(libs.smallrye.config)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.pickleflow.config.smallrye")
    }
}

tasks.test {
    modularity.inferModulePath.set(false)
}
