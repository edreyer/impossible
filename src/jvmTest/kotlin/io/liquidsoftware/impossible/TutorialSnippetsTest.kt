package io.liquidsoftware.impossible

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps docs/tutorial honest: every `kotlin` code block in a chapter must appear, line for
 * line, in the tutorial test sources, which compile and run on every target. Indentation
 * is ignored, so a snippet may be lifted out of a class body; anything else that differs
 * fails here with the chapter and the snippet's first line.
 *
 * README.md and docs/reference.md are checked the same way, but only for blocks marked with a
 * `<!-- checked -->` line just before the fence; their code lives in the `readme` test packages.
 */
class TutorialSnippetsTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private val sources = listOf(
        "src/commonTest/kotlin/io/liquidsoftware/impossible/tutorial",
        "serialization/src/commonTest/kotlin/io/liquidsoftware/impossible/serialization/tutorial",
        "serialization/src/commonTest/kotlin/io/liquidsoftware/impossible/serialization/readme",
        "testing/src/commonTest/kotlin/io/liquidsoftware/impossible/testing/tutorial",
        "src/jvmTest/kotlin/io/liquidsoftware/impossible/readme",
        "src/commonTest/kotlin/io/liquidsoftware/impossible/recipes",
    )

    /** Recipes whose code is compiled; the others say in their first line that they are not. */
    private val compiledRecipes = listOf(File(root, "docs/recipes/normalize-then-parse.md"))

    @Test
    fun `every link between the pages leads to a page and a heading that exist`() {
        val pages = File(root, "docs").walk().filter { it.extension == "md" }.toList() +
            listOf("README.md", "CONTRIBUTING.md", "CHANGELOG.md", "RELEASING.md").map { File(root, it) }
        val broken = pages.flatMap { page ->
            links(page.readText()).filterNot { link -> leadsSomewhere(page, link) }.map { "${page.name}: $it" }
        }
        assertEquals(emptyList(), broken, "Links that lead nowhere")
    }

    private fun links(markdown: String): List<String> =
        Regex("""\]\(([^)\s]+)\)""").findAll(prose(markdown)).map { it.groupValues[1] }.filterNot { "://" in it }.toList()

    /** The text without its code blocks, which can hold what looks like a link or a heading. */
    private fun prose(markdown: String): String = markdown.replace(Regex("(?ms)^\\s*```.*?^\\s*```"), "")

    private fun leadsSomewhere(page: File, link: String): Boolean {
        val (path, heading) = link.substringBefore('#') to link.substringAfter('#', "")
        val target = if (path.isEmpty()) page else File(page.parentFile, path)
        return target.exists() && (heading.isEmpty() || heading in headings(target.readText()))
    }

    /** The anchors GitHub gives to headings: lower case, punctuation dropped, spaces as hyphens. */
    private fun headings(markdown: String): List<String> =
        Regex("(?m)^#+ (.+)$").findAll(prose(markdown)).map { match ->
            match.groupValues[1].lowercase().filter { it.isLetterOrDigit() || it in " -_" }.replace(' ', '-')
        }.toList()

    private fun normalized(lines: List<String>): String =
        lines.joinToString("\n", prefix = "\n", postfix = "\n") { it.trim() }

    private fun snippets(markdown: String, markedOnly: Boolean = false): List<List<String>> {
        val blocks = mutableListOf<List<String>>()
        var current: MutableList<String>? = null
        var previous = ""
        for (line in markdown.lines()) {
            val marked = !markedOnly || previous.trim() == "<!-- checked -->"
            previous = line
            when {
                current == null && line.trim() == "```kotlin" && marked -> current = mutableListOf()
                current != null && line.trim() == "```" -> {
                    blocks += current
                    current = null
                }
                current != null -> current += line
            }
        }
        return blocks
    }

    @Test
    fun `every kotlin snippet in the tutorial is compiled tutorial code`() {
        val code = sources
            .flatMap { File(root, it).walk().filter { file -> file.extension == "kt" }.toList() }
            .map { normalized(it.readLines()) }
        val chapters = File(root, "docs/tutorial")
            .listFiles { file -> file.extension == "md" }
            .orEmpty()
            .sortedBy { it.name } + compiledRecipes
        assertTrue(chapters.size >= 12, "Expected the tutorial chapters in docs/tutorial")
        assertTrue(code.isNotEmpty(), "Expected the tutorial sources")

        val missing = chapters.flatMap { chapter ->
            snippets(chapter.readText())
                .filter { snippet -> code.none { normalized(snippet) in it } }
                .map { snippet -> "${chapter.name}: ${snippet.firstOrNull { it.isNotBlank() }?.trim()}" }
        }
        assertEquals(emptyList(), missing, "Snippets that no tutorial source contains")
    }

    @Test
    fun `every checked kotlin snippet in the README and the reference is compiled code`() {
        val code = sources
            .flatMap { File(root, it).walk().filter { file -> file.extension == "kt" }.toList() }
            .map { normalized(it.readLines()) }
        val missing = listOf("README.md", "docs/reference.md").flatMap { page ->
            val checked = snippets(File(root, page).readText(), markedOnly = true)
            assertTrue(checked.isNotEmpty(), "Expected checked snippets in $page")
            checked
                .filter { snippet -> code.none { normalized(snippet) in it } }
                .map { snippet -> "$page: ${snippet.firstOrNull { it.isNotBlank() }?.trim()}" }
        }
        assertEquals(emptyList(), missing, "Marked snippets that no source contains")
    }
}
