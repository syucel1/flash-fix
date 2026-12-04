plugins {
    id("flashfix.java-library")
    application
}

description = "Generates typed decoders, encoders and dispatchers from FIX dictionaries"

dependencies {
    api(project(":flashfix-dictionary"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(testFixtures(project(":flashfix-dictionary")))
}

application {
    mainClass.set("io.flashfix.codegen.CodeGenerator")
    mainModule.set("io.flashfix.codegen")
}
