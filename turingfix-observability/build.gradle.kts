plugins {
    id("turingfix.java-library")
    alias(libs.plugins.jmh)
}

description = "Metrics, Prometheus export, event recording and ECS logging for the Elastic stack"

dependencies {
    api(project(":turingfix-core"))
    api(project(":turingfix-tagvalue"))
    api(project(":turingfix-dictionary"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-tagvalue")))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}

// ./gradlew :turingfix-observability:runDemo [-PdemoArgs="Rate=2000 MetricsPort=9464"]
// Writes logs/ and recordings/ under observability/, where the docker-compose stack picks them up.
tasks.register<JavaExec>("runDemo") {
    description = "Generates FIX traffic with metrics, ECS logs and recordings for the dashboards."
    group = "application"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("io.turingfix.observability.demo.TrafficDemo")
    workingDir = rootProject.file("observability")
    args(providers.gradleProperty("demoArgs").map { it.split(" ") }.getOrElse(emptyList()))
}
