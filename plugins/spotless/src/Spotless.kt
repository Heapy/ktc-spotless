package io.heapy.ktc.plugins.spotless

import com.diffplug.spotless.Formatter
import com.diffplug.spotless.FormatterStep
import com.diffplug.spotless.LineEnding
import com.diffplug.spotless.generic.EndWithNewlineStep
import com.diffplug.spotless.generic.IndentStep
import com.diffplug.spotless.generic.LicenseHeaderStep
import com.diffplug.spotless.generic.TrimTrailingWhitespaceStep
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import org.jetbrains.amper.plugins.Configurable
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.TaskAction

@Configurable
interface SpotlessSettings {
    val formats: Map<String, SpotlessFormat>
    val excludes: List<String> get() = emptyList()
}

@Configurable
interface SpotlessFormat {
    val includes: List<String>
    val excludes: List<String> get() = emptyList()
    val licenseHeaderFile: String get() = ""
    val licenseHeaderDelimiter: String get() = "(?:@file:|package )"
    val trimTrailingWhitespace: Boolean get() = true
    val leadingTabsToSpaces: Boolean get() = true
    val spacesPerTab: Int get() = 4
    val endWithNewline: Boolean get() = true
    val lineEndings: String get() = "lf"
}

internal fun formatter(moduleDir: Path, settings: SpotlessFormat): Formatter {
    require(settings.spacesPerTab > 0) { "spacesPerTab must be positive" }
    val lineEnding = when (settings.lineEndings) {
        "lf" -> LineEnding.UNIX
        "crlf" -> LineEnding.WINDOWS
        "preserve" -> LineEnding.PRESERVE
        else -> error("lineEndings must be lf, crlf or preserve: ${settings.lineEndings}")
    }
    val steps = buildList<FormatterStep> {
        if (settings.licenseHeaderFile.isNotEmpty()) {
            require(settings.licenseHeaderDelimiter.isNotBlank()) { "licenseHeaderDelimiter must not be blank" }
            val header = Files.readString(moduleDir.resolve(settings.licenseHeaderFile))
            add(LicenseHeaderStep.headerDelimiter(header, settings.licenseHeaderDelimiter).build())
        }
        if (settings.trimTrailingWhitespace) add(TrimTrailingWhitespaceStep.create())
        if (settings.leadingTabsToSpaces) add(IndentStep.Type.SPACE.create(settings.spacesPerTab))
        if (settings.endWithNewline) add(EndWithNewlineStep.create())
    }
    return Formatter.builder()
        .encoding(Charsets.UTF_8)
        .lineEndingsPolicy(lineEnding.createPolicy())
        .steps(steps)
        .build()
}

private fun Formatter.format(text: String, file: Path): String =
    computeLineEndings(compute(LineEnding.toUnix(text), file.toFile()), file.toFile())

internal fun runSpotless(moduleDir: Path, settings: SpotlessSettings, apply: Boolean) {
    require(settings.formats.isNotEmpty()) { "Configure at least one Spotless format with includes" }
    data class Update(val file: Path, val text: String)
    val updates = mutableListOf<Update>()
    val owners = mutableMapOf<Path, String>()
    val violations = mutableListOf<String>()
    for ((name, format) in settings.formats.toSortedMap()) {
        require(name.isNotBlank()) { "Spotless format names must not be blank" }
        val files = sourceFiles(moduleDir, format.includes, settings.excludes + format.excludes)
        formatter(moduleDir, format).use { engine ->
            for (file in files) {
                val relative = moduleDir.relativize(file).invariantSeparatorsPathString
                val previousOwner = owners.putIfAbsent(file, name)
                require(previousOwner == null) { "$relative belongs to both '$previousOwner' and '$name'; use disjoint includes/excludes" }
                val original = Files.readString(file)
                val formatted = try {
                    engine.format(original, file).also { result ->
                        check(engine.format(result, file) == result) { "Formatting did not converge" }
                    }
                } catch (error: Exception) {
                    throw IllegalStateException("Spotless '$name' failed for $relative: ${error.message}", error)
                }
                if (formatted != original) {
                    val oldLines = original.lines()
                    val newLines = formatted.lines()
                    val firstDifference = (0 until maxOf(oldLines.size, newLines.size))
                        .firstOrNull { oldLines.getOrNull(it) != newLines.getOrNull(it) }
                    violations += "$relative:${(firstDifference ?: 0) + 1} [$name]"
                    updates += Update(file, formatted)
                }
            }
        }
        println("Spotless '$name': ${files.size} files checked")
    }
    check(apply || violations.isEmpty()) {
        "Spotless found ${violations.size} file(s) requiring formatting:\n" + violations.joinToString("\n") +
            "\nRun './kotlin do spotlessApply' to apply fixes."
    }
    // Compute all formats before writing: bad headers or overlapping groups cannot cause partial formatting.
    if (apply) for (update in updates) Files.writeString(update.file, update.text)
    println("Spotless: ${owners.size} files checked; ${if (apply) updates.size else 0} files updated")
}

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun checkSources(
    @Input(inferTaskDependency = false) moduleDir: Path,
    settings: SpotlessSettings,
) {
    runSpotless(moduleDir, settings, apply = false)
}

// Source mutation is an explicit command, never a generated output or a compilation dependency.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun applyFormatting(
    @Input(inferTaskDependency = false) moduleDir: Path,
    settings: SpotlessSettings,
) {
    runSpotless(moduleDir, settings, apply = true)
}
