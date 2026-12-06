package xyz.robinjoon.agentdocs.workspace.domain.template

import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.TableBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.TableRow

internal object TemplateBlockCopy {
    fun freshIds(blocks: List<Block>): List<Block> {
        val occupied = blocks.flatMapTo(HashSet(), ::idsOf)

        fun next(): BlockId = generateSequence { BlockId.next() }.first(occupied::add)
        return blocks.map { block -> if (block is TableBlock) table(block, ::next) else block.withId(next()) }
    }

    private fun idsOf(block: Block): List<BlockId> =
        if (block is TableBlock) {
            listOf(block.id) + block.columns.map { it.id } + block.rows.map { it.id }
        } else {
            listOf(block.id)
        }

    private fun table(
        block: TableBlock,
        next: () -> BlockId,
    ): TableBlock =
        TableBlock.of(
            next(),
            block.columns.map { it.copy(id = next()) },
            block.rows.map { TableRow.of(next(), it.cells) },
        )
}
