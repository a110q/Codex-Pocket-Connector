import path from 'node:path';

const control = /[\x00-\x1f\x7f-\x9f]/;
const drive = /^[a-z]:[\\/]/i;
const device = /^(?:con|prn|aux|nul|conin\$|conout\$|(?:com|lpt)[0-9¹²³]) *(?:\.|$)/i;

// Only a trusted thread cwd may use Windows' extended local drive prefix.
// Neither a file reference nor a cached artifact may select a device or share.
function localPath(value, paths) {
  if (typeof value !== 'string' || !value || control.test(value) || /^[\\/]{2}/.test(value)) return null;
  if (paths.sep === '\\') {
    value = value.replace(/^\/(?=[a-z]:\/)/i, '');
    const tail = drive.test(value) ? value.slice(3) : value;
    if (/^[\\/]|[<>:"|?*]/.test(tail) || tail.split(/[\\/]/).some(part =>
      part !== '.' && (/[. ]$/.test(part) || device.test(part)))) return null;
  } else if (/^(?:[a-z][a-z\d+.-]*:|\/[a-z]:\/)/i.test(value) || value.includes('\\')) return null;
  if (value.split(/[\\/]/).includes('..')) return null;
  return value;
}

function workingRoot(root, paths) {
  if (typeof root !== 'string') return null;
  if (paths.sep === '\\') root = root.replace(/^\\\\\?\\(?=[a-z]:\\)/i, '');
  const value = localPath(root, paths);
  return value && paths.isAbsolute(value) ? paths.normalize(value) : null;
}

// Compare native, already-decoded paths. The key is never used for opening a file.
export function filePathKey(value, paths = path) {
  const file = localPath(value, paths);
  if (!file || !paths.isAbsolute(file)) return null;
  const normalized = paths.normalize(file);
  return paths.sep === '\\' ? normalized.toLowerCase() : normalized;
}

// Tool artifacts and cached snapshots already contain native paths. Decoding
// them as URLs again can grant a different file with a similar name.
export function nativeFilePath(value, root, paths = path) {
  const base = workingRoot(root, paths);
  if (root && !base) return null;
  const file = localPath(value, paths);
  if (!file) return null;
  return paths.isAbsolute(file) ? paths.normalize(file) : base ? paths.resolve(base, file) : null;
}

// Markdown destinations are URLs, but filesystem authorization uses native paths.
// Decode once and remove editor line/fragment suffixes before canonicalization.
export function localFilePath(link, root, paths = path) {
  if (typeof link !== 'string' || !link.trim() || link.length > 8192 || control.test(link)) return null;
  let value = link.trim().replace(/^<([\s\S]*)>$/, '$1');
  if (/^file:/i.test(value)) {
    // Check the authority and decoded path before URL normalization can hide "..".
    const local = /^file:\/\/(?:localhost)?(\/(?!\/).*)$/i.exec(value);
    if (!local) return null;
    value = local[1];
  } else if (/^[a-z][a-z\d+.-]*:/i.test(value) && !drive.test(value)) return null;
  value = value.split(/[?#]/, 1)[0].replace(/:\d+(?::\d+)?$/, '');
  // D:\(附件).pdf uses a Windows separator. In ./图\(1\).pdf the backslashes
  // only escape the Markdown parentheses.
  const windowsPath = paths.sep === '\\' && (/^[a-z]:\\/i.test(value) || /\\(?![()])/.test(value) || !value.includes('\\)'));
  if (!windowsPath) {
    value = value.replace(/\\([()])/g, '$1');
  }
  try { value = decodeURIComponent(value); } catch { return null; }
  if (value.length > 4096 || /[\\/]{2}|(?:^|[\\/])\.?$/.test(value)) return null;
  return nativeFilePath(value, root, paths);
}

// Keep spans separate so removing code cannot join two fragments into a new
// file citation. A longer fence can contain shorter example fences.
function* prose(text) {
  let fence = '', ticks = 0, htmlCode = '';
  for (const source of String(text ?? '').split(/\r\n?|\n/)) {
    const line = source.replace(/^(?: {0,3}> ?)+/, '');
    if (fence) {
      const close = /^\s*(`+|~+)\s*$/.exec(line)?.[1];
      if (close?.startsWith(fence)) fence = '';
      continue;
    }
    if (/^(?: {4}| {0,3}\t| {0,3}(?:[-*+]|\d{1,9}[.)]) {5})/.test(line)) continue;
    const open = /^ {0,3}(?:(?:[-*+]|\d{1,9}[.)])\s+)?(`{3,}|~{3,})/.exec(line);
    if (open && !htmlCode) { fence = open[1]; ticks = 0; continue; }
    let start = 0;
    for (const mark of line.matchAll(/`+|<!--|-->|<(\/?)(pre|code)\b[^>]*>/gi)) {
      if (htmlCode) {
        if (htmlCode === '<!--' ? mark[0] === '-->' : mark[1] && mark[2].toLowerCase() === htmlCode) {
          start = mark.index + mark[0].length;
          htmlCode = '';
        }
      } else if (mark[2] || mark[0] === '<!--' || mark[0] === '-->') {
        if (!ticks && !mark[1] && mark[0] !== '-->') {
          yield line.slice(start, mark.index);
          htmlCode = mark[2]?.toLowerCase() ?? '<!--';
        }
      } else if (!ticks) {
        yield line.slice(start, mark.index);
        ticks = mark[0].length;
      } else if (ticks === mark[0].length) {
        start = mark.index + ticks;
        ticks = 0;
      }
    }
    if (!ticks && !htmlCode) yield line.slice(start);
  }
}

function citationPath(attributes, root, paths) {
  const fields = Object.create(null);
  const attribute = /[ \t]*([A-Za-z_][A-Za-z0-9_-]*)[ \t]*=[ \t]*(?:"([^"]*)"|'([^']*)')(?=[ \t]|$)/y;
  while (attribute.lastIndex < attributes.length) {
    const match = attribute.exec(attributes);
    if (!match || Object.hasOwn(fields, match[1])) return null;
    fields[match[1]] = match[2] ?? match[3];
  }
  const raw = fields.path;
  if (fields.purpose !== 'output' || !raw || raw.length > 4096 || raw.trim() !== raw ||
      control.test(raw) || raw.startsWith('\\')) return null;
  // Literal Windows paths may have single or escaped separators. Neither
  // backslash escapes like \t nor URL escapes like %20 describe the filename.
  const value = raw.replace(/\\\\?/g, '/');
  if (value.includes('//') || value.replace(/^\/?[a-z]:\//i, '').includes(':') ||
      /(?:^|\/)\.?$/.test(value)) return null;
  return nativeFilePath(value, root, paths);
}

function insideProject(file, root, paths) {
  const relative = paths.relative(root, file);
  return !!relative && relative !== '..' && !relative.startsWith('..' + paths.sep) && !paths.isAbsolute(relative);
}

// Scan balanced parentheses without confusing a Windows separator before a
// parenthesized folder with a Markdown escape. Consume the entire link once.
function destination(line, tokens) {
  const start = tokens.lastIndex;
  let depth = 1;
  while (tokens.lastIndex < line.length) {
    const char = line[tokens.lastIndex++];
    if (char === '(') depth++;
    if (char === ')' && --depth === 0) {
      const raw = line.slice(start, tokens.lastIndex - 1).trim();
      const target = raw.replace(/[ \t]+(?:"[^"]*"|'[^']*')$/, '');
      if (target.includes('](') || target.includes('codex-file-citation{')) return null;
      if (target.startsWith('<')) return /^<[^<>]+>$/.test(target) ? target : null;
      return /[<>"]/.test(target) ? null : target;
    }
  }
  return null;
}

function linkedPaths(text, root, paths, forApproval) {
  text = String(text ?? '');
  if (!text.includes('](') && !text.includes(':codex-file-citation{')) return [];
  const cwd = workingRoot(root, paths);
  if (root && !cwd) return [];
  const base = cwd && paths.parse(cwd).root !== cwd ? cwd : null;
  if (!forApproval && !base) return [];
  const result = new Map();
  // One pass prevents a tag in an existing link label or a Markdown fragment
  // inside a filename from granting a second, unrelated destination.
  // An unfinished label can contain many '[' characters. Find its closing
  // bracket once, even if it isn't followed by '('. Keep scanning for
  // citations in ordinary text, but never grant a link nested in a label.
  const tokens = /(!?)\[|(?<!:)(:+)codex-file-citation\{([^}]*)(\}|$)/g;
  for (const line of prose(text)) {
    let match, closing = -1;
    while ((match = tokens.exec(line))) {
      const escaped = line[match.index - 1] === '\\';
      let file;
      if (match[2]) {
        if (escaped || match[2].length > 2 || !match[4] || match[3].includes('{')) continue;
        file = citationPath(match[3].trim(), base, paths);
      } else {
        if (closing < tokens.lastIndex) {
          closing = line.indexOf(']', tokens.lastIndex);
          if (closing < 0) closing = line.length;
        }
        if (line[closing + 1] !== '(') continue;
        const label = line.slice(tokens.lastIndex, closing);
        tokens.lastIndex = closing + 2;
        const target = destination(line, tokens);
        if (escaped || !target || label.includes('[') || (forApproval && (match[1] || !label.trim()))) continue;
        file = localFilePath(target, base, paths);
      }
      if (!file || (!forApproval && !insideProject(file, base, paths))) continue;
      const key = filePathKey(file, paths);
      if (key && !result.has(key)) result.set(key, file);
    }
  }
  return [...result.values()];
}

export function linkedFilePaths(text, root, paths = path) {
  return linkedPaths(text, root, paths, false);
}

// Candidates only. A reference doesn't grant access. The connector checks the
// assistant, local thread, requested action and current file before issuing an ID.
export function linkedDocumentPaths(text, root, paths = path) {
  return linkedPaths(text, root, paths, true);
}
