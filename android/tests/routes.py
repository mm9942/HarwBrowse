import os
from pathlib import Path
from playwright.sync_api import sync_playwright

assets = Path(os.environ.get("HARW_ASSETS", Path(__file__).resolve().parents[1] / "app/src/main/assets"))
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("CHROMIUM","/usr/bin/chromium"))
    page = browser.new_page()
    page.route("**/*", lambda route: route.fulfill(body=(assets/"demo.html").read_text(), content_type="text/html"))
    page.goto("https://fixture.invalid/")
    page.add_script_tag(content=(assets/"slots.js").read_text())
    page.add_script_tag(content=(assets/"routes.js").read_text())
    page.evaluate("""async () => {
      const check = value => { if (!value) throw Error("assertion failed") }
      const t = window.makeRouter("A","1")
      const initial = await t.mount()
      check(initial.routes.length===9 && initial.dirty.length>0)
      const title=document.querySelector("h1").firstChild
      title.nodeValue="New title"
      await new Promise(resolve=>setTimeout(resolve,20))
      const next=await t.mount()
      check(next.routes[0]===initial.routes[0] && next.routes[4]!==initial.routes[4])
      title.nodeValue="The port"
      await new Promise(resolve=>setTimeout(resolve,20))
      const before = document.body.innerHTML
      const input = document.querySelector("input")
      input.focus()
      const p = await t.capture()
      check(p.routes.map(r=>r.role).join() === "navigation,menu,button,label,heading,prose,prose,prose,footnote")
      check(p.routes.every((r,i)=>r.scope===(i<4?"SiteUi":"VerifiedWork") && r.hash.length===64))
      check(p.routes[5].block===p.routes[7].block && p.routes[7].inline===2)
      check(new Set(p.routes.map(r=>r.id)).size===9)
      const expect = (f,msg) => {try { f() } catch(e){check(e.message===msg);return} throw Error(msg)}
      for (const bad of [[],[{}],[""],["a","b"]]) expect(()=>t.apply(p,()=>bad),"INVALID")
      check(document.body.innerHTML===before)
      t.apply(p,x=>x.map(({id})=>({id,text:"<script>bad()</script>"})))
      check(document.querySelector("a").textContent==="<script>bad()</script>")
      check(document.activeElement===input && input.value==="private" && document.querySelector("a").getAttribute("href")==="#note")
      t.restore()
      check(document.body.innerHTML===before)
      await t.toggle()
      check(document.querySelector("h1").textContent==="Der Hafen")
      t.restore()
      await t.toggle(true)
      check(document.querySelector("aside").textContent==="Im Morgengrauen.")
      t.restore()
      for (const key of ["tab","epoch","generation"]) {
        const plan=await t.capture()
        t.invalidate(key)
        expect(()=>t.apply(plan,x=>x),"STALE")
      }
      const plan=await t.capture()
      const h=document.querySelector("h1")
      h.replaceWith(h.cloneNode(true))
      expect(()=>t.apply(plan,x=>x),"STALE")
      check(document.body.innerHTML===before)
    }""")
    page.goto("https://fixture.invalid/")
    page.add_script_tag(content=(assets/"slots.js").read_text())
    page.add_script_tag(content=(assets/"routes.js").read_text())
    page.evaluate("""async () => {
      const t=makeRouter('local','1'), original=document.body.innerHTML
      const q={tab:'local',epoch:'1',version:1,role:'prose',values:['Regen auf ','roten',' Booten.']}
      const denied=async (arg)=>{
        let failed=false
        try { await t.reviewed(arg) } catch (_) { failed=true }
        if(!failed || document.body.innerHTML!==original) throw Error('invalid admission')
      }
      for(const bad of [{epoch:'2'},{tab:'other'},{role:'menu'},{values:['x']},
        {values:['a','<script>','b']},{role:'button',values:['X']}]) await denied({...q,...bad})
      const link=document.querySelector('em')
      await t.reviewed(q)
      if(link!==document.querySelector('em') || link.textContent!=='roten' ||
          document.querySelector('h1').textContent!=='The port' ||
          document.querySelector('input').value!=='private') throw Error('protected')
      t.restore()
      if(document.body.innerHTML!==original) throw Error('restore')
      const pending=t.reviewed(q)
      link.textContent='revision'
      try { await pending; throw Error('unsafe commit') } catch(e) { if(e.message==='unsafe commit') throw e }
      if(link.textContent!=='revision') throw Error('mutation')
    }""")
    page.set_content('<article><p><a href="/map">地図</a>と<a href="/notes">注釈</a>を見て。</p></article>')
    page.add_script_tag(content=(assets/"slots.js").read_text())
    page.add_script_tag(content=(assets/"routes.js").read_text())
    page.evaluate("""async () => {
      const t=makeRouter("B","2"), original=document.body.innerHTML
      const golden=["Karte"," und ","Anmerkungen"," ansehen."]
      const reply=xs=>xs.map(({id},i)=>({id,text:golden[i]}))
      const semantic=()=>document.querySelector('[href="/map"]').textContent==="Karte" &&
        document.querySelector('[href="/notes"]').textContent==="Anmerkungen"
      for (const bad of [xs=>reply(xs).slice(1), xs=>reply(xs).reverse(),
        xs=>[reply(xs)[2],reply(xs)[1],reply(xs)[0],reply(xs)[3]],
        xs=>reply(xs).map(v=>({...v,id:"n0"}))]) {
        const r=t.batch(await t.capture(),bad)
        if(r.status!=="Partial" || document.body.innerHTML!==original) throw Error("unsafe group")
      }
      const p=await t.capture()
      t.invalidate()
      if(t.batch(p,reply).status!=="Partial" || document.body.innerHTML!==original) throw Error("stale")
      t.apply(await t.capture(),reply)
      if(!semantic() || document.body.innerText.trim()!==golden.join("")) throw Error("golden")
      t.restore()
      t.apply(await t.capture(),xs=>reply(xs).map((v,i)=>({...v,text:golden[i===0?2:i===2?0:i]})))
      if(semantic()) throw Error("semantic control")
      t.restore()
      const other=document.createElement("p")
      other.textContent="別"
      document.querySelector("article").append(other)
      const mixed=t.batch(await t.capture(),xs=>xs.length===1?[{id:"n0",text:"Anders"}]:reply(xs).reverse())
      if(mixed.status!=="Partial" || other.textContent!=="Anders" ||
         document.querySelector("p").textContent!=="地図と注釈を見て。") throw Error("isolation")
      t.restore()
      const stale=await t.capture()
      other.firstChild.nodeValue="変更"
      if(t.batch(stale,reply).status!=="Partial" || other.textContent!=="変更") throw Error("mutation")
    }""")
    print("HTRL Chromium checks passed")
    browser.close()
