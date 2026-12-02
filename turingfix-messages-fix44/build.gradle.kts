plugins {
    id("turingfix.java-library")
}

description = "FIX 4.4 decoders, encoders and dispatcher, generated from the bundled dictionary"

// the generator only runs at build time; it isn't a dependency of the library
val codegen by configurations.creating

dependencies {
    api(project(":turingfix-dictionary"))
    codegen(project(":turingfix-codegen"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-tagvalue")))
}

val generatedSources = layout.buildDirectory.dir("generated/sources/turingfix/java/main")

val generateFix44 by tasks.registering(JavaExec::class) {
    description = "Generates the FIX 4.4 codecs from the bundled dictionary."
    group = "build"
    classpath = codegen
    mainClass.set("io.turingfix.codegen.CodeGenerator")
    inputs.files(codegen)
    outputs.dir(generatedSources)
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "--dictionary", "FIX44",
                "--package", "io.turingfix.messages.fix44",
                "--out", generatedSources.get().asFile.absolutePath,
            )
        },
    )
}

sourceSets.main {
    java.srcDir(generateFix44)
}

spotless {
    java {
        targetExclude("build/**")
    }
}
