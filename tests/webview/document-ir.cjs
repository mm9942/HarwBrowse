// Real isolated Chromium world; synthetic loaded document, all requests intercepted.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap = source.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url='https://fiction.example/story', key='fixture-document';
const fixture=`<!doctype html><meta charset="utf-8"><style>body{margin:0;font:20px sans-serif} header,main{padding:10px} nav{display:flex;gap:12px} svg{width:24px;height:24px} p{margin:25px 0}.hidden{display:none} iframe{display:none}</style>
<header><nav><a href="/home"><svg></svg><span><span>ホーム</span></span></a><a href="/rank"><span>ランキング</span></a></nav></header>
<div><span>公開カテゴリ</span></div><main><h1>物語の始まり</h1><a href="/register"><span><b>登録する</b></span></a><button type="button"><span><span>詳細</span></span></button><div id="carousel"><img alt=""/></div>${Array.from({length:24},(_,i)=>`<p>文章の段落 ${i+1}</p>`).join('')}<h2><a href="/next">次の話</a></h2><form><input type="search" value="DO_NOT_CAPTURE"/><button type="submit">検索</button><span>FORM_PRIVATE</span></form><iframe src="https://frame.example/"></iframe><div data-private>PRIVATE_VALUE</div><div class="hidden"><p>HIDDEN_VALUE</p><input type="password" value="SECRET_VALUE"/></div></main>`;
(async()=>{
const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',headless:true});try{
const page=await browser.newPage({viewport:{width:440,height:500}});
await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:r.request().url()===url?fixture:'<html>FRAME_PRIVATE</html>'}));
await page.goto(url);const cdp=await page.context().newCDPSession(page);await cdp.send('Page.enable');const {frameTree}=await cdp.send('Page.getFrameTree');const {executionContextId}=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwDocumentFixture'});
async function evalWorld(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await evalWorld(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const command=(op,arg,after=null)=>evalWorld(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const links=await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href')));let anchor=0,all=[],last,translated;
for(let batch=0;batch<4;batch++) {
  const captured=await command('read',[0,16,anchor,-1,true,false]);assert.equal(captured[0],key,'explicit loaded-document projection must not be restricted to the panel viewport');
  const rows=captured[1];if(!rows.length)break;
  assert(rows.length<=16);assert(rows.every(r=>!/PRIVATE|HIDDEN|SECRET|DO_NOT_CAPTURE/.test(r[0])),'no forms, hidden or private data');
  assert(rows.every(r=>r[1]>anchor),'no repeated slots');all.push(...rows);anchor=rows.at(-1)[1];last=rows.map(r=>r[0]);translated=last.map((_,i)=>`Deutsch ${batch+1}-${i+1}`);
  assert.deepEqual(await command('check',last),[key,true]);assert.deepEqual(await command('apply',last,translated),[key,true]);
  if(!captured[3])break;
}
assert.equal(all.length,31,'full admitted inventory across two bounded batches including offscreen prose');
assert(all.some(r=>r[0]==='文章の段落 24'));assert(all.some(r=>r[0]==='ホーム')&&all.some(r=>r[0]==='登録する')&&all.some(r=>r[0]==='公開カテゴリ')&&all.some(r=>r[0]==='詳細'&&r[2]==='button')); assert(all.some(r=>r[2]==='nav')&&all.some(r=>r[2]==='h')&&all.some(r=>r[2]==='label'));
assert.equal(await page.evaluate(()=>scrollY),0,'never move viewport');assert.deepEqual(await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href'))),links);
assert.deepEqual(await command('undo',translated,last),[key,true]);assert.equal(await page.locator('main > p').nth(23).textContent(),'文章の段落 24');assert.equal(await page.locator('h1').textContent(),'物語の始まり');
console.log('PASS complete admitted inventory, bounded batches, no private text, unchanged links, no scroll, undo all');
await page.reload();const freshTree=await cdp.send('Page.getFrameTree');const fresh=await cdp.send('Page.createIsolatedWorld',{frameId:freshTree.frameTree.frame.id,worldName:'HarwDocumentStale'});
async function freshEval(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:fresh.executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await freshEval(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const freshCommand=(op,arg,after=null)=>freshEval(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const first=await freshCommand('read',[0,16,0,-1,true,false]);assert.equal(first[1].length,16);
const originals=first[1].map(r=>r[0]);assert.deepEqual(await freshCommand('apply',originals,originals.map(()=> 'Deutsch')),[key,true]);
await page.locator('main > p').nth(23).evaluate(x=>{x.textContent='Changed after document consent'});
assert.deepEqual(await freshCommand('read',[0,16,first[1].at(-1)[1],-1,true,false]),[],'no newly changed pending literal may be dispatched');
console.log('PASS frozen unsent slot mutation rejects continuation');
}finally{await browser.close()}})().catch(e=>{console.error(e);process.exit(1)});
