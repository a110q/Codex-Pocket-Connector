import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { mkdirSync, mkdtempSync, writeFileSync, rmSync, symlinkSync } from 'node:fs';
import { filePathKey, linkedDocumentPaths, linkedFilePaths, localFilePath, nativeFilePath } from '../src/file-links.mjs';
import { FileAccess } from '../src/companion.mjs';
import { HistoryStore } from '../src/history.mjs';

test('local Markdown files accept URLs, editor suffixes, encoded spaces and Windows paths', () => {
  assert.equal(localFilePath('file:///project/design%20review.html#section', '/project'), '/project/design review.html');
  assert.equal(localFilePath('./pages/a.html:12:3', '/project'), '/project/pages/a.html');
  assert.equal(localFilePath('file://localhost/project/a.html', '/project'), '/project/a.html');
  assert.equal(localFilePath('file:///C:/work/review%20page.html', 'C:\\work', path.win32), 'C:\\work\\review page.html');
  assert.equal(localFilePath('C:\\work\\review.html:12', 'C:\\work', path.win32), 'C:\\work\\review.html');
  assert.equal(localFilePath('pages/review.html', 'C:\\work', path.win32), 'C:\\work\\pages\\review.html');
  for (const value of ['https://example.com/page.html','javascript:alert(1)','file://remote/etc/passwd','bad%XX.html','a\0b']) assert.equal(localFilePath(value, '/project'), null);
  assert.deepEqual(linkedFilePaths('[审核](<./design review.html>) [代码](./code.txt:10 "标题") [括号](./a\\(b\\).html) [网页](https://example.com)', '/project'), ['/project/design review.html','/project/code.txt','/project/a(b).html']);
});
test('resolve refreshes authorization for relative HTML links and refuses unrelated files', t => {
  mkdirSync('.private/tests',{recursive:true});const base=mkdtempSync(path.resolve('.private/tests/file-links-'));t.after(()=>rmSync(base,{recursive:true,force:true}));
  const root=path.join(base,'project');mkdirSync(root);writeFileSync(path.join(root,'review page.html'),'<h1>Review</h1>');writeFileSync(path.join(root,'unlinked.html'),'private');writeFileSync(path.join(base,'outside.html'),'secret');symlinkSync(path.join(base,'outside.html'),path.join(root,'escape.html'));
  const snapshot={thread:{id:'qa',cwd:root},messages:[{role:'assistant',text:'[审核](./review%20page.html) [越界](../outside.html) [符号链接](./escape.html)'}]};
  const files=new FileAccess();const artifact=files.resolve(snapshot,{link:'./review%20page.html:10'}).artifact;
  assert.equal(artifact.mime,'text/html');assert.equal(files.authorized({threadId:'qa',artifactId:artifact.id}).path,path.join(root,'review page.html'));
  assert.throws(()=>files.resolve(snapshot,{link:'unlinked.html'}),/授权/);
  assert.throws(()=>files.resolve(snapshot,{link:'../outside.html'}),/授权/);
  assert.throws(()=>files.resolve(snapshot,{link:'escape.html'}),/授权/);
  assert.throws(()=>files.authorized({threadId:'other',artifactId:artifact.id}),/授权/);
  writeFileSync(artifact.path,'changed and longer');assert.throws(()=>files.authorized({threadId:'qa',artifactId:artifact.id}),/变化/);
});

test('output citations preserve literal Windows paths, punctuation, ordering and relative destinations', () => {
  const root = 'D:\\示例 学习文件';
  const text = [
    '打开 :codex-file-citation{path="D:/示例 学习文件/定积分基础讲解_手机版.pdf" purpose="output"}',
    '[说明](./讲义%20说明.md)',
    String.raw`::codex-file-citation{ purpose = 'output' path='D:\示例 学习文件\资料\图 (1).pdf' }`,
    String.raw`:codex-file-citation{path="D:\\示例 学习文件\\notes\\图 #1%20.pdf" label="讲义" purpose="output"}`,
    ':codex-file-citation{purpose="output" path="./资料/第 (二) 版.pdf"}',
    ':codex-file-citation{path="资料/第 (二) 版.pdf" purpose="output"}'
  ].join(' ');
  const expected = ['定积分基础讲解_手机版.pdf', '讲义 说明.md', '资料\\图 (1).pdf', 'notes\\图 #1%20.pdf', '资料\\第 (二) 版.pdf'];
  assert.deepEqual(linkedFilePaths(text, root, path.win32), expected.map(name => path.win32.join(root, name)));
  assert.equal(localFilePath('D:/示例%20学习文件/notes/图%20%231%2520.pdf', root, path.win32), path.win32.join(root, expected[3]));
});

test('citations require an explicit output path and skip malformed, remote and cross-project destinations', () => {
  const citation = value => ':codex-file-citation{path="' + value + '" purpose="output"}';
  const invalid = ['', ' ', ' bad.pdf', 'a\0b', 'x\ty', '../outside.pdf', './folder/../file.pdf', '/other/file.pdf',
    '//remote/share.pdf', '\\\\remote\\share.pdf', '\\\\?\\C:\\project\\file.pdf', 'C:relative.pdf', 'z:/project/file.pdf',
    'https://example.invalid/file.pdf', 'file:///project/file.pdf', 'data:text/plain,test', 'a//b.pdf', 'folder/', 'a'.repeat(4097)];
  for (const file of invalid) {
    assert.deepEqual(linkedFilePaths(citation(file), '/project', path.posix), []);
    assert.deepEqual(linkedFilePaths(citation(file), 'C:\\project', path.win32), []);
  }
  for (const text of [
    ':codex-file-citation{path="a.pdf"}', ':codex-file-citation{path="a.pdf" purpose="input"}',
    ':codex-file-citation{path="a.pdf" purpose="output" purpose="input"}',
    ':codex-file-citation{path="a.pdf" path="b.pdf" purpose="output"}',
    ':codex-file-citation{path="a.pdf"purpose="output"}', ':codex-file-citation{path=a.pdf purpose="output"}',
    '\\' + citation('a.pdf'), '::' + citation('a.pdf')
  ]) assert.deepEqual(linkedFilePaths(text, '/project', path.posix), []);
  assert.deepEqual(linkedFilePaths(citation('/project/file.pdf'), null), []);
  for (const remote of ['//remote/share.pdf', '\\\\remote\\share.pdf', '%5C%5Cremote/share.pdf', 'file:////remote/share.pdf']) {
    assert.equal(localFilePath(remote, 'C:\\project', path.win32), null);
  }
});

test('code examples cannot grant file access, including inline, indented and nested fenced blocks', () => {
  const sample = ':codex-file-citation{path="sample.pdf" purpose="output"} [示例](example.pdf)';
  const text = [
    '`' + sample + '`', '``示例 `' + sample + '``', '    ' + sample, '\t' + sample,
    '<pre>', sample, '</pre>', '示例 <code>' + sample + '</code>',
    '[:codex-file-citation{path="sample.pdf" purpose="output"}](https://example.invalid)',
    '````md', '```', sample, '```', '````', '> ~~~', '> ' + sample, '> ~~~',
    '[可查看](file.txt) `' + sample + '` :codex-file-citation{path="/project/valid.pdf" purpose="output"}',
    '```js', sample
  ].join('\r\n');
  assert.deepEqual(linkedFilePaths(text, '/project', path.posix), ['/project/file.txt', '/project/valid.pdf']);
});

test('document paths normalize Windows cwd, Markdown lists, Chinese names and escaped characters once', () => {
  const win = path.win32, root = '\\\\?\\D:\\工作 区';
  const text = [
    '1. [讲义](/D:/工作%20区/微积分%20(终稿(1)).pdf#page=2)',
    '   - [重复](file:///d:/工作%20区/微积分%20%28终稿%281%29%29.PDF)',
    '> - [记录](<D:/工作 区/会议 记录.docx> "打开")',
    '- [表格](D:\\工作 区\\(资料)\\预算 (3).xlsx)',
    '- [演示](file://localhost/D:/工作%20区/演示%20%231%2520.pptx:12:3)',
    '::codex-file-citation{path="/D:/工作 区/报告 #1%20.pdf" purpose="output"}',
    ':codex-file-citation{purpose="output" path="./资料/第 (二) 版.pdf"}'
  ].join('\r\n');
  const names = ['微积分 (终稿(1)).pdf', '会议 记录.docx', '(资料)\\预算 (3).xlsx',
    '演示 #1%20.pptx', '报告 #1%20.pdf', '资料\\第 (二) 版.pdf'];
  const expected = names.map(name => 'D:\\工作 区\\' + name);
  assert.deepEqual(linkedFilePaths(text, root, win), expected);
  assert.deepEqual(linkedDocumentPaths(text, root, win), expected);
  assert.equal(localFilePath('D:/工作%20区/报告%20%231%2520.pdf', root, win), expected[4]);
  assert.equal(localFilePath('D:\\(附件).pdf', root, win), 'D:\\(附件).pdf');
  assert.equal(localFilePath('./图\\(1\\).pdf', root, win), 'D:\\工作 区\\图(1).pdf');
  assert.equal(nativeFilePath('报告 #1%20.pdf', root, win), expected[4]);
  assert.equal(filePathKey('/D:/工作 区/报告 #1%20.PDF', win), filePathKey(expected[4], win));
  assert.notEqual(filePathKey(expected[4], win), filePathKey(expected[4].replace('%20', ' '), win));
  assert.notEqual(filePathKey('/work/A.pdf', path.posix), filePathKey('/work/a.pdf', path.posix));
});

test('document paths keep explicit cross-project absolute references out of automatic grants', () => {
  for (const [paths, root, other] of [
    [path.posix, '/work', '/work-extra'],
    [path.win32, 'D:/work', 'D:/work-extra'],
    [path.win32, 'D:/work', 'E:/work']
  ]) {
    const text = [
      '[本地](./报告.pdf)', '[外部](<' + other + '/文档 1.docx>)',
      ':codex-file-citation{purpose="output" path="' + other + '/文档 2.xlsx"}',
      ':codex-file-citation{purpose="input" path="' + other + '/输入.pptx"}',
      '[越界](../outside.pdf)', '[编码](%2E%2E%2Foutside.pdf)', '[折返](./dir/../报告 2.pdf)'
    ].join('\n');
    const local = [paths.join(root, '报告.pdf')];
    const external = [paths.join(other, '文档 1.docx'), paths.join(other, '文档 2.xlsx')];
    assert.deepEqual(linkedFilePaths(text, root, paths), local);
    assert.deepEqual(linkedFilePaths(text, null, paths), []);
    assert.deepEqual(linkedFilePaths(text, paths.parse(root).root, paths), []);
    assert.deepEqual(linkedDocumentPaths(text, root, paths), [...local, ...external]);
    assert.deepEqual(linkedDocumentPaths(text, null, paths), external);
    assert.deepEqual(linkedDocumentPaths(text, paths.parse(root).root, paths), external);
  }
});

test('document paths reject remote, device, drive-relative, malformed and ambiguous destinations', () => {
  const win = path.win32, root = 'D:\\project';
  for (const value of [
    '//remote/share/a.pdf', '\\\\remote\\share\\a.pdf', '\\\\?\\D:\\project\\a.pdf',
    '\\\\.\\D:\\project\\a.pdf', '\\\\?\\UNC\\remote\\share\\a.pdf', '\\a.pdf', '/a.pdf', 'D:a.pdf',
    'D:/project/CON.pdf', 'Lpt1.pdf', 'D:/project/AUX /a.pdf', 'a.pdf:extra', 'folder./a.pdf', 'a\0.pdf'
  ]) {
    assert.equal(nativeFilePath(value, root, win), null, value);
    assert.equal(filePathKey(value, win), null, value);
    assert.equal(localFilePath(value, root, win), null, value);
    assert.deepEqual(linkedDocumentPaths(':codex-file-citation{purpose="output" path="' + value + '"}', root, win), [], value);
  }
  for (const root of ['\\\\host\\share', '\\\\?\\UNC\\host\\share', '\\\\.\\D:\\a', 'D:project']) {
    assert.deepEqual(linkedDocumentPaths('[报告](D:/report.pdf) [相对](report.pdf)', root, win), []);
  }
  for (const link of [
    'file://host/share/a.pdf', 'file:////D:/project/a.pdf', 'file:relative.pdf', 'file://D:/project/a.pdf',
    'file:///D:/project/../a.pdf', 'file:///D:/project/%2e%2e/a.pdf', '%5c%5c%3F%5cD:%5cproject%5ca.pdf',
    'https://example.invalid/a.pdf', 'javascript:12', 'D:12', '%2F%2Fhost/a.pdf', './%00.pdf', 'name%ZZ.pdf', 'D:/project//a.pdf'
  ]) {
    assert.equal(localFilePath(link, root, win), null, link);
    assert.deepEqual(linkedDocumentPaths('[文档](' + link + ')', root, win), [], link);
  }
});

test('document paths require unambiguous prose links or output citations and ignore code examples', () => {
  const sample = '[示例](/other/a.pdf) :codex-file-citation{path="/other/b.pdf" purpose="output"}';
  const text = [
    '/other/plain.pdf', '![示例](/other/image.pdf)', '[](/other/empty.pdf)', '\\[转义](/other/escaped.pdf)',
    '- ~~~md', sample, '  ~~~', '> ' + '\x60' + sample + '\x60', '    ' + sample, '<code>' + sample + '</code>',
    '<!--' + sample + '-->', '<!--', sample, '-->', '-     ' + sample,
    '[:codex-file-citation{path="/other/file.pdf" purpose="output"}](https://example.invalid)',
    ':codex-file-citation{purpose="input" path="[嵌套](/other/inner.pdf)"}',
    ':codex-file-citation{path="/other/a.pdf" path="/other/b.pdf" purpose="output"}',
    ':codex-file-citation{purpose="output" path="/other/unclosed.pdf"',
    '[嵌套 [链接](/other/nested.pdf)](https://example.invalid)',
    '[残缺](</other/unclosed.pdf)', '[分享](/other/valid.pdf)'
  ].join('\n');
  assert.deepEqual(linkedDocumentPaths(text, '/work', path.posix), ['/other/valid.pdf']);
});

test('file.resolve reads only assistant outputs and never decodes a cached artifact as a second URL', () => {
  mkdirSync('.private/tests', { recursive: true });
  const base = mkdtempSync(path.resolve('.private/tests/citation-')), root = path.join(base, 'project');
  mkdirSync(root);
  const outputs = ['讲义.pdf#1.pdf', '定积分%20讲解 (1).pdf', '第 2 章 100%.pdf'];
  const others = ['讲义.pdf', '定积分 讲解 (1).pdf', 'input.pdf', 'user.pdf', 'tool.pdf', 'example.pdf', 'other.pdf'];
  for (const name of [...outputs, ...others]) writeFileSync(path.join(root, name), 'content:' + name);
  writeFileSync(path.join(base, 'outside.pdf'), 'outside');
  symlinkSync(path.join(base, 'outside.pdf'), path.join(root, 'escape.pdf'));
  const citation = file => ':codex-file-citation{purpose="output" path="' + file + '"}';
  const snapshot = { thread: { id: 'citation', cwd: root }, messages: [
    { id: 'u', role: 'user', text: citation('user.pdf') },
    { id: 't', role: 'tool', text: citation('tool.pdf') },
    { id: 'a', role: 'assistant', text: [
      outputs.map(citation).join(' '), citation('input.pdf').replace('output', 'input'),
      '```', citation('example.pdf'), '```', citation('escape.pdf'), citation('../outside.pdf')
    ].join('\n') }
  ] };
  const files = new FileAccess(), history = new HistoryStore(), args = { threadId: snapshot.thread.id };
  const page = history.put(files.decorate(snapshot));
  assert.deepEqual(page.artifacts.map(a => a.name), outputs);
  for (const state of [snapshot, history.get(args)]) {
    for (const name of outputs) {
      const { artifact } = files.resolve(state, { ...args, link: './' + encodeURIComponent(name) });
      assert.equal(artifact.name, name);
      assert.equal(artifact.mime, 'application/pdf');
      const read = files.read({ ...args, artifactId: artifact.id });
      assert.equal(Buffer.from(read.data, 'base64').toString(), 'content:' + name);
    }
    for (const name of [...others, 'escape.pdf', '../outside.pdf', 'missing.pdf']) {
      assert.throws(() => files.resolve(state, { ...args, link: name }), /授权/);
    }
  }
});

test('long partial output keeps only complete prose links and preserves later citations', () => {
  const report = ':codex-file-citation{purpose="output" path="summary.pdf"}';
  const text = [
    ':'.repeat(32000) + ' separator',
    '['.repeat(32000) + ' incomplete',
    '['.repeat(32000) + ' [nested](./ignored.pdf) ' + report,
    '['.repeat(32000) + ' no closing bracket ' + report,
    ':'.repeat(32000) + report,
    '~~~', '[example](./example.md)', '~~~',
    '[complete](./visible.txt)'
  ].join('\n');
  for (const read of [linkedFilePaths, linkedDocumentPaths]) {
    assert.deepEqual(read(text, '/project', path.posix), ['/project/summary.pdf', '/project/visible.txt']);
    assert.deepEqual(read('['.repeat(6000) + ' ' + report, '/project', path.posix), ['/project/summary.pdf']);
    assert.deepEqual(read(':'.repeat(6000) + report, '/project', path.posix), []);
  }
});
