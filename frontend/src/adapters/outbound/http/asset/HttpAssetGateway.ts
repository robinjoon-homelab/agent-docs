import type { AssetGateway, UploadFile } from '../../../../application/asset/ports/AssetGateway';
import type { Asset } from '../../../../domain/asset/asset';
import { EXCALIDRAW_SCENE_MEDIA_TYPE } from '../../../../domain/asset/asset';
import type { HttpClient } from '../shared/httpClient';
import { segment } from '../shared/httpClient';
import { num, obj, str, strOr } from '../shared/json';

/** The stored file of an asset; only this adapter knows the HTTP route. */
function contentPath(assetId: string): string {
  return `/api/assets/${segment(assetId)}/content`;
}

export function toAsset(value: unknown): Asset {
  const source = obj(value, 'asset');
  const id = str(source, 'id');
  return {
    id,
    mediaType: str(source, 'mediaType'),
    size: num(source, 'size'),
    fileName: strOr(source, 'fileName', ''),
    contentUrl: strOr(source, 'contentUrl', contentPath(id)),
  };
}

export class HttpAssetGateway implements AssetGateway {
  private readonly http: HttpClient;

  constructor(http: HttpClient) {
    this.http = http;
  }

  async upload(spaceSlug: string, file: UploadFile): Promise<Asset> {
    const form = new FormData();
    form.append('file', file.data, file.name);
    return toAsset(await this.http.postForm(`/api/spaces/${segment(spaceSlug)}/assets`, form));
  }

  async importUrl(spaceSlug: string, url: string): Promise<Asset> {
    return toAsset(await this.http.post(`/api/spaces/${segment(spaceSlug)}/assets/import`, { url }));
  }

  async htmlSource(assetId: string, documentId?: string): Promise<string> {
    const value = obj(
      await this.http.get(
        `${documentId === undefined ? '/api' : `/api/documents/${segment(documentId)}`}/assets/${segment(assetId)}/source`,
      ),
      'HTML source',
    );
    return str(value, 'source');
  }

  async sceneSource(assetId: string, documentId: string): Promise<string> {
    const value = obj(
      await this.http.get(`/api/documents/${segment(documentId)}/assets/${segment(assetId)}/source`),
      'drawing scene',
    );
    return str(value, 'source');
  }

  templateSceneSource(assetId: string): Promise<string> {
    return this.http.getText(contentPath(assetId), EXCALIDRAW_SCENE_MEDIA_TYPE);
  }

  contentUrl(assetId: string, documentId?: string): string {
    return documentId === undefined
      ? contentPath(assetId)
      : `/api/documents/${segment(documentId)}/assets/${segment(assetId)}/content`;
  }
}
