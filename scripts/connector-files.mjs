import { cpSync } from 'node:fs';
import { resolve } from 'node:path';

// Keep the same relative paths as the source tree. List runtime files explicitly
// so a local config or build artifact can never slip into either desktop package.
export const connectorFiles = [
  'src/accounts.mjs',
  'src/app-server-client.mjs',
  'src/approvals.mjs',
  'src/artifact-web-server.mjs',
  'src/codex-installation.mjs',
  'src/companion.mjs',
  'src/connection-diagnostics.mjs',
  'src/connector-core.mjs',
  'src/connector-runtime.mjs',
  'src/connector-server.mjs',
  'src/connector.mjs',
  'src/contacts.mjs',
  'src/desktop-adapter.mjs',
  'src/desktop-owner-bridge.mjs',
  'src/desktop-runtime.mjs',
  'src/desktop-sharing.mjs',
  'src/document-access.mjs',
  'src/extensions-tools.mjs',
  'src/file-links.mjs',
  'src/file-uploads.mjs',
  'src/history.mjs',
  'src/image-uploads.mjs',
  'src/lan.mjs',
  'src/phone-recovery.mjs',
  'src/platform.mjs',
  'src/pocket-scheduler.mjs',
  'src/preview-tunnel.mjs',
  'src/protocol.mjs',
  'src/relay-connection.mjs',
  'src/relay-profiles.mjs',
  'src/relay.mjs',
  'src/remote-preparation.mjs',
  'src/rollout-runtime.mjs',
  'src/standalone-adapter.mjs',
  'src/updates.mjs',
  'src/version.mjs',
  'src/windows-codex.mjs',
  'src/workspace-tools.mjs',
  'src/web/connector.html',
  'src/web/manager.html',
  'src/web/liquid-glass.js',
  'src/web/glass-optics.js',
  'config/contact-defaults.json',
  'package.json',
  'package-lock.json',
  'LICENSE',
  'THIRD_PARTY_NOTICES.md',
];

export function copyConnectorFiles(root, bundle) {
  for (const file of connectorFiles) cpSync(resolve(root, file), resolve(bundle, file));
}
