import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask

plugins {
    application
    id("io.github.ben-manes.versions") version "0.67.0"
    id("com.gradleup.shadow") version "9.6.1"
}

repositories {
    mavenCentral()
    maven {
        url = uri("https://packages.confluent.io/maven/")
    }
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.flink.streaming)
    testRuntimeOnly(libs.junit.platform.launcher)

    implementation(libs.flink.connector.kafka)
    implementation(libs.kafka.avro.serializer)

    compileOnly(libs.flink.streaming)
    compileOnly(libs.flink.clients)
    compileOnly(libs.flink.connector.base)

    runtimeOnly(libs.slf4j)
    runtimeOnly(libs.log4j)
}

application {
    mainClass = "com.ibm.flink.examples.FlinkApp"
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}

tasks.named<DependencyUpdatesTask>("dependencyUpdates").configure {
    rejectVersionIf {
        val stableKeyword = listOf("RELEASE", "FINAL", "GA").any { candidate.version.uppercase().contains(it) }
        val versionPattern = "^[0-9,.v-]+(-r)?$".toRegex()
        !(stableKeyword || versionPattern.matches(candidate.version))
    }
}

tasks.named<DependencyUpdatesTask>("dependencyUpdates") {
    notCompatibleWithConfigurationCache("gradle-versions-plugin invokes JavaBasePlugin at execution time")
}