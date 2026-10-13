package io.heapy.ktc.plugins.spotless

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SpotlessTest {
    private fun temporary(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("ktc-spotless-test")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun write(root: Path, path: String, text: String): Path = root.resolve(path).also {
        Files.createDirectories(it.parent)
        Files.writeString(it, text)
    }

    private fun settings(vararg formats: Pair<String, SpotlessFormat>, excludes: List<String> = emptyList()): SpotlessSettings =
        object : SpotlessSettings {
            override val formats = formats.toMap()
            override val excludes = excludes
        }

    private fun format(vararg includes: String, header: String = ""): SpotlessFormat = object : SpotlessFormat {
        override val includes = includes.toList()
        override val licenseHeaderFile = header
    }

    @Test
    fun checkIsReadOnlyAndApplyUsesSpotlessStepsIdempotently() = temporary { root ->
        write(root, "header.txt", "/* Copyright 2026 Example */\n\n")
        val original = "/* Copyright old */\r\n\r\n@file:Suppress(\"unused\")\r\npackage sample\r\n\tval answer = 42  \r\n\r\n"
        val source = write(root, "src/Main.kt", original)
        val config = settings("kotlin" to format("**/*.kt", header = "header.txt"))
        val failure = assertFailsWith<IllegalStateException> { checkSources(root, config) }
        assertTrue(failure.message.orEmpty().contains("src/Main.kt:1 [kotlin]"))
        assertEquals(original, Files.readString(source))
        applyFormatting(root, config)
        val expected = "/* Copyright 2026 Example */\n\n@file:Suppress(\"unused\")\npackage sample\n    val answer = 42\n"
        assertEquals(expected, Files.readString(source))
        checkSources(root, config)
        applyFormatting(root, config)
        assertEquals(expected, Files.readString(source))
    }

    @Test
    fun discoveryOwnsOnlyIncludedFilesAndSkipsNestedModules() = temporary { root ->
        for (path in listOf("Main.kt", "src/Main.kt", "src/generated/Generated.kt", "build/Generated.kt", ".kotlin/Cache.kt",
            "child/Child.kt", "vendor/External.kt", "unselected.txt", "README.md", "docs/README.md", "publish.sh")) {
            write(root, path, "unchanged")
        }
        write(root, "child/module.yaml", "product: jvm/lib\n")
        val found = sourceFiles(root, listOf("**/*.kt", "**/*.md", "**/*.sh"), listOf("**/generated/**", "vendor", "publish.sh"))
            .map { root.relativize(it).invariantSeparatorsPathString }
        assertEquals(listOf("Main.kt", "README.md", "docs/README.md", "src/Main.kt"), found)
    }

    @Test
    fun doesNotFollowSymbolicLinks() = temporary { root ->
        // Windows hosted runners do not guarantee the privilege needed to create symbolic links.
        if (!System.getProperty("os.name").startsWith("Windows")) {
            temporary { outside ->
                val file = write(outside, "External.kt", "untouched  ")
                Files.createSymbolicLink(root.resolve("linked.kt"), file)
                Files.createSymbolicLink(root.resolve("linked-directory"), outside)
                assertTrue(sourceFiles(root, listOf("**/*.kt"), emptyList()).isEmpty())
                applyFormatting(root, settings("kotlin" to format("**/*.kt")))
                assertEquals("untouched  ", Files.readString(file))
            }
        }
    }

    @Test
    fun badLicenseDelimiterCannotPartiallyApplyOtherFormats() = temporary { root ->
        val text = write(root, "README.md", "dirty  ")
        val source = write(root, "Main.kt", "fun noPackage() = Unit\n")
        write(root, "header.txt", "/* Copyright */\n\n")
        val config = settings("a-text" to format("**/*.md"), "z-kotlin" to format("**/*.kt", header = "header.txt"))
        val error = assertFailsWith<IllegalStateException> { applyFormatting(root, config) }
        assertTrue(error.message.orEmpty().contains("Main.kt"))
        assertEquals("dirty  ", Files.readString(text))
        assertEquals("fun noPackage() = Unit\n", Files.readString(source))
    }

    @Test
    fun respectsPerFormatLineEndingsAndDisabledSteps() = temporary { root ->
        val source = write(root, "README.md", "\tvalue  \r\nsecond  \r\n")
        val preserve = object : SpotlessFormat {
            override val includes = listOf("**/*.md")
            override val lineEndings = "preserve"
            override val spacesPerTab = 2
        }
        applyFormatting(root, settings("text" to preserve))
        assertEquals("  value\r\nsecond\r\n", Files.readString(source))
        checkSources(root, settings("text" to preserve))
        val disabled = object : SpotlessFormat {
            override val includes = listOf("**/*.md")
            override val trimTrailingWhitespace = false
            override val leadingTabsToSpaces = false
            override val endWithNewline = false
            override val lineEndings = "crlf"
        }
        Files.writeString(source, "\tvalue  \nsecond  ")
        applyFormatting(root, settings("text" to disabled))
        assertEquals("\tvalue  \r\nsecond  ", Files.readString(source))
    }

    @Test
    fun rejectsOverlappingFormatsBeforeWriting() = temporary { root ->
        val source = write(root, "README.md", "dirty  ")
        val error = assertFailsWith<IllegalArgumentException> {
            applyFormatting(root, settings("a" to format("**/*.md"), "b" to format("README.md")))
        }
        assertTrue(error.message.orEmpty().contains("belongs to both"))
        assertEquals("dirty  ", Files.readString(source))
    }

    @Test
    fun rejectsInvalidSettingsAndGlobs() = temporary { root ->
        assertFailsWith<IllegalArgumentException> { checkSources(root, settings()) }
        for (pattern in listOf("", "/outside/*.kt", "../*.kt", "src\\*.kt", "C:/*.kt")) {
            assertFailsWith<IllegalArgumentException> { sourceFiles(root, listOf(pattern), emptyList()) }
        }
        val invalid = object : SpotlessFormat {
            override val includes = listOf("**/*.md")
            override val spacesPerTab = 0
        }
        assertFailsWith<IllegalArgumentException> { applyFormatting(root, settings("text" to invalid)) }
    }
}
