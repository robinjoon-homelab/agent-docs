import type { Space } from '../../../../../domain/space/space';
import { useCallback, useLayoutEffect, useRef, useState } from 'react';
import type { AgentDocument } from '../../../../../domain/document/document';
import type { RevocationReason } from '../../../../../domain/document/documentEvents';
import { canEdit, effectivePermission, type Permission } from '../../../../../domain/space/permission';
import { isApiError, isNotVisible } from '../../../../../application/shared/ports/errors';
import type { RemoteRead } from '../../../../../application/document/editorSession';

type AccessSession = {
  setWritable(writable: boolean): void;
  refreshRemote(read?: RemoteRead): Promise<void>;
  getState(): { readonly status: string };
};
type AccessState = {
  permission: Permission | null;
  revoked: RevocationReason | null;
  generation: number;
  basisReady: boolean;
  needsRecovery: boolean;
  spaceId: string;
};
/** 모든 쓰기 경로를 동기적으로 닫되, 마운트된 편집기와 그 초안은 그대로 둔다. */
export function useDocumentAccess(
  document: AgentDocument,
  owner: boolean,
  session: AccessSession,
  get: () => Promise<AgentDocument>,
  options?: {
    readonly revoked?: () => void;
    readonly onError?: (failure: unknown) => void;
    readonly spaces?: {
      readonly get: (slug: string) => Promise<Space>;
      readonly update: (space: Space) => void;
    };
  },
) {
  const initial = effectivePermission(document.permission, owner);
  const [grant, setGrant] = useState<Permission | null>(initial);
  const [verified, setVerified] = useState(true);
  const [writable, setWritable] = useState(canEdit(initial) && document.trashedAt === null);
  const [revoked, setRevoked] = useState<RevocationReason | null>(null);
  const [resuming, setResuming] = useState(false);
  const [recoveryError, setRecoveryError] = useState<unknown>(null);
  const current = useRef<AccessState>({
    permission: initial,
    revoked: null,
    generation: 0,
    basisReady: canEdit(initial) && document.trashedAt === null,
    needsRecovery: false,
    spaceId: document.space.id,
  });
  const alive = useRef(true);
  useLayoutEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
      current.current.generation += 1;
    };
  }, []);
  useLayoutEffect(() => {
    session.setWritable(
      canEdit(current.current.permission) && document.trashedAt === null && !current.current.needsRecovery,
    );
  }, [session, document.trashedAt]);
  const pause = () => {
    current.current.basisReady = false;
    current.current.needsRecovery = true;
    session.setWritable(false);
    setVerified(false);
    setWritable(false);
  };
  const revoke = (reason: RevocationReason) => {
    if (!alive.current) return;
    current.current = {
      ...current.current,
      permission: null,
      revoked: reason,
      generation: current.current.generation + 1,
    };
    pause();
    options?.revoked?.();
    setGrant(null);
    setRevoked(reason);
    setResuming(false);
    setRecoveryError(null);
  };
  const error = (failure: unknown): boolean => {
    if (!alive.current) return true;
    if (isApiError(failure, 'unauthenticated')) {
      revoke('unauthenticated');
      return true;
    }
    if (isNotVisible(failure)) {
      revoke('not_found');
      return true;
    }
    return false;
  };
  const refreshSpace = async (latest: AgentDocument, generation: number): Promise<void> => {
    const spaces = options?.spaces;
    if (spaces === undefined) return;
    const space = await spaces.get(latest.space.slug);
    if (generation !== current.current.generation) return;
    if (space.id !== latest.space.id)
      throw new Error('스페이스가 바뀌어 권한을 확인하지 못했습니다. 다시 시도하세요.');
    spaces.update(space);
  };
  const recover = async (): Promise<void> => {
    if (!alive.current || current.current.revoked !== null) return;
    const generation = ++current.current.generation;
    pause();
    setResuming(true);
    setRecoveryError(null);
    let stage: 'document' | 'space' | 'merge' = 'document';
    try {
      const latest = await get();
      if (generation !== current.current.generation) return;
      const actual = effectivePermission(latest.permission, owner);
      if (actual !== current.current.permission) {
        pause();
        setResuming(true);
      }
      current.current.permission = actual;
      setGrant(actual);
      stage = 'space';
      await refreshSpace(latest, generation);
      if (generation !== current.current.generation) return;
      stage = 'merge';
      await session.refreshRemote();
      if (generation !== current.current.generation) return;
      current.current.spaceId = latest.space.id;
      current.current.needsRecovery = false;
      current.current.basisReady = canEdit(actual) && latest.trashedAt === null;
      const open = current.current.basisReady && session.getState().status !== 'conflict';
      session.setWritable(open);
      setVerified(true);
      setWritable(open);
    } catch (failure) {
      if (generation !== current.current.generation) return;
      // 스페이스 조회가 실패했다고 해서 이 문서의 권한이 철회됐거나 문서가 옮겨졌다고 볼 수는 없다.
      if ((stage !== 'space' || isApiError(failure, 'unauthenticated')) && error(failure)) return;
      pause();
      setRecoveryError(failure);
    } finally {
      if (generation === current.current.generation) setResuming(false);
    }
  };
  const receivePermission = async (permission: Permission): Promise<void> => {
    if (!alive.current || current.current.revoked !== null) return;
    current.current.permission = permission;
    setGrant(permission);
    await recover();
  };
  const refresh = async (): Promise<void> => {
    if (!alive.current || current.current.revoked !== null) return;
    if (current.current.needsRecovery) return recover();
    const generation = ++current.current.generation;
    try {
      const latest = await get();
      if (generation !== current.current.generation) return;
      const actual = effectivePermission(latest.permission, owner);
      if (actual !== current.current.permission) {
        await receivePermission(actual);
        return;
      }
      // 탐색 권한 갱신은 편집기의 일반 원격 병합과 별개로 진행한다.
      void refreshSpace(latest, generation).catch((failure: unknown) => {
        if (generation !== current.current.generation) return;
        if (isApiError(failure, 'unauthenticated')) error(failure);
        else options?.onError?.(failure);
      });
      // 방금 읽은 문서를 그대로 병합하므로 알림 한 건에 문서를 두 번이 아니라 한 번만 읽는다. 이 병합은 저장 뒤에서
      // 기다릴 수 있으므로, 여전히 가장 최근 요청이고 그사이 권한이 철회되지 않았을 때만 반영한다.
      await session.refreshRemote({
        document: latest,
        current: () =>
          alive.current && generation === current.current.generation && current.current.revoked === null,
      });
      if (generation !== current.current.generation) return;
      current.current.spaceId = latest.space.id;
    } catch (failure) {
      if (generation !== current.current.generation) return;
      if (!error(failure)) options?.onError?.(failure);
    }
  };
  const beginConflictResolution = (): boolean => {
    if (
      !alive.current ||
      current.current.revoked !== null ||
      current.current.needsRecovery ||
      !current.current.basisReady ||
      !canEdit(current.current.permission)
    )
      return false;
    // 확인된 권한이 있으면 저장 자체가 실패하더라도 사용자가 직접 고른 충돌 해결과 그 재시도를 허용한다.
    session.setWritable(true);
    setWritable(true);
    return true;
  };
  const currentAccess = useCallback(() => current.current, []);
  // 스트림에서 받은 권한은 확인된 편집 기준이 아니다. 복구하는 동안에도 댓글은 계속 쓸 수 있다.
  const permission = canEdit(grant) && !verified ? 'comment' : grant;
  return {
    permission,
    verified,
    writable,
    revoked,
    resuming,
    recoveryError,
    currentAccess,
    revoke,
    error,
    receivePermission,
    beginConflictResolution,
    refresh,
  };
}
