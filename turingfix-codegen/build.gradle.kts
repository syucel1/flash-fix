plugins {
    id("turingfix.java-library")
    application
}

description = "Generates typed decoders, encoders and dispatchers from FIX dictionaries"

dependencies {
    api(project(":turingfix-dictionary"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-dictionary")))
}

application {
    mainClass.set("io.turingfix.codegen.CodeGenerator")
    mainModule.set("io.turingfix.codegen")
}
