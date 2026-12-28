// Actual Chromium document-start isolated worlds, normal chapter link, same-DOM
// replacement, undo and fresh reload. All requests are intercepted; no real website.
const { chromium }=require('playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const crypto=require('node:crypto');
const src=fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap=src.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const origin='https://fiction.example',first=origin+'/chapter-one',second=origin+'/chapter-two';
const worldName='HarwArticleIsolatedV1';
const pageHtml=(title,body,next)=>`<!doctype html><meta charset=utf-8><style>main{padding:10px}p{color:rgb(10,20,30)}a{font-weight:bold}</style><main><h1>${title}</h1><p>${body}<strong>強調</strong> 続き</p><nav><a id=next href="${next}">次の話</a></nav></main>`;
const pages=new Map([[first,pageHtml('第一章','朝の物語 ',second)],[second,pageHtml('第二章','夜の物語 ',first)]]);
const entry=key=>'__harwWorldV1_'+crypto.createHash('sha256').update(key).digest('hex');
const signal=key=>'HarwArticleSignal_'+crypto.createHash('sha256').update('signal:'+key).digest('hex').slice(0,32);
const code=(url,key)=>`globalThis.__fixtureSignals??=[];globalThis.${signal(key)}={postMessage(s){__fixtureSignals.push(s)}};`+
    bootstrap.replaceAll('HarwArticleSignal',signal(key)).replaceAll('__harwWorldV1',entry(key))
        .replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'));
(async()=>{
    const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',headless:true});
    try{
        const page=await browser.newPage({viewport:{width:440,height:800}});
        const requests=[];const docs=[];
        page.on('request',req=>{requests.push(req.url());if(req.resourceType()==='document')docs.push(req.url())});
        await page.route('**/*',r=>pages.has(r.request().url())?
            r.fulfill({status:200,contentType:'text/html',body:pages.get(r.request().url())}):r.abort());
        const cdp=await page.context().newCDPSession(page);await cdp.send('Page.enable');
        const install=(url,key)=>cdp.send('Page.addScriptToEvaluateOnNewDocument',{source:code(url,key),worldName});
        const retire=identifier=>cdp.send('Page.removeScriptToEvaluateOnNewDocument',{identifier});
        async function isolated(){
            const {frameTree}=await cdp.send('Page.getFrameTree');
            return (await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName})).executionContextId;
        }
        async function evaluate(contextId,expression){
            const r=await cdp.send('Runtime.evaluate',{contextId,expression,returnByValue:true});
            if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;
        }
        const command=(ctx,url,key,op,arg,after=null,commandKey=key)=>evaluate(ctx,
            `globalThis.${entry(key)}(${JSON.stringify([commandKey,op,url,arg,after])})`).then(JSON.parse);
        async function assertOriginal(url,title,key,ctx){
            assert.equal(page.url(),url);
            assert.equal(await page.locator('h1').textContent(),title);
            assert.deepEqual(await evaluate(ctx,'__fixtureSignals.filter(s=>s.startsWith("ready:"))'),['ready:'+key]);
            assert.equal(await page.evaluate(name=>typeof globalThis[name],entry(key)),'undefined');
        }
        async function captureAndApply(ctx,url,key){
            const before=requests.length;
            const initial=await page.evaluate(()=>{
                window.__fixtureNodes=[document.querySelector('main'),document.querySelector('h1'),document.querySelector('p'),document.querySelector('strong'),document.querySelector('#next')];
                return {title:document.querySelector('h1').textContent,href:document.querySelector('#next').getAttribute('href'),color:getComputedStyle(document.querySelector('p')).color};
            });
            const captured=await command(ctx,url,key,'read',[0,512,0,-2,true,false]);assert.equal(captured[0],key);
            const originals=captured[1].map(r=>r[0]);assert(originals.includes(initial.title));assert(originals.includes('次の話'));
            const trans=originals.map((_,i)=>`Deutsch ${i+1}`);
            assert.deepEqual(await command(ctx,url,key,'check',originals),[key,true]);
            assert.deepEqual(await command(ctx,url,key,'apply',originals,trans),[key,true]);
            assert.equal(await page.locator('h1').textContent(),trans[originals.indexOf(initial.title)]);
            assert.equal(await page.locator('#next').getAttribute('href'),initial.href);
            assert.equal(await page.evaluate(()=>getComputedStyle(document.querySelector('p')).color),initial.color);
            assert.equal(await page.evaluate(()=>window.__fixtureNodes.every((n,i)=>n===[document.querySelector('main'),document.querySelector('h1'),document.querySelector('p'),document.querySelector('strong'),document.querySelector('#next')][i])),true,'same DOM nodes');
            assert.equal(requests.length,before,'capture/check/apply never refetch source');
            return {originals,trans,before};
        }
        const one='chapter-one-visit',two='chapter-two-visit',three='chapter-two-reload';
        const firstScript=await install(first,one);
        await page.goto(first);await page.waitForLoadState('networkidle');
        const oneCtx=await isolated();await assertOriginal(first,'第一章',one,oneCtx);
        await captureAndApply(oneCtx,first,one);
        // Install next document hook before the normal translated link is tapped;
        // deliberately overlap the retiring registration across the navigation.
        const secondScript=await install(second,two);
        await Promise.all([page.waitForURL(second),page.locator('#next').click()]);await page.waitForLoadState('networkidle');
        const twoCtx=await isolated();await assertOriginal(second,'第二章',two,twoCtx);
        assert.equal(await evaluate(twoCtx,`typeof globalThis.${entry(one)}`),'undefined');
        assert.deepEqual(await command(twoCtx,second,two,'read',[0,512,0,-2,true,false],null,one),[],'old visit cannot bind new IR');
        await retire(firstScript.identifier);
        const b=await captureAndApply(twoCtx,second,two);
        assert.deepEqual(await command(twoCtx,second,two,'undo',b.trans,b.originals),[two,true]);
        assert.equal(await page.locator('h1').textContent(),'第二章');assert.equal(requests.length,b.before);
        // Fresh original at reload, not an already translated DOM or old permit.
        await retire(secondScript.identifier);await install(second,three);
        await page.reload();await page.waitForLoadState('networkidle');
        const threeCtx=await isolated();await assertOriginal(second,'第二章',three,threeCtx);
        assert.equal(await evaluate(threeCtx,`typeof globalThis.${entry(two)}`),'undefined');
        assert.deepEqual(await command(threeCtx,second,three,'read',[0,512,0,-2,true,false],null,two),[]);
        await captureAndApply(threeCtx,second,three);
        assert.deepEqual(docs,[first,second,second],'only original navigation, next chapter and explicit reload');
        console.log('PASS original-first document-start handshake; translated link opens fresh original; same DOM patch/undo; isolated reload and stale visits rejected; exactly three document requests');
    }finally{await browser.close()}
})().catch(error=>{console.error(error);process.exit(1)});
