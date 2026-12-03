plugins {
    id("flashfix.java-library")
    alias(libs.plugins.jmh)
}

description = "Metrics, Prometheus export, event recording and ECS logging for the Elastic stack"

dependencies {
    api(project(":flashfix-core"))
    api(project(":flashfix-tagvalue"))
    api(project(":flashfix-dictionary"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(testFixtures(project(":flashfix-tagvalue")))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}

// ./gradlew :flashfix-observability:runDemo [-PdemoArgs="Rate=2000 MetricsPort=9464"]
// Writes logs/ and recordings/ under observability/, where the docker-compose stack picks them up.
tasks.register<JavaExec>("runDemo") {
    description = "Generates FIX traffic with metrics, ECS logs and recordings for the dashboards."
    group = "application"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("io.flashfix.observability.demo.TrafficDemo")
    workingDir = rootProject.file("observability")
    args(providers.gradleProperty("demoArgs").map { it.split(" ") }.getOrElse(emptyList()))
}
