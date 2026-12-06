package xyz.robinjoon.agentdocs.workspace.domain

enum class LibraryScope(
    val wire: String,
) {
    SPACE("space"),
    GLOBAL("global"),
    ;

    fun spaceId(current: SpaceId): SpaceId? = if (this == GLOBAL) null else current
}
