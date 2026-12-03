plugins {
    id("flashfix.java-library")
    `java-test-fixtures`
    alias(libs.plugins.jmh)
}

description = "FIX tagvalue (ISO 3531-1) framing, parsing and encoding"

dependencies {
    api(project(":flashfix-core"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(libs.jazzer.junit)
    testFixturesApi(project(":flashfix-core"))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}
