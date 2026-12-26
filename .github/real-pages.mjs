// Temporary: looks at a few real public pages with page.js, to find what made-up pages do not show.
import { createRequire } from 'node:module'; import { pathToFileURL } from 'node:url'; import fs from 'node:fs';
const p = (await import(pathToFileURL(createRequire(pathToFileURL('/tmp/pt/x.js')).resolve('puppeteer-core')))).default;
const A = 'browser/src/main/assets/', page = fs.readFileSync(A + 'page.js', 'utf8').trim(), rd = fs.readFileSync(A + 'readability.js', 'utf8');
const b = await p.launch({ executablePath: process.env.CHROME, headless: 'shell', args: ['--no-sandbox', '--lang=ja'], defaultViewport: { width: 400, height: 800, isMobile: true, hasTouch: true } });
const ask = async (t, c, a = {}) => { const s = Date.now(); const r = JSON.parse(await t.evaluate(`${c === 'read' ? rd : ''}\n;(${page})(${JSON.stringify(c)},${JSON.stringify(a)})`)); r.ms = Date.now() - s; return r; };
const say = (s) => console.log('::notice::' + s.replace(/%/g, '%25').replace(/\n/g, ' ').slice(0, 1500));
await Promise.all(['https://ja.wikipedia.org/wiki/大垣市', 'https://www.city.ogaki.lg.jp/', 'https://news.yahoo.co.jp/', 'https://www.bbc.com/news', 'https://www.rakuten.co.jp/', 'https://ceb.wikipedia.org/wiki/Sugbo', 'https://www.jma.go.jp/bosai/forecast/', 'https://www.gov.uk/browse/disabilities'].map(async (u) => {
  const t = await b.newPage();
  try {
    await t.goto(u, { waitUntil: 'load', timeout: 25000 }).catch((e) => { if (!/timeout/i.test(e.message)) throw e; }); await new Promise((r) => setTimeout(r, 1500));
    const n = await ask(t, 'names', { words: [], prefix: '?%s' }), s = await ask(t, 'summary'), c = await ask(t, 'collect'), r = await ask(t, 'read', { sep: '、' }), m = await ask(t, 'main'), f = await ask(t, 'find', { q: 'の' });
    say(`${u} ms ${[n, s, c, r, m, f].map((x) => x.ms)} err ${[n, s, c, r, m, f].map((x) => x.error || '').join('')} h${s.h} a${s.a} f${s.f} b${s.b} x${s.x} win ${JSON.stringify(s.windows)} unnamed ${c.items?.filter((i) => !i.n && i.k !== 'l').map((i) => i.k + i.v).join(',')} guessed ${n.n}: ${c.items?.filter((i) => i.n.startsWith('?')).slice(0, 6).map((i) => i.n)} main:${m.ok}/${m.n} read:${r.article}/${r.title}/${r.blocks?.length} ${r.blocks?.slice(0, 4).map((x) => x.k + ':' + x.t.slice(0, 50)).join(' | ')} heads ${c.items?.filter((i) => i.k === 'h').slice(0, 5).map((i) => i.n.slice(0, 30))}`);
  } catch (e) { say(`${u} FAILED ${e.message}`); }
}));
await b.close(); process.exit(0);
