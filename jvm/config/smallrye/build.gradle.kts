plugins {
    id("pickleflow.library-conventions")
}

description = "SmallRye Config implementation of PickleFlow's Configuration and ConfigurationSource contracts."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic")
}

dependencies {
    api(project(":pickleflow-config-api"))
    implementation(libs.smallrye.config)
    // MicroProfile Config marks its packages with these; the compiler reads them where the converter type is used
    compileOnly(libs.osgi.annotation.versioning)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
    testImplementation(project(":pickleflow-config-tck"))
}

// No module-info: SmallRye Config's jars have no module names to require, so this names itself and stays on the class
// path with them.
tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.github.pickleflow.config.smallrye")
    }
}

tasks.test {
    modularity.inferModulePath.set(false)
}
