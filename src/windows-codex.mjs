// A Microsoft Store update changes the full package name, but not the package
// family (product and publisher). Only a complete, known package path is
// evidence for migrating a legacy selection. Never infer one from a basename.
const packageRoot = /^([a-z]:\\(?:Program Files\\)?WindowsApps\\(OpenAI\.(?:Codex|ChatGPT(?:-Desktop)?))_(\d{1,5}(?:\.\d{1,5}){3})_(?:x64|x86|arm64|arm|neutral)__([a-z0-9]{13}))(?:\\(.+))?$/i;
const appLocation = /^(?:app|(?:app\\)?(?:Codex|ChatGPT)\.exe)$/i;
const cliLocation = /^(?:app\\)?(?:resources(?:\\codex-cli(?:\\bin)?)?|codex-cli(?:\\bin)?)(?:\\codex\.exe)?$/i;

export function storeSelection(selectedPath) {
  if (typeof selectedPath !== 'string' || selectedPath.length > 4096 || /[\x00-\x1f]/.test(selectedPath)) return null;
  // Do not resolve dot segments, network shares or arbitrary parent folders.
  const file = selectedPath.replaceAll('/', '\\').replace(/^\\\\\?\\(?=[a-z]:\\)/i, '');
  if (/\.exe\\$/i.test(file)) return null;
  const match = packageRoot.exec(file.replace(/\\$/, ''));
  if (!match) return null;
  const [, root, name, version, publisher, relative = ''] = match;
  if (version.split('.').some(part => Number(part) > 65535)) return null;
  if (relative && !appLocation.test(relative) && !cliLocation.test(relative)) return null;
  return { family: (name + '_' + publisher).toLowerCase(), root, relative };
}

function registeredPackage(entry) {
  if (typeof entry?.family !== 'string') return null;
  const parsed = storeSelection(entry.root);
  if (!parsed || parsed.relative || parsed.family !== entry.family.toLowerCase()) return null;
  return { family: parsed.family, root: parsed.root };
}

export function matchStorePackage(packages, family) {
  if (!Array.isArray(packages) || typeof family !== 'string') return null;
  const key = family.toLowerCase();
  let match = null;
  for (const entry of packages) {
    if (typeof entry?.family !== 'string' || entry.family.toLowerCase() !== key) continue;
    const candidate = registeredPackage(entry);
    if (!candidate || (match && candidate.root.toLowerCase() !== match.root.toLowerCase())) return null;
    match ??= candidate;
  }
  return match;
}

// The command is constant. Do not interpolate a saved path or query packages
// for other accounts. Compare the registered full name before returning a root.
const discover = [
  "$ErrorActionPreference = 'Stop'",
  '[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)',
  "$packages = @(foreach ($name in @('OpenAI.Codex','OpenAI.ChatGPT','OpenAI.ChatGPT-Desktop')) {",
  '  foreach ($pkg in @(Get-AppxPackage -Name $name -ErrorAction Stop)) {',
  '    if ($pkg.Name -eq $name -and $pkg.InstallLocation -and $pkg.PackageFamilyName -and',
  '        [IO.Path]::GetFileName($pkg.InstallLocation.TrimEnd([char]92)) -eq $pkg.PackageFullName) {',
  '      [pscustomobject]@{ family = $pkg.PackageFamilyName; root = $pkg.InstallLocation }',
  '    }',
  '  }',
  '})',
  '[Console]::Write((ConvertTo-Json -InputObject $packages -Compress))',
].join('\n');

export async function queryWindowsPackages(run) {
  try {
    const { stdout } = await run('powershell.exe', [
      '-NoProfile', '-NonInteractive', '-EncodedCommand', Buffer.from(discover, 'utf16le').toString('base64'),
    ], { timeout: 5000, maxBuffer: 65536, windowsHide: true });
    const rows = JSON.parse(String(stdout).trim());
    if (!Array.isArray(rows)) throw new Error();
    return rows.map(registeredPackage).filter(Boolean);
  } catch (error) {
    // execFile errors include the entire command and may include local paths.
    const code = error?.killed || error?.code === 'ETIMEDOUT' ? 'ETIMEDOUT' : 'EIO';
    throw Object.assign(new Error('无法查询当前用户的微软商店安装位置。'), { code, stage: 'discovery' });
  }
}
