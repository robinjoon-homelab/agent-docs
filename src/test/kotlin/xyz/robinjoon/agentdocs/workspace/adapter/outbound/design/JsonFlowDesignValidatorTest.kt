package xyz.robinjoon.agentdocs.workspace.adapter.outbound.design

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import xyz.robinjoon.agentdocs.workspace.domain.document.InvalidDocumentException
import java.time.Duration
import java.util.zip.GZIPInputStream

class JsonFlowDesignValidatorTest {
    private val mapper = JsonMapper.builder().build()
    private val validator = JsonFlowDesignValidator(mapper)

    @Test
    fun `accepted unknown tokens carry their owning design block`() {
        val node = """{"kind":"text","id":"note","text":"메모","style":{"text":{"color":{"token":"gone"}}}}"""
        val warning = validator.validate(document(node)).single()
        assertThat(warning.designId).isEqualTo("screen")
        assertThat(warning.code).isEqualTo("missingToken")
        assertThat(warning.detail).isEqualTo("gone")
    }

    @Test
    fun `warns for repeated inline structures and component sources while accepting unchanged or restored content`() {
        val first = """{"kind":"text","id":"label","text":"Save","style":{"text":{"color":"#345"}}}"""
        val second = """{"kind":"text","id":"title","text":"Cancel","style":{"text":{"color":{"token":"accent"}}}}"""
        val unique = """{"kind":"text","id":"heading","text":"Intro","style":{"text":{"size":20}}}"""
        val box = """{"kind":"box","id":"raw","layout":{"mode":"free"},"children":[$first,$second,$unique]}"""
        val badge = component("badge", first)
        val badgeCopy = component("badge-copy", second)
        val card = component("card", "$first,$second,$unique")
        val instance = """{"kind":"instance","id":"placed","component":"badge"}"""
        val source = document("$box,$instance", badge, badgeCopy, card)
        val revised = source.replace("Cancel", "Continue")
        val expectedCodes = setOf("repeatedStructure", "useComponent", "duplicateComponent", "unusedComponent")

        val warnings = validator.validate(source).filterNot { it.code == "missingToken" }
        assertThat(warnings.map { it.code }.toSet()).isEqualTo(expectedCodes)
        assertThat(warnings.single { it.code == "repeatedStructure" }.detail).contains("screen/label", "screen/title")
        assertThat(warnings.single { it.code == "useComponent" }.detail).contains("screen/raw", "card/root")
        assertThat(warnings.single { it.code == "duplicateComponent" }.detail).contains("badge/root", "badge-copy/root")
        assertThat(warnings.filter { it.code == "unusedComponent" }.map { it.designId }).containsExactly("badge-copy", "card")
        assertThat(validator.validate(source, source).filterNot { it.code == "missingToken" }).isEqualTo(warnings)
        assertThat(validator.validate(revised, source).filterNot { it.code == "missingToken" }).isEqualTo(warnings)
        assertThat(validator.validate(source, revised).filterNot { it.code == "missingToken" }).isEqualTo(warnings)
    }

    @Test
    fun `recommends a variant for an identical override on separate instances of the same component`() {
        val label = """{"kind":"text","id":"label","text":"Default"}"""
        val override = """{"op":"set","target":{"owner":"badge","node":"label"},"fields":{"text":"Featured"}}"""
        val first = """{"kind":"instance","id":"first","component":"badge","overrides":[$override]}"""
        val second = first.replace("first", "second")
        val third = first.replace("first", "third").replace("Featured", "Other")
        val badge = component("badge", label)

        val warning = validator.validate(document("$first,$second,$third", badge)).single()

        assertThat(warning.code).isEqualTo("repeatedOverride")
        assertThat(warning.designId).isEqualTo("screen")
        assertThat(warning.detail).contains("badge/label", "부품 변형", "screen/first", "screen/second").doesNotContain("third", "Featured")
        assertThat(validator.validate(document("$first,$third", badge))).isEmpty()
    }

    @Test
    fun `groups unused sources and limits examples for a document with 26383 blocks`() {
        val sources = (1..26_381).map { component("badge-$it", "") }.toTypedArray()
        val source = mapper.readTree(document("", *sources))

        val warnings = DesignReuseWarnings().collect(source)

        assertThat(warnings.filter { it.code == "unusedComponent" }).hasSize(6)
        assertThat(warnings.last().detail).contains("26376")
        assertThat(warnings.single { it.code == "duplicateComponent" }.detail).contains("26381", "badge-1/root", "badge-2/root")
    }

    @ParameterizedTest
    @ValueSource(strings = ["view", "edit", "dialog"])
    fun `accepts the sources used to validate the sixteen design artboards`(fixture: String) {
        val stream = requireNotNull(javaClass.getResourceAsStream("/flow-design/$fixture.v4.json.gz"))
        val document = GZIPInputStream(stream).bufferedReader().use { it.readText() }

        assertThatCode { validator.validate(document) }.doesNotThrowAnyException()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"kind":"text","id":"mark","text":"save","script":"unused"}""",
            """{"kind":"image","id":"mark","asset":"https://example.com/photo","alt":"photo"}""",
            """{"kind":"icon","id":"mark","icon":{"svgAsset":"data:image/svg+xml,invalid"}}""",
            """{"kind":"text","id":"mark","text":"save","style":{"fill":"url(https://example.com/photo)"}}""",
            """{"kind":"text","id":"mark","text":"save","style":{"text":{"font":{"local":"https://example.com/font"}}}}""",
        ],
    )
    fun `rejects unknown behavior and external resources at the offending design node`(node: String) {
        assertThatThrownBy { validator.validate(document(node)) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessageContaining("/blocks/1/root/children/0")
            .hasMessageContaining("mark")
    }

    @Test
    fun `literal text can describe markup and links without becoming an executable resource`() {
        val inert = """{"kind":"text","id":"message","text":"<example> https://example.com/guide </example>"}"""

        assertThatCode { validator.validate(document(inert)) }.doesNotThrowAnyException()
    }

    @Test
    fun `state entry is optional and must be a string when provided`() {
        val state = """{"kind":"state","id":"working","screen":"screen","name":"Working","changes":[]}"""
        val previous = document("").dropLast(2) + ",$state]}"
        val current = previous.replace(""""changes":[]""", """"changes":[],"entry":"Save button"""")

        assertThat(validator.validate(previous)).isEmpty()
        assertThat(validator.validate(current, previous)).isEmpty()
        assertThatThrownBy { validator.validate(current.replace(""""Save button"""", "42"), previous) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessageContaining("/blocks/2")
    }

    @Test
    fun `rejects coordinates outside the finite rendering range`() {
        val node = """{"kind":"text","id":"mark","text":"hello","position":{"mode":"absolute","x":{"start":1e309},"y":{"start":0}}}"""
        assertThatThrownBy { validator.validate(document(node)) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessageContaining("finite")
    }

    @Test
    fun `a different document cannot supply the history used to check orphaned references`() {
        val current = document("""{"kind":"text","id":"mark","text":"hello"}""")
        assertThatThrownBy { validator.validate(current, current.replace("\"doc\"", "\"other\"")) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessageContaining("same document")
    }

    @Test
    fun `rejects duplicate JSON keys and trailing JSON values`() {
        val duplicate = """{"kind":"text","id":"a","id":"b","text":"text"}"""
        assertThatThrownBy { validator.validate(document(duplicate)) }.isInstanceOf(InvalidDocumentException::class.java)
        assertThatThrownBy { validator.validate(document(duplicate.replace(""""id":"a",""", "")) + " {}") }
            .isInstanceOf(InvalidDocumentException::class.java)
    }

    @Test
    fun `validates deeply nested design trees and their state patches within a bounded time`() {
        val depth = 40
        var tree = """{"kind":"text","id":"leaf","text":"a"}"""
        for (level in 1..depth) {
            tree =
                """{"kind":"box","id":"b$level","layout":{"mode":"column"},"children":[$tree,{"kind":"text","id":"s$level","text":"b"}]}"""
        }
        val patch = """{"op":"set","target":{"owner":"screen","node":"b$depth"},"fields":{"name":"outer"}}"""
        val state = """{"kind":"state","id":"busy","screen":"screen","name":"Busy","changes":[$patch]}"""
        val source = document(tree).dropLast(2) + ",$state]}"
        val invalid = source.replace(""""id":"leaf","text":"a"""", """"id":"leaf","text":"a","children":[]""")

        // Validation used to grow about threefold per nesting level, so a regression cannot finish in this budget.
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThat(validator.validate(source).map { it.code }).containsExactly("repeatedStructure")
            assertThatThrownBy { validator.validate(invalid) }
                .isInstanceOf(InvalidDocumentException::class.java)
                .hasMessage("invalid flow-design v4 schema at /blocks/1/root/children/0${"/children/0".repeat(depth)} (text leaf)")
        }
    }

    @ParameterizedTest
    @MethodSource("malformedChildren")
    fun `rejects malformed design children at the same location`(
        node: String,
        location: String,
    ) {
        assertThatThrownBy { validator.validate(document(node)) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessage("invalid flow-design v4 schema at /blocks/1/root/children/0$location")
    }

    @ParameterizedTest
    @ValueSource(strings = ["box", "text", "icon", "image", "instance", "shape", "vector", "group", "boolean", "mask", "slot", "repeat"])
    fun `applies the definition of each child kind`(kind: String) {
        assertThatThrownBy { validator.validate(document("""{"kind":"$kind","id":"mark","unknown":1}""")) }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessage("invalid flow-design v4 schema at /blocks/1/root/children/0 ($kind mark)")
    }

    @ParameterizedTest
    @MethodSource("malformedBlocks")
    fun `rejects malformed design blocks at the same location`(
        block: String,
        label: String,
    ) {
        assertThatThrownBy { validator.validate(document("").dropLast(2) + ",$block]}") }
            .isInstanceOf(InvalidDocumentException::class.java)
            .hasMessage("invalid flow-design v4 schema at /blocks/2 ($label)")
    }

    private fun document(
        node: String,
        vararg blocks: String,
    ): String =
        """{"id":"doc","blocks":[{"kind":"settings","id":"cfg","modelVersion":4,"frame":"phone","idPrefix":"F","nextScreen":2},""" +
            """{"id":"screen","kind":"screen","code":"F-01","name":"screen",""" +
            """"root":{"kind":"box","id":"root","layout":{"mode":"free"},"children":[$node]}}""" +
            blocks.joinToString("") { ",$it" } + "]}"

    private fun component(
        id: String,
        children: String,
    ): String =
        """{"kind":"component","id":"$id","name":"$id","props":[],""" +
            """"root":{"kind":"box","id":"root","layout":{"mode":"free"},"children":[$children]}}"""

    companion object {
        @JvmStatic
        fun malformedChildren(): List<Arguments> =
            listOf(
                Arguments.of("""{"id":"mark","text":"save"}""", " ( mark)"),
                Arguments.of("""{"kind":"nope","id":"mark"}""", " (nope mark)"),
                Arguments.of("""{"kind":1,"id":"mark"}""", " (1 mark)"),
                Arguments.of(""""mark"""", " ( )"),
                Arguments.of("""[{"kind":"text","id":"mark","text":"save"}]""", " ( )"),
                Arguments.of("null", " ( )"),
                Arguments.of("""{"kind":"text","id":"mark"}""", " (text mark)"),
                Arguments.of("""{"kind":"text","id":"mark","text":"save","children":[]}""", " (text mark)"),
                Arguments.of("""{"kind":"group","id":"mark","children":[],"fallback":[]}""", " (group mark)"),
                Arguments.of("""{"kind":"slot","id":"mark","prop":"footer"}""", " (slot mark)"),
                Arguments.of("""{"kind":"repeat","id":"mark","items":{"prop":"rows"},"template":[],"fallback":[]}""", " (repeat mark)"),
                Arguments.of(
                    """{"kind":"box","id":"a","layout":{"mode":"free"},"children":[{"kind":"mask","id":"b","mode":"alpha",""" +
                        """"source":{"kind":"text","id":"c","text":"m"},"children":[{"kind":"group","id":"mark"}]}]}""",
                    "/children/0/children/0 (group mark)",
                ),
                Arguments.of(
                    """{"kind":"slot","id":"a","prop":"footer","fallback":[{"kind":"repeat","id":"b","items":{"prop":"rows"},""" +
                        """"template":[{"kind":"text","id":"mark","text":"save","layout":{"mode":"free"}}]}]}""",
                    "/fallback/0/template/0 (text mark)",
                ),
                Arguments.of(
                    """{"kind":"boolean","id":"a","operation":"union","operands":[{"kind":"group","id":"b","children":[]},""" +
                        """{"kind":"group","id":"c","children":[{"kind":"text","id":"mark"}]}]}""",
                    "/operands/1/children/0 (text mark)",
                ),
            )

        @JvmStatic
        fun malformedBlocks(): List<Arguments> =
            listOf(
                Arguments.of("""{"id":"extra","name":"no kind"}""", " extra"),
                Arguments.of("""{"kind":"page","id":"extra"}""", "page extra"),
                Arguments.of("""{"kind":"tokens","id":"extra","entries":[],"root":$EMPTY_BOX}""", "tokens extra"),
                Arguments.of(
                    """{"kind":"screen","id":"extra","code":"F-02","name":"note","frame":"note","root":$EMPTY_BOX}""",
                    "screen extra",
                ),
                Arguments.of("""{"kind":"screen","id":"extra","code":"F-02","name":"missing root"}""", "screen extra"),
                Arguments.of(
                    """{"kind":"state","id":"extra","screen":"screen","name":"Busy","changes":[],"frame":"note"}""",
                    "state extra",
                ),
            )

        private const val EMPTY_BOX = """{"kind":"box","id":"r","layout":{"mode":"free"},"children":[]}"""
    }
}
