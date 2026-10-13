#!/usr/bin/env kotlinr
// Run with Kotlin 2.4.21+ and JDK 25: kotlinr scripts/integration.main.kts

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

val repo = __FILE__.canonicalFile.parentFile.parentFile
val windows = System.getProperty("os.name").startsWith("Windows")

fun temporary(prefix: String, block: (File) -> Unit) {
    val directory = Files.createTempDirectory(repo.resolve("build").apply { mkdirs() }.toPath(), prefix).toFile()
    block(directory)
    directory.deleteRecursively()
}

fun write(root: File, path: String, text: String) {
    root.resolve(path).apply { parentFile.mkdirs(); writeText(text) }
}

fun copy(source: File, destination: File) {
    check(source.copyRecursively(destination, overwrite = true)) { "Could not copy $source to $destination" }
    if (!windows) {
        source.walkTopDown().filter { it.isFile && it.canExecute() }.forEach { file ->
            val target = if (source.isDirectory) destination.resolve(file.relativeTo(source)) else destination
            check(target.setExecutable(true, false)) { "Could not preserve executable permission: $target" }
        }
    }
}

data class CommandResult(val exitCode: Int, val output: String)
fun command(directory: File, arguments: List<String>, environment: Map<String, String?> = emptyMap(), timeout: Long = 600): CommandResult {
    val log = Files.createTempFile("ktc-command-", ".log").toFile()
    try {
        val process = ProcessBuilder(arguments).directory(directory).redirectErrorStream(true).redirectOutput(log).apply {
            environment.forEach { (key, value) -> if (value == null) environment().remove(key) else environment()[key] = value }
        }.start()
        try {
            check(process.waitFor(timeout, TimeUnit.SECONDS)) { "Timed out: $arguments\n${log.readText()}" }
            return CommandResult(process.exitValue(), log.readText())
        } finally {
            if (process.isAlive) {
                process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                process.destroyForcibly().waitFor()
            }
        }
    } finally { log.delete() }
}

fun toolchain(project: File, vararg arguments: String, succeeds: Boolean = true, diagnostic: String? = null): String {
    val wrapper = project.resolve(if (windows) "kotlin.bat" else "kotlin").absolutePath
    val invocation = if (windows) listOf("cmd.exe", "/c", wrapper) else listOf("sh", wrapper)
    val result = command(project, invocation + arguments)
    check((result.exitCode == 0) == succeeds) { "Unexpected exit ${result.exitCode}: ${arguments.toList()}\n${result.output}" }
    check(diagnostic == null || diagnostic in result.output) { "Missing diagnostic $diagnostic:\n${result.output}" }
    println("PASS: ${arguments.joinToString(" ")} (${if (succeeds) "success" else "expected failure"})")
    return result.output
}

temporary("spotless-integration-") { project ->
    for (name in listOf("kotlin", "kotlin.bat", "project.yaml", "plugins/spotless", "example")) {
        copy(repo.resolve(name), project.resolve(name))
    }
    toolchain(project, "check", "spotlessCheck", "-m", "example", diagnostic = "0 files updated")
    val source = project.resolve("example/src/Greeting.kt")
    val clean = source.readText()
    val dirty = clean.replace("/* Copyright 2026 Example */", "/* Copyright old */")
        .replace("fun greet", "\tfun greet").trimEnd() + "  \r\n\r\n"
    source.writeText(dirty)
    val markdown = project.resolve("example/README.md")
    markdown.writeText("# Example  \r\n\tText  ")
    val untouched = listOf("example/build/generated.kt", "example/nested/Child.kt", "example/ignored/Excluded.kt")
    untouched.forEach { write(project, it, "untouched  ") }
    write(project, "example/nested/module.yaml", "product: jvm/lib\n")
    val module = project.resolve("example/module.yaml")
    module.writeText(module.readText()
        .replace("    formats:", "    excludes: ['ignored/**']\n    formats:")
        .replace("'src/**/*.kt'", "'**/*.kt'"))
    toolchain(project, "check", "spotlessCheck", "-m", "example", succeeds = false, diagnostic = "requiring formatting")
    check(source.readText() == dirty) { "Check changed source" }
    toolchain(project, "build", "-m", "example")
    check(source.readText() == dirty) { "Build must never apply formatting" }
    toolchain(project, "do", "spotlessApply", "-m", "example", diagnostic = "2 files updated")
    check(source.readText() == clean.replace("fun greet", "    fun greet"))
    check(markdown.readText() == "# Example\n  Text\n")
    untouched.forEach { check(project.resolve(it).readText() == "untouched  ") { "Changed excluded $it" } }
    toolchain(project, "check", "spotlessCheck", "-m", "example", diagnostic = "0 files updated")
    toolchain(project, "do", "spotlessApply", "-m", "example", diagnostic = "0 files updated")

    // Cross-format preflight: a later broken header must not cause earlier text changes.
    markdown.writeText("dirty  ")
    val invalidSource = "fun noPackage() = Unit\n"
    source.writeText(invalidSource)
    module.writeText(module.readText().replace("      kotlin:", "      z-kotlin:").replace("      misc:", "      a-misc:"))
    toolchain(project, "do", "spotlessApply", "-m", "example", succeeds = false, diagnostic = "Unable to find delimiter")
    check(markdown.readText() == "dirty  ")
    check(source.readText() == invalidSource)
}
println("Spotless integration passed: YAML settings, check/apply, build isolation, idempotence, exclusions and error preflight.")
