plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.expression"
description = "Google Common Expression Language (CEL) implementation of PickleFlow's ExpressionEngine."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

java {
    modularity.inferModulePath.set(false)
}

dependencies {
    api(project(":pickleflow-expression-api"))
    api(libs.cel)

    compileOnly(project(":pickleflow-runner-core"))
    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(project(":pickleflow-runner-core"))
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.pickleflow.expression.cel")
    }
}
