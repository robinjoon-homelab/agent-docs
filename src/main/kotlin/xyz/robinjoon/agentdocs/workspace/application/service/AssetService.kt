package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.application.model.ActivitySubject
import xyz.robinjoon.agentdocs.workspace.application.model.AssetFile
import xyz.robinjoon.agentdocs.workspace.application.model.DownloadedImage
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedAsset
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedFile
import xyz.robinjoon.agentdocs.workspace.application.model.VerifiedImage
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.AssetNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.AssetUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.LegacyOperationException
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.AssetRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.AssetStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.RemoteImageSource
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.asset.Asset
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetOrigin
import xyz.robinjoon.agentdocs.workspace.domain.space.Space
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

// 업로드나 가져오기는 저마다 이름과 출처 주소를 가진 별도 첨부다. 같은 바이트는 해시 아래에 한 번만 두고, 내용이
// 같은 첨부가 함께 쓴다. 바이트는 행보다 먼저 저장소에 넣으므로 행 기록이 실패하면 아무도 쓰지 않는 사본이 남고,
// 재시도가 그 사본을 다시 쓴다. 같은 해시를 다른 요청이 막 쓰고 있을 수 있어, 실패해도 바이트를 지우지 않는다.
// 생성자가 internal인 이유는 검증기가 internal이라서다. 이 모듈의 설정만 서비스를 조립한다.
@Transactional(readOnly = true)
class AssetService internal constructor(
    private val spaces: SpaceRepository,
    private val assets: AssetRepository,
    private val store: AssetStore,
    private val attachments: AttachmentVerifier,
    private val remote: RemoteImageSource,
    private val journal: WriteJournal,
) : AssetUseCase {
    @Transactional
    override fun upload(
        context: WriteContext,
        space: SpaceSlug,
        file: UploadedFile,
        alt: String,
    ): UploadedAsset {
        journal.replayed(context, UPLOAD)?.let { return replay(context, it) }
        val target = writable(context.access, space)
        val image = attachments.verify(file)
        val content = AssetContent.of(image.mediaType, image.bytes)
        val asset = assetOf(target, content, originOf(context, image, Source(file.fileName, null)))
        // 롤백해도 저장한 바이트는 돌아오지 않으므로 행을 쓰기 직전에 넣는다.
        store.put(content.sha256, content.mediaType.mime, image.bytes)
        return kept(context, UPLOAD, asset, alt)
    }

    // 작업 기록 버킷을 잠가 읽으므로 쓰기 트랜잭션이어야 한다.
    @Transactional
    override fun replayedImport(
        context: WriteContext,
        space: SpaceSlug,
    ): UploadedAsset? {
        journal.replayed(context, IMPORT)?.let { return replay(context, it) }
        writable(context.access, space)
        return null
    }

    // 원격 이미지를 받는 동안 DB 연결을 잡지 않도록 트랜잭션 밖에서 돈다.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    override fun download(
        context: WriteContext,
        url: String,
    ): DownloadedImage {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw InvalidRequestException("an image address must start with http:// or https://")
        }
        val fetched =
            remote.fetch(url)
                ?: throw InvalidRequestException("could not download a public image from $url", "download it and upload the file")
        val image = attachments.image(fetched.bytes)
        val content = AssetContent.of(image.mediaType, image.bytes)
        val origin = originOf(context, image, Source(url.substringBefore('?').substringAfterLast('/'), url))
        store.put(content.sha256, content.mediaType.mime, image.bytes)
        return DownloadedImage(content, origin)
    }

    // 받는 사이 같은 opId의 다른 요청이 먼저 끝났으면 그 결과를 돌려줘, opId 하나에 첨부가 하나만 생긴다.
    @Transactional
    override fun keepImport(
        context: WriteContext,
        space: SpaceSlug,
        image: DownloadedImage,
        alt: String,
    ): UploadedAsset {
        journal.replayed(context, IMPORT)?.let { return replay(context, it) }
        val target = writable(context.access, space)
        val asset = assetOf(target, image.content, image.origin)
        return kept(context, IMPORT, asset, alt)
    }

    override fun content(
        access: Access,
        id: AssetId,
    ): AssetFile {
        val asset = assets.findById(id)?.takeIf { access.sees(it.spaceId) } ?: throw AssetNotFoundException(id)
        return AssetFile(asset, store.get(asset.content.sha256))
    }

    // 출처를 바이트보다 먼저 만들어, 이름이 잘못된 파일은 저장소에 아무것도 남기지 않고 거절한다.
    private fun originOf(
        context: WriteContext,
        image: VerifiedImage,
        source: Source,
    ): AssetOrigin {
        val name =
            source.fileName.substringAfterLast('\\').trim().take(AssetOrigin.MAX_FILE_NAME_LENGTH).ifBlank {
                "image.${image.mediaType.extension}"
            }
        return AssetOrigin(name, source.url, context.access.actor, journal.now())
    }

    private fun assetOf(
        space: Space,
        content: AssetContent,
        origin: AssetOrigin,
    ): Asset = Asset.upload(AssetId(UUID.randomUUID()), space.id, content, origin)

    // 행과 활동, 재시도 결과를 한 트랜잭션에 함께 남긴다.
    private fun kept(
        context: WriteContext,
        kind: String,
        asset: Asset,
        alt: String,
    ): UploadedAsset {
        val added = assets.add(asset)
        val subject = ActivitySubject(added.spaceId.value, null, null, null)
        journal.record(context, "asset.uploaded", subject, "첨부 업로드: ${added.origin.fileName}")
        journal.remember(context, OperationRecord(kind, added.id.value, null, assetAlt = alt))
        return UploadedAsset(added, alt)
    }

    private fun replay(
        context: WriteContext,
        record: OperationRecord,
    ): UploadedAsset {
        // 첨부는 옮겨질 수 있다. ID·바이트·출처는 그대로지만 접근 권한은 지금 속한 스페이스를 따른다.
        val id = AssetId(record.target)
        val asset =
            assets.findByIdForUpdate(id)?.takeIf { context.access.sees(it.spaceId) } ?: throw AssetNotFoundException("original upload")
        Permissions.require(context.access, asset.spaceId, Permission.EDIT, "uploading files")
        return UploadedAsset(asset, record.assetAlt ?: throw LegacyOperationException(record))
    }

    private fun writable(
        access: Access,
        slug: SpaceSlug,
    ): Space {
        val space = spaces.findBySlug(slug)?.takeIf { access.sees(it.id) } ?: throw SpaceNotFoundException(slug)
        Permissions.require(access, space.id, Permission.EDIT, "uploading files")
        return space
    }

    private companion object {
        const val UPLOAD = "asset.upload"
        const val IMPORT = "asset.import"
    }

    private data class Source(
        val fileName: String,
        val url: String?,
    )
}
