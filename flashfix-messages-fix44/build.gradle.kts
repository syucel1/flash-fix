plugins {
    id("flashfix.java-library")
}

description = "FIX 4.4 decoders, encoders and dispatcher, generated from the bundled dictionary"

// the generator only runs at build time; it isn't a dependency of the library
val codegen by configurations.creating

dependencies {
    api(project(":flashfix-dictionary"))
    codegen(project(":flashfix-codegen"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(testFixtures(project(":flashfix-tagvalue")))
}

val generatedSources = layout.buildDirectory.dir("generated/sources/flashfix/java/main")

val generateFix44 by tasks.registering(JavaExec::class) {
    description = "Generates the FIX 4.4 codecs from the bundled dictionary."
    group = "build"
    classpath = codegen
    mainClass.set("io.flashfix.codegen.CodeGenerator")
    inputs.files(codegen)
    outputs.dir(generatedSources)
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "--dictionary", "FIX44",
                "--package", "io.flashfix.messages.fix44",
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
