/*
 * Focus a public chart inside its original browser document. The native caller
 * receives a state or a rectangle, never business data, HTML, or the bar values.
 * Keep the original layout intact so Google can finish rendering and change days.
 */
(function(club) {
  'use strict';
  if (!['https://www.google.com','https://www.google.ca'].includes(location.origin) ||
      location.pathname!=='/search') return 'restricted';
  if (!document.body) return 'waiting';
  const box=n=>n.getBoundingClientRect();
  function paint(n) {
    if(!n || !n.isConnected || !n.getClientRects().length || n.closest('[hidden]')) return false;
    if(n.checkVisibility && !n.checkVisibility({checkOpacity:true,checkVisibilityCSS:true}))return false;
    const css=getComputedStyle(n);
    if(css.visibility!=='visible'||css.display==='none'||Number(css.opacity)<.02)return false;
    if(!n.checkVisibility)for(let p=n.parentElement;p;p=p.parentElement)if(Number(getComputedStyle(p).opacity)<.02)return false;
    return true;
  }
  if(document.querySelector('#captcha-form,form[action*="/sorry/"],.g-recaptcha,form[action*="consent.google"],iframe[src*="/recaptcha/api2/anchor"]') ||
     Array.from(document.querySelectorAll('[aria-modal="true"],dialog[open]')).some(paint) ||
     /our systems have detected unusual traffic|before you continue to google|verify (that )?you are human/i.test(document.body.innerText.slice(0,1500)))
    return 'restricted';
  const norm=x=>(x||'').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g,'')
    .replace(/&/g,' and ').replace(/\bhighway\b/g,'hwy').replace(/\bseven\b/g,'7')
    .replace(/[^a-z0-9]+/g,' ').trim();
  const join=x=>norm(x).replace(/ /g,'');
  const clean=x=>join(x).replace(/(?:forwomen|womensonly|womenonly)$/,'');
  const name=clean(club.title), city=join(club.city), post=join(club.postal);
  const shortName=city && name.startsWith(city)?name.slice(city.length):name;
  const street=norm(club.street.replace(/^\s*\d+\s*-\s*(?=\d)/,'')).split(' ').slice(0,2).join(' ');
  const matches=h=>h.indexOf(name)!==-1 || (shortName.length>6 && h.indexOf(shortName)!==-1);
  const duration=/people (?:typically|usually) spend|typical visit duration|time spent here|visits (?:usually|typically) last/i;
  const title=/^popular\s*times(?:\s*(?:[:?ⓘ]|at this (?:time|place)))?$/i;
  const days=/mon|tue|wed|thu|fri|sat|sun/ig;
  const hours=/(?:1[0-2]|0?\d)(?::[0-5]\d)?\s*[ap]\.?\s*m\.?|(?:[01]?\d|2[0-3]):00/ig;
  const busy=/\blive\s*[:·]|\busually\b|\bbusier\b|\bbusy\b|less crowded|less popular than/i;
  const skip='form,nav,[role="search"],[role="searchbox"],[role="navigation"]';
  function sameClub(widget) {
    // Identify the closest business. A query echoed in the search box is not evidence.
    for(let e=widget.parentElement,j=0;e&&j<28;e=e.parentElement,j++){
      const heads=Array.from(e.querySelectorAll('[data-attrid*="title"],[data-local-attribute*="title"],h1,h2,h3,[role="heading"]'))
        .filter(h=>!h.closest(skip) && !h.closest('a[href]') && h.textContent.length<208 && paint(h))
        .map(h=>clean(h.innerText)).filter(x=>x.startsWith('goodlifefitness'));
      const named=heads.filter(s=>s.length>17);
      if(named.length && named.every(matches))return true;
      if(named.some(matches) && !named.every(matches))return false;
      let content=e.innerText||'';
      if(content.length>45000)return false;
      for(const node of e.querySelectorAll(skip+',textarea')){
        if(node.innerText)content=content.split(node.innerText).join(' ');
      }
      const simple=join(content);
      const brand=simple.includes('goodlifefitness');
      const address=(post.length===6 && simple.includes(post)) ||
        (/^\d+ \S+/.test(street) && (' '+norm(content)+' ').includes(' '+street+' '));
      if(brand && address && named.length<=1){
        if(!named.length || named.every(matches))return true;
        // If Google's local name differs, require both street and postal code.
        return post.length===6 && simple.includes(post) && /^\d+ \S+/.test(street) &&
          (' '+norm(content)+' ').includes(' '+street+' ') && e!==document.body;
      }
      if(named.length)return false;
      if(brand && simple.includes('goodlifefitness'+name) && e!==document.body &&
         simple.split('goodlifefitness').length===2 && name.length>6)return true;
      if(e.matches('.kp-wholepage,.knowledge-panel,#rhs')&&brand)return false;
    }
    return false;
  }
  function uncut(n,b,root){
    const x=b.left+b.width/2, y=b.top+b.height/2;
    for(let p=n.parentElement;p&&p!==root;p=p.parentElement){
      const style=getComputedStyle(p);
      if(style.overflowX==='visible'&&style.overflowY==='visible')continue;
      const r=box(p);
      if(style.overflowX!=='visible'&&(x<=r.left||x>=r.right))return false;
      if(style.overflowY!=='visible'&&(y<=r.top||y>=r.bottom))return false;
    }
    return true;
  }
  // Require a painted histogram. Day buttons, review stars, accessible clock
  // labels, a clock icon and the visit duration alone can never pass this test.
  function plot(root,r,heading){
    const text=(root.innerText||'').replace(/\s+/g,' ');
    const ticks=(text.match(hours)||[]).length;
    const nday=(text.match(days)||[]).length;
    const hasCaption=busy.test(text);
    if(!heading && (nday<4 || !hasCaption))return null;
    if(root.querySelector('form,iframe,video,input[type="text"],[role="search"],h1'))return null;
    let named=0;
    const buckets=[];
    const all=root.querySelectorAll('*');
    for(let i=0;i<all.length&&i<3000;i++){
      const n=all[i],b=box(n);
      if(b.width<1.25||b.width>46||b.height<1.5||b.height>230||b.left<r.left-2||
         b.right>r.right+2||b.bottom<r.top+35||b.bottom>r.bottom+4)continue;
      if(n.matches('input,img,svg,canvas,button:not([aria-label]),[role="tab"]'))continue;
      if(n.children.length===0 && n.textContent.trim().length>0)continue;
      if(!paint(n))continue;
      const label=n.getAttribute('aria-label')||n.getAttribute('title')||'';
      const labelled=(label.match(hours)||[]).length>0;
      const cs=getComputedStyle(n);
      const bg=cs.backgroundColor!=='rgba(0, 0, 0, 0)' && cs.backgroundColor!=='transparent';
      const svg=n.ownerSVGElement && /^(rect|path)$/.test(n.localName) && cs.fill!=='none';
      if(!bg&&!svg&&cs.backgroundImage==='none'&&!(parseFloat(cs.borderLeftWidth)>1)&&
        getComputedStyle(n,'::before').content==='none' && getComputedStyle(n,'::after').content==='none') continue;
      if(!uncut(n,b,root))continue;
      if(labelled)named++;
      let g=buckets.find(v=>Math.abs(v.y-b.bottom)<=3);
      if(!g){g={y:b.bottom,bars:[]};buckets.push(g);}
      const x=b.left+b.width/2;
      const prev=g.bars.find(a=>Math.abs(a.x-x)<2.5);
      if(!prev)g.bars.push({x:x,h:b.height});
      else prev.h=Math.max(prev.h,b.height);
    }
    if(ticks<3&&named<4&&!hasCaption&&nday<4)return null;
    const groups=buckets.filter(g=>{
      const cols=g.bars;
      if(cols.length<4)return false;
      const ys=cols.map(c=>c.h),xs=cols.map(c=>c.x);
      if(Math.max(...xs)-Math.min(...xs)<Math.max(40,r.width*.16))return false;
      if(Math.max(...ys)<6 || Math.max(...ys)-Math.min(...ys)<1.5)return false;
      return true;
    }).sort((a,b)=>b.bars.length-a.bars.length);
    if(!groups.length)return null;
    const best=groups[0];
    return {y:best.y,x:best.bars.map(b=>b.x)};
  }
  const W=innerWidth,H=innerHeight;
  function tile(root,anchor,point) {
    let r=box(root);
    const start=anchor&&root.contains(anchor)?Math.max(r.top,box(anchor).top-7):r.top;
    let stop=Math.min(r.bottom,point.y+42);
    // Do not include the duration section. It may share a parent with the chart.
    if(duration.test(root.innerText||'')){
      let ceiling=stop;
      for(const text of root.querySelectorAll('div,span,li,p,section')){
        if(text.textContent.length>220 || !duration.test(text.textContent)||!paint(text))continue;
        const y=box(text).top;
        if(y>point.y+2)ceiling=Math.min(ceiling,y-1);
      }
      stop=ceiling;
    }
    // In compact cards a following visit-duration row can start before the
    // outer section ends. Do not expose the next sibling in the chart frame.
    for(let parent=root,i=0;parent&&i<4;parent=parent.parentElement,i++){
      const after=parent.nextElementSibling;
      if(after&&paint(after)){
        const b=box(after);
        if(b.left<r.right && b.right>r.left && b.height>8){
          if(b.top>point.y+2)stop=Math.min(stop,b.top-1);
          else if(b.bottom>point.y && b.top>=point.y-18 &&
                  (after.localName==='footer'||duration.test(after.textContent.slice(0,190))) &&
                  !after.querySelector('dialog,form,[aria-modal="true"]')){
            // An offset chart may overlap the footer. Suppress the paint of the
            // overlapping row only. Keep its layout box so the graph stays put.
            after.style.setProperty('visibility','hidden','important');
          }
        }
      }
    }
    if(start>point.y-22||stop-start<73)return 'layout';
    if(start<60 || stop>H-10 || r.left<0 || r.right>W+1){
      const prevX=scrollX,prevY=scrollY;
      root.scrollIntoView({block:'center',inline:'nearest',behavior:'instant'});
      if(Math.abs(prevX-scrollX)>1||Math.abs(prevY-scrollY)>1 || Math.abs(box(root).top-r.top)>1)return 'moving';
    }
    const x=Math.max(0,Math.floor(r.left)),y=Math.max(0,Math.floor(start));
    const endX=Math.min(W,Math.ceil(r.right)),endY=Math.min(H,Math.ceil(stop));
    if(endX-x<135 || endY-y<73 || y>point.y-18 || endY<point.y-1 || point.y>H || point.y<0)return 'layout';
    // Reject a covered plot even when a hidden day still has geometry.
    const hits=point.x.filter(cx=>{
      const el=document.elementFromPoint(cx,point.y-2);
      return el && root.contains(el);
    });
    if(hits.length<Math.min(4,point.x.length))return 'layout';
    // Leave the page intact. Android clips to this viewport rectangle and
    // revalidates its coordinates after paint and while it is on screen.
    return ['chart',endY-y,endX-x,W,x,y,H].join(':');
  }
  // Cache only references to DOM nodes inside this document. Re-check the bars,
  // not just the outer box, if a late layout pass has replaced the chart.
  const cache=window.__clubcheckFocus13;
  if(cache && cache.key===name && paint(cache.root) && (!cache.anchor||cache.root.contains(cache.anchor))){
    const data=plot(cache.root,box(cache.root),!!cache.anchor);
    if(data && cache.scope && cache.scope.isConnected && sameClub(cache.root)){
      const t=tile(cache.root,cache.anchor,data);
      if(t.startsWith('chart:')||t==='moving')return t;
    }
  }
  const anchors=new Set(),possible=new Set();
  const walk=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
  let node,hasTime=false;
  while((node=walk.nextNode())){
    if(node.length>225||!node.parentElement)continue;
    const text=node.nodeValue.trim();
    const el=node.parentElement;
    if(title.test(text)&&paint(el))anchors.add(el);
    if(duration.test(text)&&paint(el))hasTime=true;
    if(text.length<110 && (busy.test(text)||duration.test(text))&&paint(el))possible.add(el);
  }
  for (const el of document.querySelectorAll('[role=heading],h2,h3,h4,[data-attrid],[aria-label]')){
    if((el.textContent.length<36&&title.test(el.textContent.trim()))||
      /^popular\s*times\b/i.test(el.getAttribute('aria-label')||'') ||
      /popular.?times|:busyness/i.test(el.getAttribute('data-attrid')||'')){
      if(paint(el))anchors.add(el);
    }
  }
  if(!hasTime)hasTime=duration.test(document.body.innerText||'');
  let wrong=false,selected=null;
  const checked=new Set();
  function inspect(anchor,strict){
    if(anchor.closest(skip))return;
    const ah=box(anchor);
    for(let e=anchor,i=0;e&&i<22&&e!==document.body;e=e.parentElement,i++){
      if(checked.has(e))continue;
      const rect=box(e);
      if(rect.height>760||rect.width>925||rect.width<135||rect.height<73)continue;
      if(strict && ah.top-rect.top>140)continue;
      checked.add(e);
      const data=plot(e,rect,strict);
      if(!data)continue;
      if(!sameClub(e)){wrong=true;return;}
      if(selected && !e.contains(selected.root)&&!selected.root.contains(e)){selected='ambiguous';return;}
      if(!selected)selected={key:name,root:e,anchor:strict?anchor:null,scope:e.parentElement,point:data};
      return;
    }
  }
  for(const h of anchors){inspect(h,true);if(selected==='ambiguous')return selected;}
  if(!selected)for(const p of possible){inspect(p,false);if(selected==='ambiguous')return selected;}
  if(selected){
    window.__clubcheckFocus13=selected;
    return tile(selected.root,selected.anchor,selected.point);
  }
  if(wrong)return 'other';
  if(anchors.size){
    const h=anchors.values().next().value,rr=box(h);
    if(rr.top>H-310||rr.bottom<0)h.scrollIntoView({block:'center',behavior:'instant'});
  }else if(document.readyState==='complete'&&document.documentElement.scrollHeight>H+scrollY+100&&/goodlife fitness/i.test(document.body.innerText)){
    const walked=Number(document.documentElement.getAttribute('data-clubcheck-panels'))||0;
    if(walked<5){
      document.documentElement.setAttribute('data-clubcheck-panels',String(walked+1));
      window.scrollBy(0,Math.max(240,H*.72));
    }
  }
  return hasTime?'duration':(anchors.size?'layout':'waiting');
})
