package xyz.robinjoon.agentdocs.workspace.domain.document.history

import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId

// 블록 내용과 남은 블록 ID의 상대 순서를 비교한다. 지운 블록은 예전 바로 앞 블록 옆에 둔다.
object BlockDiff {
    fun between(
        before: List<Block>,
        after: List<Block>,
    ): List<BlockChange> {
        val oldById = before.associateBy { it.id }
        val newPositions = after.withIndex().associate { (index, block) -> block.id to index.toDouble() }
        val moved = movedIds(before, after)
        val present =
            after.mapNotNull { block ->
                val old = oldById[block.id]
                val kind = kindOf(old, block, moved) ?: return@mapNotNull null
                newPositions.getValue(block.id) to BlockChange(block.id, kind, old, block)
            }
        return (present + removed(before, newPositions)).sortedBy { it.first }.map { it.second }
    }

    // 앞에서부터 한 번 훑으며 마지막으로 본 남은 블록의 새 위치를 들고 간다. 지운 블록마다 앞쪽을 다시 거슬러 찾으면
    // 연속으로 지운 블록이 많을 때 제곱 시간이 든다. 같은 앞 블록을 둔 지운 블록끼리는 원래 순서를 지킨다.
    private fun removed(
        before: List<Block>,
        newPositions: Map<BlockId, Double>,
    ): List<Pair<Double, BlockChange>> {
        var anchor = -1.0
        val removed = ArrayList<Pair<Double, BlockChange>>()
        for (block in before) {
            val position = newPositions[block.id]
            if (position != null) {
                anchor = position
            } else {
                removed += (anchor + REMOVED_OFFSET) to BlockChange(block.id, BlockChangeKind.REMOVED, block, null)
            }
        }
        return removed
    }

    fun reordered(
        before: List<Block>,
        after: List<Block>,
    ): Boolean = movedIds(before, after).isNotEmpty()

    private fun kindOf(
        old: Block?,
        block: Block,
        moved: Set<BlockId>,
    ): BlockChangeKind? =
        when {
            old == null -> BlockChangeKind.ADDED
            old != block -> BlockChangeKind.MODIFIED
            block.id in moved -> BlockChangeKind.MOVED
            else -> null
        }

    private fun movedIds(
        before: List<Block>,
        after: List<Block>,
    ): Set<BlockId> {
        val older = before.map { it.id }
        val newer = after.map { it.id }
        val kept = older.toSet() intersect newer.toSet()
        val oldOrder = older.filter { it in kept }
        val newOrder = newer.filter { it in kept }
        return newOrder.filterIndexed { index, id -> id != oldOrder[index] }.toSet()
    }

    private const val REMOVED_OFFSET = 0.5
}
