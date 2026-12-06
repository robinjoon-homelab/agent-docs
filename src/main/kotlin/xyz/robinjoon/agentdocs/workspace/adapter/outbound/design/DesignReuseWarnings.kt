package xyz.robinjoon.agentdocs.workspace.adapter.outbound.design

import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.DesignValidationWarning
import java.util.IdentityHashMap

internal class DesignReuseWarnings {
    private val shapes = HashMap<LayerShape, Int>()
    private val layers = LinkedHashMap<Int, Sites>()
    private val components = LinkedHashMap<Int, Sites>()
    private val componentSites = ArrayList<Site>()
    private val usedComponents = HashSet<String>()
    private val overrides = LinkedHashMap<Pair<String, JsonNode>, Sites>()

    fun collect(document: JsonNode): List<DesignValidationWarning> {
        document.path("blocks").forEach(::indexBlock)
        val repeated = layers.values.asSequence().filter { it.count > 1 }
        val matches = layers.asSequence().filter { it.key in components }
        val duplicates = components.values.asSequence().filter { it.count > 1 }
        val unused = componentSites.asSequence().filter { it.owner !in usedComponents }
        val declared = componentSites.mapTo(HashSet()) { it.owner }
        val variants = overrides.asSequence().filter { it.key.first in declared && it.value.count > 1 }
        return bounded("repeatedStructure", repeated) { it.warning("repeatedStructure", "부품으로 만들 수 있는 반복 구조") } +
            bounded("useComponent", matches) { (shape, sites) ->
                sites.warning("useComponent", "인스턴스로 재사용할 부품 원본 ${components.getValue(shape).first.label}")
            } +
            bounded("duplicateComponent", duplicates) { it.warning("duplicateComponent", "같은 구조의 부품 원본") } +
            bounded("unusedComponent", unused) { it.warning("unusedComponent", "사용하는 인스턴스가 없는 부품 원본 ${it.label}") } +
            bounded("repeatedOverride", variants) { (key, sites) -> variantWarning(key.first, key.second, sites) }
    }

    private fun indexBlock(block: JsonNode) {
        val nodes = DesignGraphNodes.ownedBy(block).toList()
        if (nodes.isEmpty()) return
        val owner = block.designString("id")
        val component = block.designString("kind") == "component"
        val root = block.get("root")
        val nodeShapes = IdentityHashMap<JsonNode, Int>()
        // Intern child shapes first so comparing a parent never walks the full subtree again.
        for (node in nodes.asReversed()) {
            val site = Site(owner, node.designString("id"))
            val shape = node.shape(nodeShapes)
            val signature = shapes.getOrPut(shape) { shapes.size }
            nodeShapes[node] = signature
            if (shape.kind == "instance") indexInstance(node, site)
            if (!component && shape.kind != "instance") layers.record(signature, site)
        }
        if (component && root != null) {
            val site = Site(owner, root.designString("id"))
            componentSites.add(site)
            components.record(nodeShapes.getValue(root), site)
        }
    }

    private fun indexInstance(
        node: JsonNode,
        site: Site,
    ) {
        val reference = node.path("component").stringValue(null) ?: return
        usedComponents.add(reference)
        node.path("overrides").toSet().forEach { overrides.record(reference to it, site) }
    }

    private fun JsonNode.shape(childShapes: Map<JsonNode, Int>): LayerShape =
        LayerShape(
            designString("kind"),
            path("style").declaredKeys() + styleFields.filter(::has),
            propertyGroups(),
            designChildren().map(childShapes::getValue).toList(),
            path("slots").values().groupingBy { slot -> slot.values().map(childShapes::getValue) }.eachCount(),
        )

    // Compare declared property names, keeping token references and other structured values opaque.
    private fun JsonNode.propertyGroups(): List<Set<String>> {
        val style = path("style")
        val border = style.path("border")
        return styleGroups.map { path(it).declaredKeys() } +
            listOf(style.path("text").declaredKeys(), border.declaredKeys()) +
            borderSides.map { border.path(it).declaredKeys() }
    }

    private fun variantWarning(
        component: String,
        override: JsonNode,
        sites: Sites,
    ): DesignValidationWarning {
        val target = override.path("target").designString("node").take(MAX_LABEL_LENGTH)
        val fields =
            override
                .path("fields")
                .declaredKeys()
                .sorted()
                .joinToString(", ")
                .ifEmpty { override.designString("path") }
                .ifEmpty { override.designString("collection") }
                .ifEmpty { override.designString("op") }
        val origin = "${component.take(MAX_LABEL_LENGTH)}/$target"
        val message = "부품 ${origin}의 같은 덮어쓰기($fields)가 반복됩니다. 부품 변형을 검토하세요"
        return sites.warning("repeatedOverride", message)
    }

    private fun <T> bounded(
        code: String,
        candidates: Sequence<T>,
        warning: (T) -> DesignValidationWarning,
    ): List<DesignValidationWarning> {
        val examples = candidates.iterator()
        val results =
            examples
                .asSequence()
                .take(MAX_EXAMPLES)
                .map(warning)
                .toList()
        val omitted = examples.asSequence().count()
        if (omitted == 0) return results
        return results + DesignValidationWarning(results.first().designId, code, "같은 유형의 경고 ${omitted}건을 더 찾았습니다.")
    }

    private fun <K> MutableMap<K, Sites>.record(
        key: K,
        site: Site,
    ) {
        val sites = this[key]
        if (sites == null) put(key, Sites(site)) else sites.add(site)
    }

    private fun JsonNode.declaredKeys(): Set<String> = if (isObject && !isEmpty) propertyNames().toSet() else emptySet()

    private data class LayerShape(
        val kind: String,
        val styles: Set<String>,
        val groups: List<Set<String>>,
        val children: List<Int>,
        val slots: Map<List<Int>, Int>,
    )

    private data class Site(
        val owner: String,
        val node: String,
    ) {
        val label: String get() = "${owner.take(MAX_LABEL_LENGTH)}/${node.take(MAX_LABEL_LENGTH)}"

        fun warning(
            code: String,
            detail: String,
        ) = DesignValidationWarning(owner, code, detail)
    }

    private class Sites(
        val first: Site,
    ) {
        var count = 1
            private set
        private var second: Site? = null

        fun add(site: Site) {
            count++
            if (second == null) second = site
        }

        fun warning(
            code: String,
            message: String,
        ): DesignValidationWarning {
            val examples = listOfNotNull(first, second).joinToString(", ") { it.label }
            return first.warning(code, "$message (${count}곳, $examples)")
        }
    }

    private companion object {
        const val MAX_EXAMPLES = 5
        const val MAX_LABEL_LENGTH = 80
        val styleGroups = listOf("layout", "size", "margin", "cell", "flexItem", "position", "localTransform")
        val styleFields = listOf("boxSizing", "alignSelf", "aspectRatio", "clipContent", "sharedStyle")
        val borderSides = listOf("top", "right", "bottom", "left")
    }
}
