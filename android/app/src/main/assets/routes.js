"use strict";
window.makeRouter = function (tab, epoch) {
  const rules = [
    ['menu,[role=menu],[role=menuitem]', 'menu', 'SiteUi'],
    ['button,[role=button]', 'button', 'SiteUi'],
    ['nav,[role=navigation]', 'navigation', 'SiteUi'],
    ['article [role=doc-footnote]', 'footnote', 'VerifiedWork'],
    ['article :is(h1,h2,h3,h4,h5,h6,[role=heading])', 'heading', 'VerifiedWork'],
    ['article p', 'prose', 'VerifiedWork'],
    ['h1,h2,h3,h4,h5,h6,[role=heading]', 'heading', 'Article'],
    ['p', 'prose', 'Article'],
    ['*', 'label', 'SiteUi']
  ];
  const denied = 'form,input,textarea,select,option,script,style,noscript,template,iframe,object,svg,rt,rp,[contenteditable],[hidden],[inert],[aria-hidden=true],[role=textbox],[translate=no]';
  const ids = new WeakMap(), handles = new WeakMap();
  let next = 0, generation = 0, revision = 0, rendered = null;
  const fail = code => { throw Error(code); };
  function id(node) {
    if (!ids.has(node)) ids.set(node, String(++next));
    return ids.get(node);
  }
  function invalidate() { generation++; }
  let mounted = false, original = null, queued = false;
  function changed() {
    revision++; invalidate();
    if (mounted && !rendered && !queued) {
      queued = true;
      queueMicrotask(()=>{ queued = false; if (!rendered) mount(); });
    }
  }
  async function mount() {
    mounted = true;
    try {
      const plan = await capture();
      verify(plan,plan.routes.map(r=>r.source));
      original = plan;
      return plan;
    } catch (_) { return null; }
  }
  const observer = new MutationObserver(changed);
  observer.observe(document, {subtree:true, childList:true, attributes:true, characterData:true});
  addEventListener('pagehide', invalidate);
  addEventListener('hashchange', invalidate);
  function drain() { if (observer.takeRecords().length) changed(); }
  function scan() {
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    const rows = [], counts = new Map();
    for (let n; (n = walker.nextNode());) {
      const e = n.parentElement;
      if (!e || e.closest(denied) || !n.data.trim()) continue;
      const range = document.createRange();
      range.selectNodeContents(n);
      if (!range.getClientRects().length || getComputedStyle(e).visibility !== 'visible') continue;
      let block, hidden = false;
      for (let p=e; p; p=p.parentElement) {
        const css = getComputedStyle(p);
        if (css.opacity === '0' || css.contentVisibility === 'hidden') hidden = true;
        if (!block && !['inline','contents','ruby'].includes(css.display)) block = id(p);
      }
      if (hidden) continue;
      const [,role,scope] = rules.find(([predicate])=>e.closest(predicate));
      if (role==='label' && n.data.length>48) continue;
      if (rows.length>=256 || n.data.length>4096) fail('LIMIT');
      const inline = counts.get(block) || 0;
      counts.set(block,inline+1);
      rows.push({node:n,id:id(n),role,scope,block,inline,source:n.data});
    }
    return rows;
  }
  async function capture() {
    if (rendered) fail('STATE');
    drain();
    const fence = Object.freeze({tab,epoch,generation:++generation,revision});
    const rows = scan();
    if (!rows.length) fail('EMPTY');
    // Whole visible scan for coverage, reuse immutable slots only for unchanged blocks.
    const signatures = new Map();
    for (const {node,...row} of rows) {
      if (!signatures.has(row.block)) signatures.set(row.block,[]);
      signatures.get(row.block).push(JSON.stringify(row));
    }
    const dirty = new Set([...signatures.keys(),...original?.blocks.keys() || []]);
    for (const block of signatures.keys()) {
      signatures.set(block,JSON.stringify(signatures.get(block)));
      if (original?.blocks.get(block) === signatures.get(block)) dirty.delete(block);
    }
    const previous = new Map(original?.routes.map(r=>[r.id,r]));
    const routes = await Promise.all(rows.map(async ({node,...row})=>{
      if (!dirty.has(row.block)) return previous.get(row.id);
      const bytes = await crypto.subtle.digest('SHA-256',new TextEncoder().encode(row.source));
      const hash = Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,'0')).join('');
      return Object.freeze({...row,hash,active:'original',flow:'MockOnly'});
    }));
    const plan = Object.freeze({version:'HTRL/1',fence,routes:Object.freeze(routes),blocks:signatures,dirty:Object.freeze([...dirty])});
    handles.set(plan,rows);
    return plan;
  }
  function verify(plan,values) {
    drain();
    const rows = handles.get(plan);
    if (!rows || plan.fence.generation!==generation || plan.fence.revision!==revision) fail('STALE');
    const live = scan();
    if (live.length!==rows.length || rows.some((row,i)=>
      Object.keys(row).some(k=>live[i][k] !== (k==='source'?values[i]:row[k])))) fail('STALE');
    return rows;
  }
  function write(rows,values) {
    rows.forEach(({node},i)=>{ if (node.nodeValue!==values[i]) node.nodeValue=values[i]; });
    observer.takeRecords();
  }
  function apply(plan,provider,partial=false) {
    if (rendered) fail('STATE');
    const originals = plan.routes.map(r=>r.source);
    verify(plan,originals);
    const groups = new Map(), values = originals.slice(), failed = [];
    plan.routes.forEach(({scope,block},i)=>{
      const key = scope+'/'+block;
      if (!groups.has(key)) groups.set(key,[]);
      groups.get(key).push(i);
    });
    for (const indices of groups.values()) {
      try {
        const out = translateSlots(indices.map(i=>originals[i]),provider);
        indices.forEach((i,j)=>{ values[i]=out[j]; });
      } catch (error) {
        if (!partial) throw error;
        failed.push({block:plan.routes[indices[0]].block,reason:'INVALID'});
      }
    }
    const rows = verify(plan,originals);
    if (failed.length===groups.size) return failed;
    write(rows,values);
    rendered={plan,values,originals,active:'de'};
    return failed;
  }
  function restore() {
    if (!rendered) fail('STATE');
    const {plan,values,originals}=rendered;
    write(verify(plan,values),originals);
    rendered=null;
    invalidate();
  }
  const mock = new Map([['Next','Weiter'],['Pages','Seiten'],[' Draft',' Entwurf'],
    ['The port','Der Hafen'],['Rain on ','Regen auf '],['blue','blauen'],
    [' boats.',' Booten.'],['At dawn.','Bei Tagesanbruch.']]);
  async function toggle(literary=false) {
    if (rendered) restore();
    else apply(await capture(),xs=>xs.map(({id,text})=>({id,text:literary && text==='At dawn.'?'Im Morgengrauen.':mock.get(text)})));
    return rendered?'de':'original';
  }
  function batch(plan,provider) {
    try {
      const failed = apply(plan,provider,true);
      return {status:failed.length?'Partial':'Complete',failed};
    }
    catch (e) { return {status:'Partial',reason:e.message}; }
  }
  // The native host supplies only a reviewed fixture-v1 group, never a selector.
  async function reviewed(selection) {
    if (rendered || selection.version!==1 || selection.tab!==tab || selection.epoch!==epoch) fail('STALE');
    const known = {
      heading:['The port'],
      prose:['Rain on ','blue',' boats.'],
      footnote:['At dawn.']
    };
    if (!Object.hasOwn(known,selection.role)) fail('SCOPE');
    const source=known[selection.role], out=selection.values;
    if (!Array.isArray(out) || out.length!==source.length ||
        out.some(v=>typeof v!=='string' || !v.trim() || v.length>128 || /[<>\u0000-\u001f\u007f]/u.test(v))) fail('INVALID');
    const plan=await capture();
    const group=plan.routes.filter(r=>r.scope==='VerifiedWork' && r.role===selection.role);
    if (group.length!==source.length || group.some((r,i)=>r.source!==source[i] ||
        r.block!==group[0].block || r.inline!==i)) fail('SOURCE');
    const originals=plan.routes.map(r=>r.source);
    const rows=verify(plan,originals);
    const values=originals.slice();
    for (let i=0;i<group.length;i++) {
      const index=plan.routes.indexOf(group[i]);
      const parent=rows[index].node.parentElement;
      if (selection.role==='prose' && parent.tagName!==(i===1?'EM':'P')) fail('STRUCTURE');
      values[index]=out[i];
    }
    write(rows,values);
    rendered={plan,values,originals,active:'de'};
    return 'de';
  }
  return {mount,batch,capture,apply,restore,invalidate,toggle,reviewed};
};
