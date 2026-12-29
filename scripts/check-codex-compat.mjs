// Exercise an installed CLI without attaching to the desktop or sending a turn.
import { execFile } from 'node:child_process';
import { mkdir, mkdtemp, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import { AppServerClient } from '../src/app-server-client.mjs';
import { validateCodexCLI } from '../src/codex-installation.mjs';
import { diagnosticError } from '../src/connection-diagnostics.mjs';

const binary = process.argv[2] ?? 'codex';
const base = fileURLToPath(new URL('../.private/compatibility/', import.meta.url));
await mkdir(base, { recursive: true, mode: 0o700 });
const cwd = await mkdtemp(join(base, 'probe-'));
const env = { PATH: process.env.PATH, HOME: cwd, USERPROFILE: cwd, CODEX_HOME: cwd, TMPDIR: cwd, TMP: cwd, TEMP: cwd };
if (process.platform === 'win32') env.SystemRoot = process.env.SystemRoot;
const server = new AppServerClient({ binary, cwd, env, timeoutMs: 10000 });
let stage = '版本识别';
try {
  const { version } = await validateCodexCLI(binary, { cwd, env });
  console.log('Codex CLI:', /^[0-9.]+(?:-[\w.-]+)?$/.test(version) ? version : '非标准版本');
  stage = '协议检查';
  const schema = join(cwd, 'schema');
  await promisify(execFile)(binary, ['app-server', 'generate-json-schema', '--experimental', '--out', schema], { cwd, env, timeout: 20000, windowsHide: true });
  const requests = JSON.parse(await readFile(join(schema, 'ClientRequest.json'), 'utf8'));
  const methods = new Set(requests.oneOf.flatMap(item => item.properties?.method?.enum ?? []));
  const required = ['initialize', 'model/list', 'thread/list', 'thread/read', 'thread/start', 'thread/resume', 'turn/start', 'turn/steer', 'turn/interrupt'];
  const optional = ['project/list', 'thread/loaded/list', 'thread/turns/list', 'thread/queue/list', 'thread/queue/add', 'thread/settings/update'];
  const missing = required.filter(name => !methods.has(name));
  const unavailable = optional.filter(name => !methods.has(name));
  if (unavailable.length) console.warn('部分功能可能不可用：', unavailable.join(', '));
  if (missing.length) {
    console.error('未识别关键接口：', missing.join(', '));
    process.exitCode = 1;
  }
  stage = '独立服务握手';
  await server.connect();
  for (const method of ['model/list', 'thread/list', 'project/list']) {
    if (!methods.has(method)) continue;
    stage = method;
    const rows = await server.pages(method, method === 'thread/list' ? { useStateDbOnly: true, modelProviders: [] } : {});
    if (method === 'model/list' && !rows.some(row => !row.hidden && row.model && Array.isArray(row.supportedReasoningEfforts))) {
      throw Object.assign(new Error(), { code: 'NO_MODELS' });
    }
    console.log(`${method}：读取通过（${rows.length}）`);
  }
  if (!process.exitCode) console.log('关键接口声明与隔离读取通过。未验证桌面接管、实际发送或审批。');
} catch (error) {
  console.error(`兼容自检失败：${stage}（${diagnosticError(error).code}）。`);
  process.exitCode = 1;
} finally {
  await server.closeAndWait();
}
