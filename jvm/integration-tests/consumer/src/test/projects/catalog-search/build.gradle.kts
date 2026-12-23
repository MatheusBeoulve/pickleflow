plugins {
    java
    id("io.github.matheusbeoulve.pickleflow") version "@pickleflow.version@"
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    maven { url = uri("@pickleflow.repo@") }
    mavenCentral()
}

dependencies {
    testImplementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:@pickleflow.version@"))
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-starter-spring-boot-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
