package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.space.ExternalLink
import xyz.robinjoon.agentdocs.workspace.domain.space.SlugTakenException
import xyz.robinjoon.agentdocs.workspace.domain.space.Space
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceAddress
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceGuidance
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceLifecycle
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceProfile
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

class ExposedSpaceRepository : SpaceRepository {
    // ID는 무작위 UUID이므로, 고유 제약 위반은 다른 스페이스가 그 슬러그를 현재 슬러그나 이전 슬러그로 이미 쓰고
    // 있다는 뜻이다.
    override fun add(space: Space): Space {
        try {
            SpacesTable.insert {
                it[id] = space.id.value
                it[slug] = space.slug.value
                it[name] = space.profile.name
                it[description] = space.profile.description
                it[createdAt] = space.createdAt.utc()
                it[archivedAt] = space.lifecycle.archivedAt?.utc()
                it[agentGuideDocumentId] = space.guidance.guideDocumentId
                it[defaultRepository] = space.guidance.defaultRepository
            }
            writeChildren(space)
        } catch (exception: ExposedSQLException) {
            if (exception.isUniqueViolation()) throw SlugTakenException(space.slug, exception)
            throw exception
        }
        return spacesOf(selectById(space.id)).single()
    }

    // 이전 슬러그와 링크는 통째로 다시 쓴다. 둘 다 작은 목록이고 설정과 함께 바뀌기 때문이다.
    override fun update(space: Space): Space {
        try {
            val updated =
                SpacesTable.update({ SpacesTable.id eq space.id.value }) {
                    it[slug] = space.slug.value
                    it[name] = space.profile.name
                    it[description] = space.profile.description
                    it[archivedAt] = space.lifecycle.archivedAt?.utc()
                    it[agentGuideDocumentId] = space.guidance.guideDocumentId
                    it[defaultRepository] = space.guidance.defaultRepository
                }
            check(updated == 1) { "Space to update does not exist: ${space.id}" }
            SpaceFormerSlugsTable.deleteWhere { SpaceFormerSlugsTable.spaceId eq space.id.value }
            SpaceLinksTable.deleteWhere { SpaceLinksTable.spaceId eq space.id.value }
            writeChildren(space)
        } catch (exception: ExposedSQLException) {
            if (exception.isUniqueViolation()) throw SlugTakenException(space.slug, exception)
            throw exception
        }
        return spacesOf(selectById(space.id)).single()
    }

    override fun findById(id: SpaceId): Space? = spacesOf(selectById(id)).singleOrNull()

    override fun findBySlug(slug: SpaceSlug): Space? = idOf(slug)?.let { spacesOf(selectById(it)).singleOrNull() }

    override fun findBySlugForUpdate(slug: SpaceSlug): Space? = idOf(slug)?.let { spacesOf(selectById(it).forUpdate()).singleOrNull() }

    override fun findAll(): List<Space> = spacesOf(SpacesTable.selectAll().orderBy(SpacesTable.createdAt))

    override fun findByIds(ids: Set<SpaceId>): List<Space> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            spacesOf(SpacesTable.selectAll().where { SpacesTable.id inList ids.map { it.value } })
        }

    private fun idOf(slug: SpaceSlug): SpaceId? {
        val current =
            SpacesTable
                .select(SpacesTable.id)
                .where { SpacesTable.slug eq slug.value }
                .singleOrNull()
                ?.get(SpacesTable.id)
        val former =
            current ?: SpaceFormerSlugsTable
                .select(SpaceFormerSlugsTable.spaceId)
                .where { SpaceFormerSlugsTable.slug eq slug.value }
                .singleOrNull()
                ?.get(SpaceFormerSlugsTable.spaceId)
        return former?.let(::SpaceId)
    }

    private fun writeChildren(space: Space) {
        SpaceFormerSlugsTable.batchInsert(
            space.address.formerSlugs.withIndex(),
            shouldReturnGeneratedValues = false,
        ) { (position, former) ->
            this[SpaceFormerSlugsTable.slug] = former.value
            this[SpaceFormerSlugsTable.spaceId] = space.id.value
            this[SpaceFormerSlugsTable.position] = position
        }
        SpaceLinksTable.batchInsert(space.profile.links.withIndex(), shouldReturnGeneratedValues = false) { (position, link) ->
            this[SpaceLinksTable.spaceId] = space.id.value
            this[SpaceLinksTable.position] = position
            this[SpaceLinksTable.kind] = link.kind
            this[SpaceLinksTable.value] = link.value
        }
    }

    private fun selectById(id: SpaceId): Query = SpacesTable.selectAll().where { SpacesTable.id eq id.value }

    // 모든 스페이스의 이전 슬러그와 링크를 각각 쿼리 한 번으로 읽는다. 스페이스마다 쿼리를 두 번씩 보내지 않는다.
    private fun spacesOf(query: Query): List<Space> {
        val rows = query.toList()
        if (rows.isEmpty()) return emptyList()
        val ids = rows.map { it[SpacesTable.id] }
        val former =
            SpaceFormerSlugsTable
                .selectAll()
                .where { SpaceFormerSlugsTable.spaceId inList ids }
                .orderBy(SpaceFormerSlugsTable.position to SortOrder.ASC)
                .groupBy({ it[SpaceFormerSlugsTable.spaceId] }, { SpaceSlug(it[SpaceFormerSlugsTable.slug]) })
        val links =
            SpaceLinksTable
                .selectAll()
                .where { SpaceLinksTable.spaceId inList ids }
                .orderBy(SpaceLinksTable.position to SortOrder.ASC)
                .groupBy({ it[SpaceLinksTable.spaceId] }, { ExternalLink.of(it[SpaceLinksTable.kind], it[SpaceLinksTable.value]) })
        return rows.map { it.toSpace(former[it[SpacesTable.id]].orEmpty(), links[it[SpacesTable.id]].orEmpty()) }
    }

    private fun ResultRow.toSpace(
        former: List<SpaceSlug>,
        links: List<ExternalLink>,
    ): Space {
        val guidance = SpaceGuidance.of(this[SpacesTable.agentGuideDocumentId], this[SpacesTable.defaultRepository])
        val profile = SpaceProfile.of(this[SpacesTable.name], this[SpacesTable.description], links, guidance)
        return Space.restore(
            SpaceId(this[SpacesTable.id]),
            SpaceAddress.of(SpaceSlug(this[SpacesTable.slug]), former.toSet()),
            profile,
            SpaceLifecycle(this[SpacesTable.createdAt].toInstant(), this[SpacesTable.archivedAt]?.toInstant()),
        )
    }
}
