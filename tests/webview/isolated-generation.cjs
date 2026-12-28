// Exercise two overlapping document-start registrations in one isolated world.
// All content is synthetic and all requests are served by the in-process fixture.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const source = fs.readFileSync(path.resolve(__dirname,'../../android/app/src/main/java/dev/harwbrowse/translation/IsolatedWorldArticleBridge.kt'),'utf8');
const bootstrap = source.split('val bootstrap = """')[1].split('""".trimIndent()')[0];
const url='https://fiction.example/story';
const entry=key=>'__harwWorldV1_'+crypto.createHash('sha256').update(key).digest('hex');
const signal=key=>'HarwArticleSignal_'+crypto.createHash('sha256').update('signal:'+key).digest('hex').slice(0,32);
const script=key=>bootstrap.replaceAll('HarwArticleSignal',signal(key))
    .replaceAll('__harwWorldV1',entry(key)).replace('__NAV_DATA__',Buffer.from(JSON.stringify([url,key])).toString('base64'));

(async()=>{
    const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',headless:true});
    try{
        const page=await browser.newPage({viewport:{width:440,height:900}});
        await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:'<!doctype html><meta charset=utf-8><main><h1>物語の始まり</h1><p>晴れた朝です。</p></main>'}));
        await page.goto(url);
        const cdp=await page.context().newCDPSession(page);
        await cdp.send('Page.enable');
        const {frameTree}=await cdp.send('Page.getFrameTree');
        const {executionContextId}=await cdp.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'HarwArticleIsolatedV1'});
        async function evaluate(expression){
            const r=await cdp.send('Runtime.evaluate',{expression,contextId:executionContextId,returnByValue:true});
            if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));
            return r.result.value;
        }
        const old='retiring-visit',fresh='replacement-visit';
        await evaluate('globalThis.signals=[]');
        for(const key of [old,fresh]){
            await evaluate(`globalThis.${signal(key)}={postMessage(s){signals.push(s)}};${script(key)}`);
        }
        assert.deepEqual(await evaluate('signals'),['ready:'+old,'ready:'+fresh]);
        assert.equal(await page.evaluate(name=>typeof globalThis[name],entry(fresh)),'undefined','page-world must not expose isolated entry');
        const invoke=(entryKey,commandKey,op,arg,after=null)=>evaluate(`globalThis.${entry(entryKey)}(${JSON.stringify([commandKey,op,url,arg,after])})`).then(JSON.parse);
        assert.deepEqual(await invoke(old,fresh,'read',[0,16,0,800,true,false]),[]);
        assert.deepEqual(await invoke(fresh,old,'read',[0,16,0,800,true,false]),[]);
        const data=await invoke(fresh,fresh,'read',[0,16,0,800,true,false]);
        assert.equal(data[0],fresh);
        assert(data[1].length>=2);
        const exact=data[1].map(r=>r[0]);
        assert.deepEqual(await invoke(old,fresh,'apply',exact,exact.map(()=> 'Wrong')),[fresh,false]);
        assert.deepEqual(await invoke(fresh,fresh,'check',exact),[fresh,true]);
        const values=exact.map((_,i)=>'Translation '+(i+1));
        assert.deepEqual(await invoke(fresh,fresh,'apply',exact,values),[fresh,true]);
        assert.deepEqual(await invoke(fresh,fresh,'undo',values,exact),[fresh,true]);
        console.log('PASS overlapping registration, isolated page world, exact generation, apply/undo');
    }finally{await browser.close()}
})().catch(error=>{console.error(error);process.exit(1)});
