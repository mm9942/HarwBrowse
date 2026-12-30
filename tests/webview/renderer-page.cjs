// Run with CHROMIUM=/usr/bin/chromium node tests/webview/renderer-page.cjs.
// The page is synthesized in memory. No website, provider, Android signing
// inputs, saved account or third-party text is involved.
const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const {readFileSync} = require('node:fs');
const {resolve} = require('node:path');
const {chromium} = require('playwright');
const source = readFileSync(resolve(__dirname, '../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'), 'utf8');
const bootstrap = source.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url = 'https://fiction.example/chapter';
let passed = 0;

async function scenario(browser, name, body, check) {
  if (process.env.HB_SCENARIO && !name.includes(process.env.HB_SCENARIO)) return;
  const ctx = await browser.newContext({viewport: {width: 390, height: 720}, serviceWorkers: 'block'});
  const requests = [];
  await ctx.route('**/*', r => {
    requests.push(r.request().url());
    return r.request().url() === url
      ? r.fulfill({contentType: 'text/html', body: '<!doctype html><html lang="ja"><meta charset=utf-8><style>body{margin:12px;font:18px sans-serif}main{padding:8px}</style>' + body})
      : r.abort();
  });
  try {
    const page = await ctx.newPage();
    await page.goto(url);
    const cdp = await ctx.newCDPSession(page);
    await cdp.send('Page.enable');
    const {frameTree} = await cdp.send('Page.getFrameTree');
    const {executionContextId} = await cdp.send('Page.createIsolatedWorld', {
      frameId: frameTree.frame.id, worldName: 'SyntheticRendererIR'
    });
    async function evaluate(expression) {
      const reply = await cdp.send('Runtime.evaluate', {expression, contextId: executionContextId, returnByValue: true});
      if (reply.exceptionDetails) throw Error(JSON.stringify(reply.exceptionDetails));
      return reply.result.value;
    }
    const key = randomUUID();
    await evaluate("globalThis.events=[];globalThis.HarwArticleSignal={postMessage:m=>events.push(m)};" +
      bootstrap.replace('__NAV_DATA__', Buffer.from(JSON.stringify([url,key,2])).toString('base64')));
    const send = (op, arg, after = null, proof = null) => evaluate('globalThis.__harwWorldV1(' +
      JSON.stringify([key,op,url,arg,after,proof]) + ')').then(JSON.parse);
    async function read(bound = -2, limit = 512, anchor = 0) {
      const reply = await send('read',[0,limit,anchor,bound,true,bound===0,2]);
      assert.equal(reply[0],key);
      assert.equal(reply[2],bound);
      return reply[1];
    }
    async function command(op, rows, input, output, expected, correct = true) {
      const ticket = randomUUID();
      const proof = [ticket, rows.map(([text,id,role,group]) => [id,group,role])];
      const answer = await send(op,input,output,proof);
      assert.deepEqual(answer, correct && op !== 'check' ? [key,true,ticket,expected] : [key,correct,ticket],name);
    }
    await check({page, read, command, send, key, evaluate});
    assert.deepEqual(requests, [url], 'no source re-fetch or external data');
    console.log('PASS ' + name);
    passed++;
  } finally { await ctx.close(); }
}

const story = '<main><h1>港の朝</h1><p>青い<a href="/boat">小舟</a>が来た。</p></main>';
const original = ['港の朝','青い','小舟','が来た。'];
const german = ['Morgen am Hafen','Ein blaues ','Boot',' kam an.'];

(async () => {
  const browser = await chromium.launch({executablePath: process.env.CHROMIUM || '/usr/bin/chromium', headless: true});
  try {
    await scenario(browser, 'strict identity, selection, literal readback and exact undo', story,
      async ({page, read, command, send, key}) => {
        assert.deepEqual(await send('read',[0,512,0,-2,true,false]), [], 'no downgrade of native read');
        const dom = await page.locator('main').innerHTML();
        const rows = await read();
        assert.deepEqual(rows, [['港の朝',1,'h',1],['青い',2,'p',2],['小舟',3,'p',2],['が来た。',4,'p',2]]);
        await page.locator('a').evaluate(a => {
          window.link = a;
          document.getSelection().setBaseAndExtent(a.firstChild, 2, a.firstChild, 0);
        });
        assert.deepEqual(await send('apply',original,german),[key,false],'cannot downgrade capture');
        for (const field of [1,2,3]) {
          const bad = structuredClone(rows);
          bad[3][field] = field===2 ? 'nav' : 1;
          await command('apply',bad,original,german,null,false);
        }
        await command('apply',rows,original,[...german.slice(0,-1),'<b>Tag</b>'],null,false);
        await command('apply',rows,[...original.slice(0,-1),'別の話'],german,null,false);
        assert.equal(await page.locator('main').innerHTML(),dom);
        await command('check',rows,original,null);
        await command('apply',rows,original,german,german);
        assert.equal(await page.locator('p').textContent(),'Ein blaues Boot kam an.');
        assert.deepEqual(await page.evaluate(() => [link===document.querySelector('a'), link.getAttribute('href'),
          String(getSelection()), getSelection().anchorOffset, document.documentElement.lang]),
          [true,'/boat','Boot',4,'ja']);
        await command('undo',rows,german,original,original);
        assert.equal(await page.locator('main').innerHTML(),dom);
        assert.equal(await page.evaluate(() => String(getSelection())),'小舟');
      });
    await scenario(browser, 'changed applied leaf prevents every restore write', story,
      async ({page, read, command}) => {
        const rows = await read();
        await command('apply',rows,original,german,german);
        await page.locator('a').evaluate(a => { a.firstChild.data='Changed by page'; });
        const changed = await page.locator('main').innerHTML();
        await command('undo',rows,german,original,null,false);
        assert.equal(await page.locator('main').innerHTML(),changed);
      });

    await scenario(browser, 'late text mutation or same-value replacement cannot be committed', story,
      async ({page, read, command}) => {
        const rows = await read();
        await command('check',rows,original,null);
        await page.locator('a').evaluate(a => a.replaceWith(a.cloneNode(true)));
        await command('apply',rows,original,german,null,false);
        assert.equal(await page.locator('h1').textContent(),original[0]);
      });

    await scenario(browser, 'whole document excludes form outputs, hidden paint and private ownership',
      '<form id="search"><input type="search"></form><output form="search"><span>Nur intern</span></output>'+
      '<p style="mask-image:linear-gradient(transparent, transparent)">Maskiert</p>'+
      '<p style="color:color(srgb 1 0 0 / 0)">Unsichtbar</p><main><p>朝です。</p></main>',
      async ({page,read,command}) => {
        const rows = await read();
        assert.deepEqual(rows.map(r => r[0]), ['朝です。']);
        await command('check',rows,['朝です。'],null);
        await page.locator('main').evaluate(e => { e.style.cssText='height:0; overflow:hidden'; });
        await command('check',rows,['朝です。'],null,null,false);
        await command('apply',rows,['朝です。'],['Morgen.'],null,false);
        assert.equal(await page.locator('main p').textContent(),'朝です。');
      });

    await scenario(browser, 'authorized excerpt refuses later form focus and mask even before observer delivery',
      '<main><p>夏の風</p></main><form><input type="search"></form>', async ({page,read,command})=>{
        const rows=await read(850,16);
        assert.deepEqual(rows.map(row=>row[0]),['夏の風']);
        await page.locator('input').focus();
        await command('check',rows,['夏の風'],null,null,false);
        await command('apply',rows,['夏の風'],['Sommerwind'],null,false);
        assert.equal(await page.locator('p').textContent(),'夏の風');
      });

    await scenario(browser, 'measured API excerpt contains only reviewed visible reading slots',
      '<nav><p>目次</p><a href="/index">案内</a></nav>'+story+
      '<form><input type="search" value="PRIVATE"><p>連絡先</p></form><p data-private>限定</p>'+
      '<main style="margin-top:700px"><p>次の章</p></main>', async ({page,send,command,key})=>{
        const reply=await send('read',[0,8,0,490,false,false,2]);
        assert.equal(reply[0],key);
        assert.equal(reply[2],490);
        const rows=reply[1];
        assert.deepEqual(rows.map(r=>r[0]),original);
        await command('check',rows,original,null);
        await command('apply',rows,original,german,german);
        assert.equal(await page.locator('nav p').textContent(),'目次');
        assert.equal(await page.locator('input').inputValue(),'PRIVATE');
        assert.equal(await page.locator('main a').getAttribute('href'),'/boat');
        assert.equal(await page.locator('main p').last().textContent(),'次の章');
        assert.deepEqual(await send('read',[0,8,rows.at(-1)[1],0,true,true,2]),[]);
        await page.evaluate(()=>window.scrollBy(0,280));
        await command('undo',rows,german,original,original);
        assert.equal(await page.locator('main h1').textContent(),'港の朝');
      });
    await scenario(browser, 'measured empty review can be re-opened after a deliberate scroll',
      '<nav><a href="/index">案内</a></nav><main style="padding-top:800px"><p>花です。</p></main>',
      async ({page,send})=>{
        const args=[0,8,0,490,false,false,2];
        assert.deepEqual((await send('read',args))[1],[]);
        await page.evaluate(()=>{document.body.style.paddingBottom="800px"; window.scrollBy(0,750);});
        await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve()))));
        const rows=(await send('read',args))[1];
        assert.deepEqual(rows.map(r=>r[0]),['花です。']);
      });
    await scenario(browser, 'measured API excerpt refuses dispatch after a scroll',
      story+'<main style="height:1100px"></main>', async ({page,send,command})=>{
        const rows=(await send('read',[0,8,0,490,false,false,2]))[1];
        assert.deepEqual(rows.map(r=>r[0]),original);
        await page.evaluate(()=>window.scrollBy(0,20));
        for(const [op,after] of [['check',null],['apply',german]]) {
          const response=await send(op,original,after,[randomUUID(),rows.map(([,id,role,group])=>[id,group,role])]);
          // A queued scroll listener can retire the world before the command.
          assert.ok(response.length===0 || response[1]===false);
        }
        assert.equal(await page.locator('h1').textContent(),'港の朝');
      });

    await scenario(browser, 'moving the entire measured block out and back revokes the review',
      story,async ({page,send,command})=>{
        const rows=(await send('read',[0,8,0,490,false,false,2]))[1];
        assert.deepEqual(rows.map(r=>r[0]),original);
        await page.evaluate(()=>{
          const parent=document.querySelector('main');
          const group=parent.querySelector('p');
          group.remove();parent.appendChild(group);
        });
        await command('check',rows,original,null,null,false);
        await command('apply',rows,original,german,null,false);
        assert.equal(await page.locator('h1').textContent(),'港の朝');
      });

    await scenario(browser, 'Japanese writing direction and punctuation stay tied to the link and original IDs',
      '<main style="writing-mode:vertical-rl;height:300px"><p>「<a href="/harbor">港</a>です」</p><p>水辺</p>'+
      '<p style="text-combine-upright:all">42</p><p>第2024話</p><p>1234</p></main>',
      async ({page,read,command})=>{
        const before=await page.locator('main').innerHTML();
        const rows=await read(850,8);
        const input=rows.map(r=>r[0]);
        assert.deepEqual(input,['「','港','です」','水辺','42']);
        const output=['„Das ist der ','Hafen','“','Am Ufer','42'];
        assert.deepEqual(rows.slice(0,3).map(r=>r[3]),[rows[0][1],rows[0][1],rows[0][1]]);
        await command('apply',rows,input,output,output);
        assert.equal(await page.locator('p').first().textContent(),'„Das ist der Hafen“');
        assert.equal(await page.locator('a').getAttribute('href'),'/harbor');
        assert.equal(await page.locator('a').textContent(),'Hafen');
        assert.equal(await page.locator('main').evaluate(m=>getComputedStyle(m).writingMode),'vertical-rl');
        await command('undo',rows,output,input,input);
        assert.equal(await page.locator('main').innerHTML(),before);
      });

    await scenario(browser, 'navigation labels change without exchanging link targets or accessible metadata',
      '<nav><a href="/before">前へ</a> <a href="/after">次へ</a> <a aria-label="案内" href="/help">手引き</a></nav>'+
      '<form><button>非公開</button></form>',async ({page,read,command})=>{
        const before=await page.locator('nav').innerHTML();
        const rows=await read(0,8);
        const input=rows.map(r=>r[0]);
        assert.deepEqual(input,['前へ','次へ']);
        assert.deepEqual(rows.map(r=>r[2]),['nav','nav']);
        const output=['Zurück','Weiter'];
        await command('apply',rows,input,output,output);
        assert.deepEqual(await page.locator('a').evaluateAll(links=>links.map(a=>[a.getAttribute('href'),a.textContent,a.getAttribute('aria-label')])),
          [['/before','Zurück',null],['/after','Weiter',null],['/help','手引き','案内']]);
        await command('undo',rows,output,input,input);
        assert.equal(await page.locator('nav').innerHTML(),before);
      });

    for(const bound of [-2,0,850]) {
      await scenario(browser, 'Japanese BR structure and private annotation boundary ' + bound,
        '<main><p>\n  朝の港\t</p><div id="lines" style="line-height:2.2">風が吹く。<br>花が<!-- never send -->咲く。<br>山に<ruby>雲<rt>くも</rt></ruby>が見えた。</div>'+
        '<span data-private>Weglassen</span></main>', async ({page, read, command})=>{
          const body=await page.locator('main').innerHTML();
          const rows=await read(bound,bound===-2?512:bound===0?8:16);
          const values=rows.map(r=>r[0]);
          assert.deepEqual(values,['朝の港','風が吹く。','花が','咲く。','山に','が見えた。']);
          assert.equal(rows[2][3],rows[3][3]); assert.notEqual(rows[4][3],rows[5][3]);
          const translated=['Der Hafen am Morgen','Es weht ein Wind.','Blumen ','blühen.','Am Berg ',' waren zu sehen.'];
          await command('apply',rows,values,translated,translated);
          assert.equal(await page.locator('main p').textContent(),'\n  Der Hafen am Morgen\t');
          assert.equal(await page.locator('rt').textContent(),'くも');
          assert.equal(await page.locator('br').count(),2);
          await command('undo',rows,translated,values,values);
          assert.equal(await page.locator('main').innerHTML(),body);
        });
    }

    await scenario(browser, 'partially occluded Japanese group must not leave the viewport',
      '<main><p>安全。</p><p id="covered">花が<!-- split -->咲く。</p></main>', async ({page,read})=>{
        await page.locator('#covered').evaluate(e=>{
          const range=document.createRange();
          range.selectNodeContents(e.lastChild);
          const b=range.getBoundingClientRect();
          const overlap=document.createElement('div');
          overlap.style.cssText='position:fixed;z-index:10;width:4px;height:4px;background:white;'+
            'left:'+b.left+'px;top:'+(b.bottom-4)+'px';
          document.body.appendChild(overlap);
          if(document.elementFromPoint(b.left+1,b.bottom-1)!==overlap)throw Error('missing cover');
        });
        assert.deepEqual((await read(850,16)).map(row=>row[0]),['安全。']);
      });
    for (const all of [true,false]) {
      await scenario(browser, 'original survives unrelated banner updates across direct sections · '+all,
        '<aside id="other"></aside><main><p>朝の港</p><p>赤い花</p></main>', async ({page,read,command})=>{
          const rows=await read(0,1);
          assert.deepEqual(rows.map(row=>row[0]), ['朝の港']);
          await command('apply',rows,['朝の港'],['Hafen'],['Hafen']);
          await page.locator('#other').evaluate(b=>{b.textContent='Spätere Meldung';});
          const next=await read(0,1,rows[0][1]);
          assert.deepEqual(next.map(row=>row[0]), ['赤い花']);
          if(all) {
            await command('apply',next,['赤い花'],['Rote Blume'],['Rote Blume']);
            await command('undo',rows.concat(next),['Rote Blume'],['赤い花'],['朝の港','赤い花']);
          } else {
            await command('undoHistory',rows,rows[0][1],null,['朝の港']);
          }
          assert.deepEqual(await page.locator('p').allTextContents(),['朝の港','赤い花']);
          assert.equal(await page.locator('#other').textContent(),'Spätere Meldung');
        });
    }
    await scenario(browser, 'unchanged proper names never trigger character mutation',
      '<main><p>Aki</p><p>岸辺で</p></main>', async ({page,read,command})=>{
        const rows=await read(0,8);
        assert.deepEqual(rows.map(r=>r[0]),['Aki','岸辺で']);
        await page.evaluate(()=>{
          const node=document.querySelector('p').firstChild;
          window.editCount=0;
          new MutationObserver(rs=>{editCount+=rs.length;}).observe(node,{characterData:true});
          getSelection().setBaseAndExtent(node,0,node,2);
        });
        await command('apply',rows,['Aki','岸辺で'],['Aki','Am Ufer'],['Aki','Am Ufer']);
        assert.deepEqual(await page.evaluate(()=>[editCount,getSelection().toString()]),[0,'Ak']);
        await command('undo',rows,['Aki','Am Ufer'],['Aki','岸辺で'],['Aki','岸辺で']);
        assert.deepEqual(await page.evaluate(()=>[editCount,getSelection().toString()]),[0,'Ak']);
      });
    for (const method of ['pushState','replaceState']) {
      await scenario(browser,'same-address '+method+' revokes an outstanding isolated capture',
        '<main><p>港の朝</p></main>',async ({page,read,command,evaluate,key})=>{
          const rows=await read();
          assert.deepEqual(rows.map(r=>r[0]),['港の朝']);
          await page.evaluate(m=>{
            if(!window.navigation)throw Error('Navigation API is required for this case');
            history[m]({article:2},'',location.href);
          },method);
          assert.equal(page.url(),url);
          assert.ok((await evaluate('globalThis.events')).includes('expired:'+key));
          await command('apply',rows,['港の朝'],['Hafen'],null,false);
          assert.equal(await page.locator('p').textContent(),'港の朝');
        });
    }
    assert.ok(passed, 'unknown scenario filter');
    console.log('Renderer protocol · '+passed+' scenarios passed');
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
