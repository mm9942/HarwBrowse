// Test-only Chromium transport for ChromiumEntryTest. The Kotlin side supplies
// the actual WebKit bootstrap, typed commands and one-use receipts. There is no
// provider client here, and no network request is allowed to leave the fixture.
'use strict';
const readline = require('node:readline');
const {chromium} = require('playwright');
const assert = require('node:assert/strict');

const origin = 'https://reading.example.org';
const url = origin + '/page';
const reply = message => process.stdout.write(JSON.stringify(message)+'\n');
const story = '<!doctype html><html lang="ja"><head><meta charset=utf-8>'+
  '<style>body{margin:12px;font:18px sans-serif}main{padding:6px}h1{font-size:23px}</style></head>'+
  '<body><main><h1>港の朝</h1><p id="line">青い<a href="/boat">小舟</a>が来た。</p>'+
  '<p id="secret" data-private>非公開</p>'+
  '<form><input value="unshared"><p>保護された場所</p></form>'+
  '<p id="later" style="margin-top:980px">夕暮れ</p></main></body></html>';

async function serve() {
  const browser=await chromium.launch({executablePath:process.env.HARWBROWSE_TEST_CHROMIUM,headless:true});
  try {
    const ctx=await browser.newContext({viewport:{width:390,height:720},serviceWorkers:'block'});
    const visits=[];
    await ctx.route('**/*', async route=>{
      visits.push(route.request().url());
      if(route.request().url()!==url || !route.request().isNavigationRequest())
        return route.abort();
      return route.fulfill({status:200,contentType:'text/html; charset=utf-8',body:story});
    });
    const page=await ctx.newPage();
    const cdp=await ctx.newCDPSession(page);
    let realm;
    const name='HarwArticleIsolatedV1';
    await cdp.send('Page.enable');
    cdp.on('Runtime.executionContextCreated', ({context})=>{
      if(context.name===name) realm=context.id;
    });
    await cdp.send('Runtime.enable');
    const isolated=async expression=>{
      assert.ok(realm);
      const res=await cdp.send('Runtime.evaluate',{expression,contextId:realm,returnByValue:true});
      assert.ok(!res.exceptionDetails);
      return res.result.value;
    };
    for await(const line of readline.createInterface({input:process.stdin,crlfDelay:Infinity})) {
      const q=JSON.parse(line);
      if(q.op==='close')break;
      let value;
      if(q.op==='open') {
        assert.equal(q.url,url);
        assert.equal(q.world,name);
        assert.match(q.signal,/^HarwArticleSignal_[0-9a-f]{32}$/);
        assert.equal(visits.length,0);
        const shim='globalThis.__events=[];globalThis.'+q.signal+
          '=Object.freeze({postMessage:message=>__events.push(message)});';
        await cdp.send('Page.addScriptToEvaluateOnNewDocument',{source:shim+q.source,worldName:name});
        await page.goto(url);
        assert.equal(await page.evaluate(()=>Object.keys(globalThis).some(k=>k.startsWith('HarwArticleSignal_'))),false);
      } else if(q.op==='issue') {
        assert.match(q.source,/^globalThis\.__harwWorldV1_[0-9a-f]{64}\(JSON\.parse\(new TextDecoder/);
        value=await isolated(q.source);
        assert.equal(typeof value,'string');
      } else if(q.op==='extend') {
        // A second portion of the *same loaded document*. No user content
        // or command-provided markup is accepted by the fixture.
        await page.evaluate(()=>{
          const main=document.querySelector('main');
          for(const text of ['レナはノアという港町に着いた。','風がやんだ。','海は静かだった。',
              'ノアという子がレナを迎えた。',null,'小舟が揺れた。','雲が流れた。','灯りがともった。','波が光った。']) {
            const p=document.createElement('p');
            p.className='continued';
            if(text!==null) p.textContent=text;
            else {
              const a=document.createElement('a');
              a.href='/karte';a.title='ATTR-NUR-LOKAL';a.textContent='地図へ';
              p.append('澪は「',a,'」とささやいた。');
            }
            main.appendChild(p);
          }
        });
      } else if(q.op==='mutate') {
        await page.evaluate(()=>document.querySelector('#line').firstChild.data='改訂後');
      } else if(q.op==='inspect') {
        value=await page.evaluate(()=>({
          heading:document.querySelector('h1').textContent,
          line:document.querySelector('#line').textContent,
          link:document.querySelector('a').getAttribute('href'),
          form:document.querySelector('input').value,
          secret:document.querySelector('#secret').textContent,
          later:document.querySelector('#later').textContent,
          continuation:Array.from(document.querySelectorAll('.continued'),p=>p.textContent),
          map:document.querySelector('.continued a')?.outerHTML,
          lang:document.documentElement.lang,
          y:scrollY
        }));
      } else throw Error('Unknown test operation');
      assert.deepEqual(visits,[url]);
      reply({value,events:await isolated('globalThis.__events.splice(0)')});
    }
  } finally {
    await browser.close();
  }
}
serve().catch(e=>{console.error(e);process.exitCode=1;});
