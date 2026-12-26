// Tests of assets/page.js in a real Chrome, the engine that WebView uses.
// Needs puppeteer-core and a Chrome: CHROME=/path/to/chrome node --test src/test/js/page.test.mjs
import test, { before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';

const require = createRequire(process.env.NODE_MODULES_AT ? pathToFileURL(process.env.NODE_MODULES_AT + '/x.js') : import.meta.url);
const puppeteer = await import(pathToFileURL(require.resolve('puppeteer-core'))).then((m) => m.default ?? m);
const assets = new URL('../../main/assets/', import.meta.url);
const script = fs.readFileSync(new URL('page.js', assets), 'utf8').trim();
const readability = fs.readFileSync(new URL('readability.js', assets), 'utf8');

let browser, tab, server, base;
const pages = new Map();

before(async () => {
  server = http.createServer((q, a) => { a.setHeader('content-type', 'text/html; charset=utf-8'); a.end(pages.get(q.url) ?? ''); });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
  browser = await puppeteer.launch({ executablePath: process.env.CHROME, headless: 'shell', args: ['--no-sandbox'], defaultViewport: { width: 400, height: 800, isMobile: true, hasTouch: true } });
  tab = await browser.newPage();
});
after(async () => { await browser?.close(); server?.close(); });

async function show(body, { head = '', path = '/p' } = {}) {
  pages.set(path, `<!doctype html><html lang="ja"><head><title>ためし</title>${head}</head><body>${body}</body></html>`);
  await tab.goto(base + path);
}
/** The same call that PageScript.kt makes. */
const ask = async (cmd, arg = {}) => JSON.parse(await tab.evaluate(`${cmd === 'read' ? readability : ''}\n;(${script})(${JSON.stringify(cmd)},${JSON.stringify(arg)})`));
const items = async (kind) => (await ask('collect')).items.filter((i) => !kind || i.k === kind);
const active = () => tab.evaluate(() => { const a = document.activeElement; return a && (a.id || a.localName); });

test('lists headings, links, buttons, fields and parts in page order', async () => {
  await show(`<header><nav aria-label="主な行き先"><a href="/a">会社案内</a></nav></header>
    <main><h1>天気</h1><h3>明日</h3><button>更新</button><label>地名<input id="q" required></label>
    <select aria-label="県"><option>岐阜</option></select><div role="heading" aria-level="4">週間</div></main>`);
  const all = await items();
  assert.deepEqual(all.map((i) => `${i.k}${i.v}:${i.n}`), ['lbanner:', 'lnavigation:主な行き先', 'a:会社案内', 'lmain:', 'h1:天気', 'h3:明日', 'b:更新', 'ftext:地名', 'fchoice:県', 'h4:週間']);
  assert.equal(all[2].u, base + '/a');
  assert.deepEqual(all[7].s, ['required', 'empty']);
});

test('leaves out what cannot be seen or what the page hides from screen readers', async () => {
  await show(`<a href="/1" style="display:none">隠れた</a><div aria-hidden="true"><a href="/2">飾り</a></div><a href="/3" style="visibility:hidden">見えない</a>
    <div inert><button>裏</button></div><a href="/4">見える</a>`);
  assert.deepEqual((await items()).map((i) => i.n), ['見える']);
});

test('never gives out what was typed', async () => {
  await show(`<label>名前<input id="n"></label><label>合言葉<input type="password" id="p"></label><label>カード番号<input autocomplete="cc-number" id="c"></label><textarea aria-label="本文"></textarea>`);
  await tab.type('#n', 'himitsu-namae'); await tab.type('#p', 'himitsu-pass'); await tab.type('#c', '4111111111111111'); await tab.type('textarea', 'himitsu-honbun');
  for (const cmd of ['collect', 'summary', 'read', 'windows', 'names']) {
    const out = JSON.stringify(await ask(cmd));
    assert.ok(!/himitsu|4111/.test(out), `${cmd}: ${out}`);
  }
  assert.ok(!/himitsu/.test(JSON.stringify(await ask('find', { q: 'himitsu' }))));
  const f = await items('f');
  assert.deepEqual(f.map((i) => i.s), [['filled'], [], [], ['filled']]);
  assert.equal(f[1].v, 'password');
});

test('says why a field was not accepted', async () => {
  await show(`<label>電話<input aria-invalid="true" aria-describedby="e"></label><p id="e">数字だけで入れてください</p>`);
  const [f] = await items('f');
  assert.ok(f.s.includes('invalid'));
  assert.equal(f.e, '数字だけで入れてください');
});

test('looks inside open components and same-site frames, and counts closed ones', async () => {
  pages.set('/inner', '<!doctype html><h2>枠の中</h2>');
  await show(`<x-card></x-card><iframe src="/inner" width="200" height="100"></iframe><iframe sandbox src="/inner" width="200" height="100" title="地図"></iframe>
    <script>const h=document.querySelector('x-card').attachShadow({mode:'open'});h.innerHTML='<h2>部品</h2><button>買う</button>';</script>`);
  assert.deepEqual((await items()).map((i) => `${i.k}:${i.n}`), ['h:部品', 'b:買う', 'h:枠の中', 'x:地図']);
});

test('jumping moves the focus and presses nothing', async () => {
  await show(`<div style="height:3000px"></div><h2 id="far">遠い見出し</h2><button id="buy" onclick="window.pressed=1">購入</button><form onsubmit="window.sent=1;return false"><input id="i"></form>`);
  const all = await items();
  for (const i of all) assert.equal((await ask('jump', { r: i.r })).ok, true, i.n);
  assert.equal(await active(), 'i');
  await ask('jump', { r: all[0].r });
  assert.equal(await active(), 'far');
  assert.equal(await tab.evaluate(() => window.pressed === undefined && window.sent === undefined), true);
  const y = await tab.evaluate(() => document.getElementById('far').getBoundingClientRect().top);
  assert.ok(y > 0 && y < await tab.evaluate(() => innerHeight), `on the screen: ${y}`);
});

test('jumping to something that is gone says so', async () => {
  await show('<h2 id="x">消える</h2><h2>残る</h2>');
  const all = await items();
  await tab.evaluate(() => document.getElementById('x').remove());
  assert.equal((await ask('jump', { r: all[0].r })).ok, false);
  assert.equal((await ask('jump', { r: 99 })).ok, false);
});

test('finds the main part, with and without a main element', async () => {
  const long = '長い文です。'.repeat(20);
  await show(`<h1 id="site">サイトの名前</h1><a href="/">メニュー</a><main><h2 id="m">記事</h2><p>${long}</p></main>`);
  assert.equal((await ask('main')).n, '記事');
  await show(`<a href="/">メニュー</a><h1 id="only">ただ一つ</h1><p>${long}</p>`);
  assert.equal((await ask('main')).n, 'ただ一つ');
  await show(`<header><h2>上</h2></header><nav><p>${long}</p></nav><div><p id="t">${long}</p></div>`);
  await ask('main');
  assert.equal(await active(), 't');
  await show('<p>短い</p>');
  assert.equal((await ask('main')).ok, false);
});

test('finds a cookie window, moves into it and hides it with its sheet', async () => {
  await show(`<div id="page" aria-hidden="true"><h1>本文</h1><p>${'本文の文。'.repeat(80)}</p></div>
    <div id="sheet" style="position:fixed;inset:0;background:#0008"></div>
    <div id="onetrust" class="cookie-banner" style="position:fixed;left:0;right:0;bottom:0;height:250px;background:#fff"><h2>クッキーについて</h2><button onclick="window.pressed=1">すべて許可</button></div>
    <style>body{overflow:hidden}</style>`);
  assert.equal((await items('h')).length, 1);
  const { windows } = await ask('windows');
  assert.deepEqual(windows, [{ r: 0, n: 'クッキーについて', c: true }]);
  assert.equal((await ask('toWindow', { r: 0 })).n, 'クッキーについて');
  assert.equal((await ask('hide', { r: 0 })).ok, true);
  assert.deepEqual((await ask('windows')).windows, []);
  assert.deepEqual((await items('h')).map((i) => i.n), ['本文']);
  assert.equal(await tab.evaluate(() => getComputedStyle(document.body).overflowY), 'visible');
  assert.equal(await tab.evaluate(() => window.pressed), undefined, 'never agrees to anything');
});

test('a fixed menu bar is not a window, a real dialog is', async () => {
  await show(`<header style="position:fixed;top:0;left:0;right:0;height:60px;background:#fff"><a href="/">ロゴ</a></header><p style="height:2000px">本文</p>
    <dialog id="d"><h2>お知らせ</h2><button>閉じる</button></dialog>`);
  assert.deepEqual((await ask('summary')).windows, []);
  await tab.evaluate(() => document.getElementById('d').showModal());
  assert.deepEqual((await ask('summary')).windows.map((w) => w.n), ['お知らせ']);
  await ask('hide', { r: 0 });
  assert.equal(await tab.evaluate(() => document.getElementById('d').open), false);
});

test('names controls that have no name, and only those', async () => {
  await show(`<button class="btn btn-close"><svg width="20" height="20"></svg></button><a href="/cart"><i class="fa fa-shoppingCart">&nbsp;</i></a>
    <a href="/about-us.html"><img src="/a8f0c1.png" width="50" height="50"></a><a href="https://cdn.example/x/123456"><img src="/logo1.png" width="50" height="50"></a><button>送信</button><button aria-label="設定"></button><button><span></span>&nbsp;</button><style>button,a{display:inline-block;min-width:20px;min-height:20px}</style>`);
  const r = await ask('names', { words: [[['close'], '閉じる'], [['cart'], 'カート']], prefix: 'たぶん「%s」' });
  assert.equal(r.n, 3);
  assert.deepEqual((await items()).filter((i) => i.k === 'a' || i.k === 'b').map((i) => i.n), ['たぶん「閉じる」', 'たぶん「カート」', 'たぶん「about us」', '', '送信', '設定', '']);
});

test('reads an article without the things around it', async () => {
  const p = 'セレナは、目の見えない人のためのスクリーンリーダーです。声で画面を読み、指で動きます。毎日使えるように、少しずつ直しています。';
  await show(`<nav><a href="/x">関係ない行き先</a></nav><div class="ad">広告です</div><article><h1>セレナの話</h1><p>${p}</p><p>${p}<a href="/more">続きの話</a>もあります。</p><h2>次の章</h2><ul><li>一つ目の話</li><li>二つ目の話</li></ul><p>${p}</p><p>${p}</p></article><footer>会社の住所</footer>`);
  const a = await ask('read');
  assert.equal(a.article, true);
  const text = a.blocks.map((b) => b.t).join('\n');
  assert.ok(text.includes('スクリーンリーダー') && !text.includes('関係ない行き先') && !text.includes('会社の住所'));
  assert.ok(a.blocks.some((b) => b.k === 'h' && b.t === '次の章'));
  assert.deepEqual(a.blocks.filter((b) => b.k === 'l').map((b) => b.t), ['一つ目の話', '二つ目の話']);
  assert.deepEqual(a.blocks.find((b) => b.l).l, [{ t: '続きの話', u: base + '/more' }]);
});

test('reads a table row by row with its column names', async () => {
  await show(`<table><tr><th>品物</th><th>値段</th></tr><tr><td>りんご</td><td>120円</td></tr></table><p>終わり</p>`);
  const a = await ask('read', { all: true, sep: '、' });
  assert.deepEqual(a.blocks.map((b) => b.t), ['品物、値段', '品物: りんご、値段: 120円', '終わり']);
});

test('does not read ruby twice and drops invisible characters', async () => {
  await show(`<p><ruby>大垣<rt>おおがき</rt></ruby>市\u200bの\u202e話</p>`);
  assert.deepEqual((await ask('read', { all: true })).blocks.map((b) => b.t), ['大垣市の話']);
});

test('finds words whatever the kana, width or case, and goes there', async () => {
  await show(`<p>最初の文</p><div style="height:2000px"></div><p id="hit">きょうのリンゴは ＡＢＣ です</p><p style="display:none">りんごは隠れている</p>`);
  assert.deepEqual((await ask('find', { q: 'りんご' })).hits.map((h) => h.n), ['きょうのリンゴは ＡＢＣ です']);
  const { hits } = await ask('find', { q: 'abc' });
  assert.equal((await ask('jump', { r: hits[0].r })).ok, true);
  assert.equal(await active(), 'hit');
  assert.deepEqual((await ask('find', { q: 'ない言葉' })).hits, []);
});

test('goes back to the link that was opened', async () => {
  await show(`<a href="/one">一</a><a id="two" href="/two">二</a><a href="/three">三</a>`);
  assert.equal((await ask('back', { urls: [base + '/two'] })).n, '二');
  assert.equal(await active(), 'two');
  assert.equal((await ask('back', { urls: [base + '/gone'] })).ok, false);
});

test('summary counts and notices a password field', async () => {
  await show(`<main><h1>入る</h1><a href="/">戻る</a><input type="password"><button>入る</button></main>`);
  const s = await ask('summary');
  assert.deepEqual([s.h, s.a, s.f, s.b, s.password, s.main, s.lang], [1, 1, 1, 1, true, true, 'ja']);
});

test('a hostile or huge page cannot hang or break it', async () => {
  await show('', { head: `<script>Array.prototype.forEach=function(){throw 1};String.prototype.trim=function(){throw 2}</script>` });
  await tab.evaluate(() => { document.body.innerHTML = '<h1>x</h1>'; });
  assert.ok('error' in await ask('collect'));
  await show('');
  await tab.evaluate(() => { let h = ''; for (let i = 0; i < 40000; i++) h += `<div><a href="/${i}">行${i}</a></div>`; document.body.innerHTML = h; let d = document.body; for (let i = 0; i < 500; i++) d = d.appendChild(document.createElement('div')); });
  const t = Date.now(), c = await ask('collect');
  assert.equal(c.items.length, 1500);
  assert.equal(c.whole, false);
  for (const cmd of ['summary', 'names', 'windows', 'find']) assert.ok(!('error' in await ask(cmd, { q: 'x', words: [] })), cmd);
  assert.ok(Date.now() - t < 20000);
});
