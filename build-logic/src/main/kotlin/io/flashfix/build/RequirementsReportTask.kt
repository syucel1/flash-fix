package io.flashfix.build

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Lists which tests claim which requirement IDs, based on @Requirement("...") annotations.
 * Deliberately dumb text scanning - good enough for a traceability table, no compiler needed.
 */
abstract class RequirementsReportTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputFile
    abstract val report: RegularFileProperty

    private val annotation = Regex("""@Requirement\(\s*\{?([^)}]*)}?\s*\)""")
    private val id = Regex("\"([A-Z]+-[A-Z]+-\\d+)\"")

    @TaskAction
    fun generate() {
        val byRequirement = sortedMapOf<String, MutableSet<String>>()
        sources.asFileTree.matching { include("**/*.java") }.forEach { file ->
            val text = file.readText()
            annotation.findAll(text).forEach { match ->
                id.findAll(match.groupValues[1]).forEach {
                    byRequirement.getOrPut(it.groupValues[1]) { sortedSetOf() }.add(file.nameWithoutExtension)
                }
            }
        }
        val out = report.get().asFile
        out.parentFile.mkdirs()
        out.writeText(buildString {
            appendLine("| Requirement | Tests |")
            appendLine("|---|---|")
            byRequirement.forEach { (req, tests) -> appendLine("| $req | ${tests.joinToString(", ")} |") }
        })
        logger.lifecycle("requirements report: ${byRequirement.size} requirements -> ${out}")
    }
}
