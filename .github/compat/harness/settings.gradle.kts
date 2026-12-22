pluginManagement {
    repositories {
        mavenLocal()
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "io.github.matheusbeoulve.pickleflow") {
                val ver = providers.gradleProperty("pickleflowVersion").getOrElse("0.1.0-SNAPSHOT")
                useVersion(ver)
            }
        }
    }
}

rootProject.name = "pickleflow-cucumber-compat-harness"
