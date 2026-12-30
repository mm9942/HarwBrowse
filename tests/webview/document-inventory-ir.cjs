// Real isolated Chromium world; synthetic loaded document, all requests intercepted.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap = source.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url='https://fiction.example/story', key='fixture-document';
const fixture=`<!doctype html><meta charset="utf-8"><style>body{margin:0;font:20px sans-serif;overflow-anchor:none} header,main{padding:10px} nav{display:flex;gap:12px} svg{width:24px;height:24px} p{margin:25px 0}.hidden{display:none} iframe{display:none}</style>
<header><nav><a href="/home"><svg></svg><span><span>ホーム</span></span></a><a href="/rank"><span>ランキング</span></a></nav></header>
<div><span>公開カテゴリ</span></div><main><h1>物語の始まり</h1><a href="/register"><span><b>登録する</b></span></a><button type="button"><span><span>詳細</span></span></button><div id="carousel"><img alt=""/></div>${Array.from({length:80},(_,i)=>`<p>文章の段落 ${i+1}</p>`).join('')}<h2><a href="/next">次の話</a></h2><form><input type="search" value="DO_NOT_CAPTURE"/><button type="submit">検索</button><span>FORM_PRIVATE</span></form><iframe src="https://frame.example/"></iframe><div data-private>PRIVATE_VALUE</div><div class="hidden"><p>HIDDEN_VALUE</p><input type="password" value="SECRET_VALUE"/></div></main>`;
(async()=>{
const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',headless:true});try{
const page=await browser.newPage({viewport:{width:440,height:500}});
const requests=[];page.on('request',req=>requests.push(req.url()));
await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:r.request().url()===url?fixture:'<html>FRAME_PRIVATE</html>'}));
await page.goto(url);await page.waitForLoadState('networkidle');const originBaseline=requests.length;const cdp=await page.context().newCDPSession(page);await cdp.send('Page.enable');const {frameTree}=await cdp.send('Page.getFrameTree');const {executionContextId}=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwDocumentFixture'});
async function evalWorld(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await evalWorld(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const command=(op,arg,after=null)=>evalWorld(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const links=await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href')));
// Start mid-chapter. A viewport-first inventory would scramble both native
// context and stable analysis ordinals around the two viewport boundaries.
await page.evaluate(()=>scrollTo(0,900));
const initialScroll=await page.evaluate(()=>scrollY);
assert(initialScroll>0);
const captured=await command('read',[0,512,0,-2,true,false]);assert.equal(captured[0],key);
const all=captured[1];assert.equal(all.length,87,'whole eligible inventory in ONE renderer projection');assert.equal(captured[3],false);
assert(all.every(r=>!/PRIVATE|HIDDEN|SECRET|DO_NOT_CAPTURE/.test(r[0])),'no forms, hidden or private data');
assert(all.some(r=>r[0]==='文章の段落 80')&&all.some(r=>r[0]==='ホーム')&&all.some(r=>r[0]==='詳細'&&r[2]==='button'));
assert.deepEqual(all.filter(r=>r[2]==='p').map(r=>r[0]),
  Array.from({length:80},(_,i)=>'文章の段落 '+(i+1)),'chapter order must not depend on scroll');
assert.deepEqual(all.map(r=>r[1]),Array.from({length:87},(_,i)=>i+1));
assert.equal(await page.evaluate(()=>scrollY),initialScroll);
const original=all.map(r=>r[0]);const translated=original.map((_,i)=>`Deutsch ${i+1}`);
assert.deepEqual(await command('read',[0,512,0,-2,true,false]),[],'inventory is single use');
assert.deepEqual(await command('check',original),[key,true]);
// Only exact frozen slots may be sent or patched. A user scroll, a cosmetic
// class mutation and layout-only displacement of the same text must not revoke.
await page.evaluate(()=>{
  document.body.style.paddingTop='16px';
  document.querySelector('main > p').classList.add('cosmetic');
  document.querySelector('#carousel').replaceChildren(document.createElement('img'));
  const decoration=document.createElement('span');
  document.querySelector('main').prepend(decoration);
  decoration.remove();
  scrollTo(0,600);
});
// The page inserts a duplicate between batch checks. Reflow and new
// ordinal positions cannot transfer the reviewed slot to its new sibling.
await page.locator('main > p').first().evaluate(p=>{
  const copy=p.cloneNode(true);
  copy.id='late-copy';
  p.before(copy);
});
for(const [fontSize,top] of [[22,1400],[19,250],[20,750]]){
  await page.evaluate(([size,y])=>{
    document.querySelector('main').style.fontSize=size+'px';
    scrollTo(0,y);
  },[fontSize,top]);
  assert.deepEqual(await command('check',original),[key,true]);
}
const scrollBefore=await page.evaluate(()=>scrollY);
assert(scrollBefore>0);
assert.deepEqual(await command('check',original),[key,true]);
assert.deepEqual(await command('apply',original,translated),[key,true]);
assert.equal(await page.evaluate(()=>scrollY),scrollBefore);assert.deepEqual(await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href'))),links);
assert.equal(await page.locator('#late-copy').textContent(),'文章の段落 1');
assert.deepEqual(await page.locator('main > p:not(#late-copy)').allTextContents(),
  translated.filter((_,i)=>all[i][2]==='p'));
await page.locator('#late-copy').evaluate(p=>{p.textContent='New live paragraph';});
assert.deepEqual(await command('undo',translated,original),[key,true]);
assert.equal(await page.locator('#late-copy').textContent(),'New live paragraph');
await page.locator('#late-copy').evaluate(p=>p.remove());
assert.deepEqual(await page.locator('main > p').allTextContents(),original.filter((_,i)=>all[i][2]==='p'));
assert.equal(requests.length,originBaseline,'capture/check/apply/undo must not request the origin');console.log('PASS zero new origin requests; one document inventory (87 slots), one exact patch, undo, private exclusion, no automatic scroll or changed links; tolerated user scroll, cosmetic/layout and unrelated carousel changes');
// Whole-node moves do not mutate the text or its parent. A round trip
// still retires the frozen source, even though the final DOM is identical.
const moved=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwMovedBlock'});
async function movedEval(expression){
  const r=await cdp.send('Runtime.evaluate',{expression,contextId:moved.executionContextId,returnByValue:true});
  if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));
  return r.result.value;
}
await movedEval(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const movedCommand=(op,arg,after=null)=>movedEval(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const beforeMove=await movedCommand('read',[0,512,0,-2,true,false]);
assert.deepEqual(beforeMove[1],all);
await page.locator('main > p').nth(35).evaluate(p=>{
  const next=p.nextElementSibling;
  next.after(p);
  next.before(p);
});
assert.deepEqual(await movedCommand('check',original),[key,false]);
assert.deepEqual(await movedCommand('apply',original,translated),[key,false]);
assert.equal(await page.locator('main > p').nth(35).textContent(),'文章の段落 36');
assert.equal(requests.length,originBaseline);
await page.reload();await page.waitForLoadState('networkidle');const freshBaseline=requests.length;const freshTree=await cdp.send('Page.getFrameTree');const fresh=await cdp.send('Page.createIsolatedWorld',{frameId:freshTree.frameTree.frame.id,worldName:'HarwDocumentStale'});
async function freshEval(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:fresh.executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await freshEval(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const freshCommand=(op,arg,after=null)=>freshEval(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const first=await freshCommand('read',[0,512,0,-2,true,false]);assert.equal(first[1].length,87);
const originals=first[1].map(r=>r[0]);
// A new form focus or CSS-hidden captured target must still prevent dispatch.
await page.locator('input[type=search]').focus();
assert.deepEqual(await freshCommand('check',originals),[key,false]);
await page.locator('input[type=search]').evaluate(x=>x.blur());
await page.locator('main > p').nth(79).evaluate(x=>x.classList.add('hidden'));
assert.deepEqual(await freshCommand('check',originals),[key,false]);
await page.locator('main > p').nth(79).evaluate(x=>x.classList.remove('hidden'));
assert.deepEqual(await freshCommand('check',originals),[key,true]);
// CharacterData/structural changes still revoke, including after scrolling.
await page.locator('main > p').nth(79).evaluate(x=>{x.textContent='Changed after document consent'});
assert.deepEqual(await freshCommand('check',originals),[key,false]);assert.deepEqual(await freshCommand('apply',originals,originals.map(()=> 'Wrong')),[key,false]);
assert.equal(requests.length,freshBaseline,'stale validation must not request the origin');console.log('PASS zero new origin requests; stale offscreen source prevents whole-document patch');
}finally{await browser.close()}})().catch(e=>{console.error(e);process.exit(1)});
