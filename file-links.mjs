import path from 'node:path';

// Tool artifacts and cached snapshots already contain native paths. Decoding
// them as URLs again can grant a different file with a similar name.
export function nativeFilePath(value, root, paths = path) {
  if (typeof value !== 'string' || !value || value.includes('\0') || /^[\\/]{2}/.test(value)) return null;
  if (root && /^[\\/]{2}/.test(root)) return null;
  if (/^[a-z][a-z\d+.-]*:/i.test(value) && !(paths.sep === '\\' && /^[a-z]:[\\/]/i.test(value))) return null;
  return paths.isAbsolute(value) ? paths.normalize(value) : root ? paths.resolve(root, value) : null;
}

// Markdown destinations are URLs, but filesystem authorization uses native paths.
// Decode once and remove editor line/fragment suffixes before canonicalization.
export function localFilePath(link, root, paths = path) {
  if (typeof link !== 'string' || !link.trim() || link.includes('\0')) return null;
  let value = link.trim().replace(/^<([\s\S]*)>$/, '$1');
  if (/^file:/i.test(value)) {
    try {
      const url = new URL(value);
      if (url.hostname && url.hostname !== 'localhost') return null;
      value = url.pathname;
      if (paths.sep === '\\') value = value.replace(/^\/(?=[a-z]:)/i, '');
    } catch { return null; }
  } else if (/^[a-z][a-z\d+.-]*:/i.test(value) && !/^[a-z]:[\\/]/i.test(value)) return null;
  value = value.split(/[?#]/, 1)[0].replace(/:\d+(?::\d+)?$/, '');
  try { value = decodeURIComponent(value); } catch { return null; }
  value = value.replace(/\\([()])/g, '$1');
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
    if (/^(?: {4}| {0,3}\t)/.test(line)) continue;
    const open = /^ {0,3}(?:(?:[-*+]|\d{1,9}[.)])\s+)?(`{3,}|~{3,})/.exec(line);
    if (open && !htmlCode) { fence = open[1]; ticks = 0; continue; }
    let start = 0;
    for (const mark of line.matchAll(/`+|<(\/?)(pre|code)\b[^>]*>/gi)) {
      if (htmlCode) {
        if (mark[1] && mark[2].toLowerCase() === htmlCode) {
          start = mark.index + mark[0].length;
          htmlCode = '';
        }
      } else if (mark[2]) {
        if (!ticks && !mark[1]) {
          yield line.slice(start, mark.index);
          htmlCode = mark[2].toLowerCase();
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
  if (!root || !paths.isAbsolute(root) || paths.parse(root).root === root) return null;
  const fields = Object.create(null);
  const attribute = /[ \t]*([A-Za-z_][A-Za-z0-9_-]*)[ \t]*=[ \t]*(?:"([^"]*)"|'([^']*)')(?=[ \t]|$)/y;
  while (attribute.lastIndex < attributes.length) {
    const match = attribute.exec(attributes);
    if (!match || Object.hasOwn(fields, match[1])) return null;
    fields[match[1]] = match[2] ?? match[3];
  }
  const raw = fields.path;
  if (fields.purpose !== 'output' || !raw || raw.length > 4096 || raw.trim() !== raw ||
      /[\x00-\x1f\x7f-\x9f]/.test(raw) || raw.startsWith('\\')) return null;
  // Literal Windows paths may have single or escaped separators. Neither
  // backslash escapes like \t nor URL escapes like %20 describe the filename.
  const value = raw.replace(/\\\\?/g, '/');
  if (value.includes('//') || value.replace(/^[a-z]:\//i, '').includes(':') ||
      value.split('/').includes('..') || /(?:^|\/)\.?$/.test(value)) return null;
  if (paths.sep === '\\' && value.startsWith('/')) return null;
  const file = nativeFilePath(value, root, paths);
  if (!file) return null;
  const relative = paths.relative(root, file);
  if (!relative || relative === '..' || relative.startsWith('..' + paths.sep) || paths.isAbsolute(relative)) return null;
  return file;
}

export function linkedFilePaths(text, root, paths = path) {
  const result = new Set();
  const links = /!?\[[^\]\n]*\]\(\s*(?:<([^>\n]+)>|((?:\\[()]|[^()\n]|\([^()\n]*\))+))\s*\)/g;
  const citations = /(?<![:\\]):{1,2}codex-file-citation\{(?<attributes>[^{}]*)\}/g;
  // One pass prevents a tag in an existing link label or a Markdown fragment
  // inside a filename from granting a second, unrelated destination.
  const tokens = new RegExp(links.source + '|' + citations.source, 'g');
  for (const line of prose(text)) {
    for (const match of line.matchAll(tokens)) {
      const file = match.groups.attributes !== undefined
        ? citationPath(match.groups.attributes.trim(), root, paths)
        : localFilePath((match[1] ?? match[2]).trim().replace(/\s+["'][^\n]*["']$/, ''), root, paths);
      if (file) result.add(file);
    }
  }
  return [...result];
}
