import io.flashfix.build.RequirementsReportTask
import net.ltgt.gradle.errorprone.errorprone

plugins {
    `java-library`
    jacoco
    id("com.diffplug.spotless")
    id("net.ltgt.errorprone")
}

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

group = "io.flashfix"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    withSourcesJar()
}

dependencies {
    errorprone(libs.errorprone.core)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.params)
    testImplementation(libs.assertj)
    testImplementation(libs.jqwik)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Werror"))
    options.errorprone {
        disableWarningsInGeneratedCode.set(true)
        // We deliberately use low-level patterns (reference equality on flyweights, etc.)
        disable("ReferenceEquality", "MissingSummary")
    }
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
}

tasks.test {
    useJUnitPlatform { excludeTags("epsilon") }
    maxHeapSize = "512m"
    finalizedBy(tasks.jacocoTestReport)
}

// Same tests, but run under the no-op Epsilon collector. Anything tagged "epsilon" must be able to
// push a lot of traffic through a tiny heap, which only works if the steady state allocates nothing.
val epsilonTest by tasks.registering(Test::class) {
    description = "Runs @Tag(\"epsilon\") tests under the Epsilon GC."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("epsilon") }
    jvmArgs("-XX:+UnlockExperimentalVMOptions", "-XX:+UseEpsilonGC", "-Xms256m", "-Xmx256m", "-XX:+AlwaysPreTouch")
    shouldRunAfter(tasks.test)
}

tasks.check { dependsOn(epsilonTest) }

tasks.register<RequirementsReportTask>("requirementsReport") {
    group = "documentation"
    description = "Writes a table of requirement IDs claimed by tests."
    sources.from(sourceSets["test"].java.srcDirs)
    report.set(layout.buildDirectory.file("reports/requirements.md"))
}

tasks.jacocoTestReport {
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

spotless {
    java {
        googleJavaFormat("1.25.2")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}
