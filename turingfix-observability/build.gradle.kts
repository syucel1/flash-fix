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
