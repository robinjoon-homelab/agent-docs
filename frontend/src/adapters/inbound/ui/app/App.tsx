import { SpacePermissionsProvider } from './SpacePermissionsContext';
import { lazy, Suspense } from 'react';
import { BrowserRouter, Route, Routes } from 'react-router';
import { Loading, NotFound } from '../common/States';
import { ToastProvider } from '../common/Toast';
import { DocumentRedirect } from '../pages/document/DocumentRedirect';
import { InboxPage } from '../pages/inbox/InboxPage';
import { LoginPage } from '../pages/login/LoginPage';
import { ConnectionApprovalPage } from '../pages/oauth/ConnectionApprovalPage';
import { SearchPage } from '../pages/search/SearchPage';
import { AgentConnectionsPage } from '../pages/settings/AgentConnectionsPage';
import { WebhooksPage } from '../pages/settings/WebhooksPage';
import { SpaceHomePage } from '../pages/space/SpaceHomePage';
import { SpaceSettingsPage } from '../pages/space/SpaceSettingsPage';
import { SpaceTrashPage } from '../pages/space/SpaceTrashPage';
import { AppShell } from './AppShell';
import { RequireSession } from './RequireSession';
import { DataRoute, HomeRoute, MobileMemoRoute, RequireOwner } from './ServiceRoutes';

// The editor (Tiptap/ProseMirror) and the diff view are the heaviest screens; load them on demand.
const DocumentPage = lazy(() =>
  import('../pages/document/DocumentPage').then((module) => ({ default: module.DocumentPage })),
);
const HistoryPage = lazy(() =>
  import('../pages/history/HistoryPage').then((module) => ({ default: module.HistoryPage })),
);
const TemplatePage = lazy(() =>
  import('../pages/templates/TemplatePage').then((module) => ({ default: module.TemplatePage })),
);
const LifecyclePage = lazy(() =>
  import('../pages/lifecycle/LifecyclePage').then((module) => ({ default: module.LifecyclePage })),
);

export function App() {
  return (
    <SpacePermissionsProvider>
      <ToastProvider>
        <BrowserRouter>
          <Suspense fallback={<Loading />}>
            <Routes>
              <Route path="/login" element={<LoginPage />} />
              <Route element={<RequireSession />}>
                <Route
                  path="/oauth/authorize"
                  element={
                    <RequireOwner>
                      <ConnectionApprovalPage />
                    </RequireOwner>
                  }
                />
                <Route path="/m" element={<MobileMemoRoute />} />
                <Route element={<AppShell />}>
                  <Route index element={<HomeRoute />} />
                  <Route path="/inbox" element={<InboxPage />} />
                  <Route path="/search" element={<SearchPage />} />
                  <Route
                    path="/settings/agents"
                    element={
                      <RequireOwner>
                        <AgentConnectionsPage />
                      </RequireOwner>
                    }
                  />
                  <Route
                    path="/settings/data"
                    element={
                      <RequireOwner>
                        <DataRoute />
                      </RequireOwner>
                    }
                  />
                  <Route
                    path="/settings/webhooks"
                    element={
                      <RequireOwner>
                        <WebhooksPage />
                      </RequireOwner>
                    }
                  />
                  <Route path="/d/:docId" element={<DocumentRedirect />} />
                  <Route path="/s/:space" element={<SpaceHomePage />} />
                  <Route path="/s/:space/templates" element={<TemplatePage />} />
                  <Route path="/s/:space/lifecycles" element={<LifecyclePage />} />
                  <Route path="/s/:space/trash" element={<SpaceTrashPage />} />
                  <Route
                    path="/s/:space/settings"
                    element={
                      <RequireOwner>
                        <SpaceSettingsPage />
                      </RequireOwner>
                    }
                  />
                  <Route path="/s/:space/d/:docId" element={<DocumentPage />} />
                  <Route path="/s/:space/d/:docId/history" element={<HistoryPage />} />
                  <Route path="*" element={<NotFound />} />
                </Route>
              </Route>
            </Routes>
          </Suspense>
        </BrowserRouter>
      </ToastProvider>
    </SpacePermissionsProvider>
  );
}
