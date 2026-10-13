package io.heapy.ktc.plugins.spotless

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString

private val skippedDirectories = setOf(".git", ".gradle", ".gradle-cache", ".kotlin", ".amper", ".idea", "build", "node_modules")

internal fun sourceFiles(root: Path, includes: List<String>, excludes: List<String>): List<Path> {
    require(Files.isDirectory(root)) { "Module root is not a directory: $root" }
    require(includes.isNotEmpty()) { "Each Spotless format needs at least one include glob" }
    val includeMatchers = includes.map { glob(root, it) }
    val excludeMatchers = excludes.map { glob(root, it) }
    val files = mutableListOf<Path>()
    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
            if (dir != root && (dir.fileName.toString() in skippedDirectories || Files.exists(dir.resolve("module.yaml")) ||
                    excludeMatchers.any { it(root.relativize(dir)) })) {
                FileVisitResult.SKIP_SUBTREE
            } else {
                FileVisitResult.CONTINUE
            }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            val relative = root.relativize(file)
            if (attrs.isRegularFile && includeMatchers.any { it(relative) } && excludeMatchers.none { it(relative) }) files.add(file)
            return FileVisitResult.CONTINUE
        }
    })
    return files.sortedBy { root.relativize(it).invariantSeparatorsPathString }
}

private fun glob(root: Path, pattern: String): (Path) -> Boolean {
    require(pattern.isNotBlank() && !pattern.startsWith('/') && !pattern.contains('\\') &&
        !pattern.contains(':') && pattern.split('/').none { it == ".." }) {
        "Use a non-empty module-relative glob with '/' separators: $pattern"
    }
    val matcher = root.fileSystem.getPathMatcher("glob:$pattern")
    // Java **/ normally requires a directory; include root-level files as users expect.
    val rootMatcher = pattern.takeIf { it.startsWith("**/") }?.removePrefix("**/")
        ?.let { root.fileSystem.getPathMatcher("glob:$it") }
    return { path -> matcher.matches(path) || rootMatcher?.matches(path) == true }
}
