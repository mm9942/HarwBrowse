// Synthetic line-broken article body; no network to real websites.
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs');const path=require('node:path');
const src=fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap=src.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url='https://fiction.example/story',key='fixture-flow';
const html='<!doctype html><meta charset="utf-8"><style>body{margin:0;font:18px sans-serif}main{padding:10px}</style><main><h1>Title</h1><div id="synopsis">First paragraph<br>Second <strong>inline phrase</strong> in prose<br><br>Third paragraph</div><p id="more">Fourth paragraph<br>Fifth paragraph</p><form><div>PRIVATE_FORM<br>NOT_PERMITTED</div></form><div data-private>PRIVATE_SCOPE<br>NOT_PERMITTED</div></main>';
(async()=>{const browser=await chromium.launch({executablePath:process.env.CHROMIUM,headless:true});
try{const page=await browser.newPage({viewport:{width:440,height:500}});
const requests=[];page.on('request',req=>requests.push(req.url()));
await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:html}));await page.goto(url);await page.waitForLoadState('networkidle');const originBaseline=requests.length;
const cdp=await page.context().newCDPSession(page);await cdp.send('Page.enable');
const {frameTree}=await cdp.send('Page.getFrameTree');const {executionContextId}=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwFlow'});
async function evalWorld(expression){const r=await cdp.send('Runtime.evaluate',{expression,contextId:executionContextId,returnByValue:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
await evalWorld(`globalThis.HarwArticleSignal={postMessage(){}};${bootstrap.replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'))}`);
const command=(op,arg,after=null)=>evalWorld(`globalThis.__harwWorldV1(${JSON.stringify([key,op,url,arg,after])})`).then(JSON.parse);
const captured=await command('read',[0,512,0,-2,true,false]);assert.equal(captured[0],key);
const rows=captured[1];const values=rows.map(r=>r[0]);
assert.deepEqual(values, ['Title','First paragraph','Second ','inline phrase',' in prose','Third paragraph','Fourth paragraph','Fifth paragraph']);
const group=rows.map(r=>r[3]);assert.equal(group[2],group[3]);assert.equal(group[3],group[4]);assert.notEqual(group[1],group[2]);assert.notEqual(group[4],group[5]);assert.notEqual(group[6],group[7]);
assert(rows.every(r=>!/PRIVATE|NOT_PERMITTED/.test(r[0])));
const translated=values.map((_,i)=>'Translated '+(i+1));const brCount=await page.locator('#synopsis br,#more br').count();
assert.deepEqual(await command('check',values),[key,true]);assert.deepEqual(await command('apply',values,translated),[key,true]);assert.equal(await page.locator('#synopsis br,#more br').count(),brCount);
assert.equal(await page.locator('#synopsis strong').textContent(),'Translated 4');assert.deepEqual(await command('undo',translated,values),[key,true]);
assert.equal(await page.locator('#synopsis strong').textContent(),'inline phrase');assert.equal(requests.length,originBaseline,'capture/check/apply/undo must not request the origin');console.log('PASS zero new origin requests; line-broken prose, protected inline groups, exact patch and restore, private exclusion');
}finally{await browser.close()}})().catch(e=>{console.error(e);process.exit(1)});
