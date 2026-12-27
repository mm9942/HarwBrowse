"use strict";
// Pure ordered wire projection. No DOM, host objects or transport.
function translateSlots(sources, provider) {
  const request = sources.map((text,i)=>({id:'n'+i,text}));
  const output = provider(request);
  if (!Array.isArray(output) || output.length!==sources.length) throw Error('INVALID');
  return sources.map((_,i)=>{
    const row=output[i];
    if (!row || Object.keys(row).sort().join()!=='id,text' ||
        row.id!=='n'+i || typeof row.text!=='string' || !row.text.trim() ||
        row.text.length>4096) throw Error('INVALID');
    return row.text;
  });
}
