// Actual Chromium DOM on synthetic HTTPS pages, no external traffic.
// Usage: NODE_PATH=<directory containing playwright> node tests/webview/foreground-ir.cjs
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap = source.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url='https://fiction.example/story', key='fixture-generation';
const fixture=`<!doctype html><meta charset="utf-8"><style>body{margin:0;font:22px sans-serif} header,main{padding:10px} nav{display:flex;gap:12px} svg{width:24px;height:24px} h1{font-size:25px} .hidden{display:none} iframe{display:none}</style>
<header><nav><a href="/home"><svg></svg><span>ホーム</span></a><a href="/rank"><span>ランキング</span></a></nav></header>
<main><h1>物語の始まり</h1><p>晴れた朝です。</p><div id="carousel"><img alt=""/></div><article><h2><a href="/next">次の話</a></h2><p>小さな町に旅人が来た。</p></article><form><input type="search" value="DO_NOT_CAPTURE"/><button type="submit">検索</button><span>FORM_PRIVATE</span></form><iframe src="https://frame.example/"></iframe><div data-private>PRIVATE_VALUE</div><div class="hidden"><input type="password" value="SECRET_VALUE"/></div></main>`;
(async()=>{
const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',headless:true});try{
const page=await browser.newPage({viewport:{width:440,height:900}});
await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:r.request().url()===url?fixture:'<html>FRAME_PRIVATE</html>'}));
await page.goto(url);const cdp=await page.context().newCDPSession(page);await cdp.send('Page.enable');const {frameTree}=await cdp.send('Page.getFrameTree');const {executionContextId}=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwFixture'});
async function evalWorld(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await evalWorld(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const command=(op,arg,after=null)=>evalWorld(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const captured=await command('read',[0,16,0,800,true,false]);console.log('captured',JSON.stringify(captured));assert.equal(captured[0],key,'foreground page with unrelated search and hidden password form must not be globally blocked');assert(captured[1].some(r=>r[2]==='nav') && captured[1].some(r=>r[2]==='h') && captured[1].some(r=>r[2]==='p'),'IR must include navigation, headings and prose in the reviewed viewport');assert(captured[1].every(r=>!/PRIVATE|SECRET|DO_NOT_CAPTURE/.test(r[0])),'no forms, hidden or private data');
const before=captured[1].map(r=>r[0]);const translated=before.map((_,i)=>`Deutsch ${i+1}`);const links=await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href')));await page.locator('#carousel').evaluate(x=>{x.textContent='andere Bilder'});
assert.deepEqual(await command('check',before),[key,true],'unrelated carousel change does not invalidate exact captured slots');assert.deepEqual(await command('apply',before,translated),[key,true]);assert.deepEqual(await page.locator('a').evaluateAll(a=>a.map(x=>x.getAttribute('href'))),links);assert.deepEqual(await command('undo',translated,before),[key,true]);console.log('PASS real DOM capture, unrelated mutation, apply/undo, unchanged links');
// A separate new document/isolated world; changed selected source must not apply.
await page.reload();const freshTree=await cdp.send('Page.getFrameTree');const freshWorld=await cdp.send('Page.createIsolatedWorld',{frameId:freshTree.frameTree.frame.id,worldName:'HarwFixtureStale'});
async function freshEval(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:freshWorld.executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await freshEval(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const freshCommand=(op,arg,after=null)=>freshEval(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const freshCaptured=await freshCommand('read',[0,16,0,800,true,false]);assert(freshCaptured[1].length>=3);const exact=freshCaptured[1].map(r=>r[0]);await page.locator('h1').evaluate(x=>{x.textContent='Changed heading'});assert.deepEqual(await freshCommand('apply',exact,exact.map(()=> 'Wrong')),[key,false]);assert.equal(await page.locator('h1').textContent(),'Changed heading');console.log('PASS stale protected source rejected');
}finally{await browser.close()}})().catch(e=>{console.error(e);process.exit(1)});
