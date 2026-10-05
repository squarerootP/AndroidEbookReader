'use strict';
(() => {
  const viewport = document.getElementById('viewport');
  const flow = document.getElementById('flow');
  const content = document.getElementById('content');
  let config = {}, nodes = [], total = 0, pages = 1, page = 0;
  let selected = null, timer, generation = 0, currentOffset = 0;
  const nativeNavigation = Boolean(window.Native?.handlesTouchNavigation?.());
  const bridge = (method, ...args) => {
    if (window.Native && typeof window.Native[method] === 'function') window.Native[method](...args);
  };
  function index() {
    nodes = []; total = 0;
    const walker = document.createTreeWalker(content, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      nodes.push({node, start:total, end:total+node.length}); total += node.length;
    }
  }
  function point(offset) {
    offset = Math.max(0, Math.min(offset, total));
    for (const item of nodes) {
      if (offset <= item.end && item.node.length) return {node:item.node, offset:offset-item.start};
    }
    return {node:content, offset:0};
  }
  function rangeAt(start, end) {
    const a=point(start), b=point(end), range=document.createRange();
    range.setStart(a.node,a.offset); range.setEnd(b.node,b.offset); return range;
  }
  function decorate(marks) {
    // Wrap in reverse offset order; splitting text preserves every later offset.
    for (const mark of [...marks].sort((a,b)=>b.start-a.start)) {
      if (mark.type !== 'highlight' || mark.start<0 || mark.end>total || mark.end<=mark.start) continue;
      const hits=nodes.filter(x=>x.end>mark.start && x.start<mark.end);
      for (const hit of hits.reverse()) {
        const start=Math.max(0,mark.start-hit.start), end=Math.min(hit.node.length,mark.end-hit.start);
        if (end<=start) continue;
        const range=document.createRange(); range.setStart(hit.node,start); range.setEnd(hit.node,end);
        const span=document.createElement('mark'); span.dataset.id=mark.id;
        span.style.backgroundColor=/^#[0-9a-f]{6}$/i.test(mark.color) ? mark.color : '#f3d777';
        range.surroundContents(span);
      }
      index();
    }
  }
  function apply() {
    const s=config.settings || {};
    const root=document.documentElement.style;
    root.setProperty('--paper',s.background || '#f7f5ef'); root.setProperty('--ink',s.foreground || '#282c27');
    root.setProperty('--font',({serif:'Georgia, "Noto Serif", serif',sans:'Arial, sans-serif',mono:'monospace'})[s.font] || 'serif');
    root.setProperty('--size',`${s.size || 20}px`); root.setProperty('--line',String(s.lineHeight || 1.65));
    root.setProperty('--margin',`${s.margin || 24}px`); document.body.classList.toggle('pages',s.mode!=='scroll');
  }
  function measure() {
    if (config.settings?.mode==='scroll') { flow.style.width=''; flow.style.height=''; pages=1; return; }
    const margin=Number(config.settings?.margin || 24);
    flow.style.width='100%'; flow.style.height='100%';
    pages=Math.max(1,Math.ceil((content.scrollWidth+2*margin-1)/viewport.clientWidth));
    flow.style.width=`${pages*viewport.clientWidth}px`; flow.style.height=`${viewport.clientHeight}px`;
  }
  function jump(offset) {
    index(); measure();
    if (offset<0 || offset>=total && total>0) {
      if (config.settings?.mode==='scroll') viewport.scrollTop=viewport.scrollHeight;
      else { page=pages-1; viewport.scrollLeft=page*viewport.clientWidth; }
    } else if (total>0) {
      const r=rangeAt(offset,Math.min(total,offset+1));
      const rect=r.getClientRects()[0];
      if (rect) {
        const vr=viewport.getBoundingClientRect();
        if (config.settings?.mode==='scroll') viewport.scrollTop=Math.max(0,rect.top-vr.top+viewport.scrollTop-24);
        else { page=Math.floor((rect.left-vr.left+viewport.scrollLeft)/viewport.clientWidth); viewport.scrollLeft=page*viewport.clientWidth; }
      }
    } else {
      // Negative offsets are also used to enter the last page of image-only chapters.
      page=offset<0 ? pages-1 : Math.min(offset,pages-1); viewport.scrollLeft=page*viewport.clientWidth;
    }
    currentOffset=Math.max(0,offset); report();
  }
  function location() {
    const paged=config.settings?.mode!=='scroll';
    page=Math.round(viewport.scrollLeft/Math.max(1,viewport.clientWidth));
    let offset=total ? total : page;
    const vr=viewport.getBoundingClientRect();
    for (const item of nodes) {
      if (!item.node.length || !item.node.textContent.trim()) continue;
      const r=document.createRange(); r.selectNodeContents(item.node);
      const rects=[...r.getClientRects()];
      const visible=rects.some(rect=>paged ? rect.left<vr.right-4 && rect.right>vr.left+4 && rect.top<vr.bottom && rect.bottom>vr.top : rect.bottom>vr.top+2 && rect.top<vr.bottom);
      if (!visible) continue;
      // Find the first character on the current page or above the viewport's top edge.
      let lo=0, hi=item.node.length;
      while(lo<hi) {
        const mid=(lo+hi)>>1; r.setStart(item.node,mid); r.setEnd(item.node,Math.min(mid+1,item.node.length));
        const rect=r.getClientRects()[0];
        const before=rect && (paged ? rect.right<=vr.left+1 : rect.bottom<=vr.top+1);
        if(before) lo=mid+1; else hi=mid;
      }
      offset=item.start+lo; break;
    }
    const progress=paged ? (pages<=1 ? (total?offset/total:0) : page/(pages-1)) : viewport.scrollTop/Math.max(1,viewport.scrollHeight-viewport.clientHeight);
    return {session:config.session,offset,total,page:page+1,pages,progress:Math.max(0,Math.min(progress,1)),label:content.textContent.slice(offset,offset+90).trim()};
  }
  function report() { const loc=location(); currentOffset=loc.offset; bridge('location',JSON.stringify(loc)); }
  function capture() {
    const selection=window.getSelection();
    if (!selection || selection.isCollapsed || !selection.rangeCount) {
      if (selected) { selected=null; bridge('selected',''); }
      return;
    }
    const range=selection.getRangeAt(0);
    if (!content.contains(range.startContainer) || !content.contains(range.endContainer)) return;
    const prefix=document.createRange(); prefix.selectNodeContents(content); prefix.setEnd(range.startContainer,range.startOffset);
    const start=prefix.toString().length, end=start+range.toString().length;
    selected={session:config.session,start,end,text:range.toString(),context:content.textContent.slice(Math.max(0,start-100),Math.min(total,end+100))};
    bridge('selected',JSON.stringify(selected));
  }
  window.Reader={
    load(data) {
      const token=++generation; config=data; selected=null;
      viewport.scrollLeft=0; viewport.scrollTop=0;
      content.innerHTML=data.html || ''; index(); decorate(data.marks || []); apply();
      requestAnimationFrame(()=> { if(token!==generation)return; measure(); jump(data.offset || 0); });
      content.querySelectorAll('img').forEach(img=>img.addEventListener('load',()=> { if(token!==generation)return; measure(); jump(currentOffset); },{once:true}));
    },
    settings(settings) { const anchor=location().offset; config.settings=settings; apply(); requestAnimationFrame(()=>jump(anchor)); },
    location,
    jump,
    selected:()=>selected,
    clearSelection() { window.getSelection()?.removeAllRanges(); selected=null; bridge('selected',''); },
    edgeTap(x,y) {
      if (config.settings?.mode==='scroll' || !window.getSelection()?.isCollapsed) return;
      const target=document.elementFromPoint(x*window.innerWidth,y*window.innerHeight);
      if (target?.closest('a[href],mark[data-id]')) return;
      if(x<.24) this.step(-1); else if(x>.76) this.step(1);
    },
    step(direction) {
      if(config.settings?.mode==='scroll') {
        const atStart=viewport.scrollTop<=1, atEnd=viewport.scrollTop+viewport.clientHeight>=viewport.scrollHeight-2;
        if(direction<0 && atStart || direction>0 && atEnd) bridge('boundary',config.session,direction);
        else viewport.scrollBy({top:direction*viewport.clientHeight*.85,behavior:'smooth'});
      } else {
        page=Math.round(viewport.scrollLeft/viewport.clientWidth);
        const next=page+direction;
        if(next<0 || next>=pages) bridge('boundary',config.session,direction);
        else { page=next; viewport.scrollLeft=page*viewport.clientWidth; report(); }
      }
    },
    find(query, after=-1) {
      const text=content.textContent.toLocaleLowerCase(), needle=query.toLocaleLowerCase();
      const start=text.indexOf(needle,after+1);
      if(start<0 || !needle)return -1;
      jump(start); const sel=window.getSelection(); sel.removeAllRanges(); sel.addRange(rangeAt(start,start+needle.length)); capture(); return start;
    },
    anchor(id) { const el=document.getElementById(id); if(!el || !content.contains(el))return;
      const r=document.createRange(); r.selectNodeContents(content); r.setEndBefore(el); jump(r.toString().length);
    },
    refreshMarks(marks) { const anchor=location().offset; const spans=[...content.querySelectorAll('mark')]; spans.forEach(s=>s.replaceWith(...s.childNodes)); content.normalize(); index(); decorate(marks); jump(anchor); },
    debug:()=>({text:content.textContent,pages,total,page,offset:location().offset,mode:config.settings?.mode})
  };
  viewport.addEventListener('scroll',()=> { clearTimeout(timer); timer=setTimeout(report,180); },{passive:true});
  document.addEventListener('selectionchange',()=> { clearTimeout(window.selectionTimer); window.selectionTimer=setTimeout(capture,120); });
  content.addEventListener('click',event=> {
    const mark=event.target.closest('mark[data-id]');
    if(mark && window.getSelection()?.isCollapsed) bridge('annotation',config.session,mark.dataset.id);
    const link=event.target.closest('a[href]');
    if(link) { event.preventDefault(); const href=link.getAttribute('href');
      if(href.startsWith('#')) window.Reader.anchor(decodeURIComponent(href.slice(1)));
      else if(href.startsWith('reader://')) bridge('link',config.session,href);
    }
  });
  let touch=null;
  viewport.addEventListener('touchstart',e=> { if(e.touches.length===1) touch={x:e.touches[0].clientX,y:e.touches[0].clientY,time:Date.now(),selected:!window.getSelection()?.isCollapsed,atTop:viewport.scrollTop<=1,atBottom:viewport.scrollTop+viewport.clientHeight>=viewport.scrollHeight-2}; else touch=null; },{passive:true});
  viewport.addEventListener('touchmove',e=> {
    if(!touch || e.touches.length!==1 || nativeNavigation || config.settings?.mode==='scroll' || !window.getSelection()?.isCollapsed)return;
    const dx=e.touches[0].clientX-touch.x,dy=e.touches[0].clientY-touch.y;
    if(Math.abs(dx)>15 && Math.abs(dx)>Math.abs(dy)*1.3 && Date.now()-touch.time<500)e.preventDefault();
  },{passive:false});
  viewport.addEventListener('touchcancel',()=> { touch=null; },{passive:true});
  viewport.addEventListener('touchend',e=> {
    if(!touch || !e.changedTouches.length)return;
    const dx=e.changedTouches[0].clientX-touch.x, dy=e.changedTouches[0].clientY-touch.y;
    const elapsed=Date.now()-touch.time;
    if(!touch.selected && window.getSelection()?.isCollapsed) {
      if(config.settings?.mode==='scroll') {
        if(Math.abs(dy)>60 && Math.abs(dy)>Math.abs(dx)*1.5 && elapsed<1000 && (dy<0 && touch.atBottom || dy>0 && touch.atTop)) bridge('boundary',config.session,dy<0?1:-1);
      } else if(!nativeNavigation) {
        if(Math.abs(dx)>48 && Math.abs(dx)>Math.abs(dy)*1.3 && elapsed<1000) window.Reader.step(dx<0?1:-1);
        else if(Math.abs(dx)<12 && Math.abs(dy)<12 && elapsed<500) {
          const x=e.changedTouches[0].clientX/window.innerWidth,y=e.changedTouches[0].clientY/window.innerHeight;
          setTimeout(()=>window.Reader.edgeTap(x,y),0);
        }
      }
    }
    touch=null;
  },{passive:true});
  window.addEventListener('resize',()=> { const anchor=currentOffset; measure(); jump(anchor); });
  document.addEventListener('keydown',e=> { if(e.key==='ArrowRight')window.Reader.step(1); if(e.key==='ArrowLeft')window.Reader.step(-1); });
  bridge('ready');
})();
