/** Runs the actual bundled reading engine in Chromium at phone/tablet sizes. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {chromium} = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const root = path.resolve(__dirname, '..');
const assets = path.join(root, 'app/src/main/assets/reader');
const output = path.join(root, '.test-output'); fs.mkdirSync(output, {recursive:true});
const settings = {mode:'pages',font:'serif',size:20,lineHeight:1.65,margin:24,background:'#f7f5ef',foreground:'#282c27'};
const html = '<h1>A guide to thoughtful reading</h1><p>Long-press curiosity to look up its meaning.</p>' + Array.from({length:50},(_,i)=>`<h2>Lesson ${i+1}</h2><p>Reading is an act of attention. Learn with <em>curiosity</em>, reflect on each useful idea, and write a short note. A useful reader gets out of the way. Keep your questions close and give yourself time to understand a difficult passage.</p><p>Study and review help us remember. This is paragraph ${i+1} with a Unicode 🧠 character and an ampersand &amp;.</p>`).join('');
(async()=>{
  const browser = await chromium.launch({headless:true, executablePath:process.env.CHROMIUM_EXECUTABLE || 'C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe'});
  let checks=0;
  try {
    for(const size of [{width:390,height:680},{width:768,height:920}]) {
      const page=await browser.newPage({viewport:size,hasTouch:true}); const errors=[];
      const touch=await page.context().newCDPSession(page);
      const tap=async(x,y)=>{
        await touch.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]});
        await page.waitForTimeout(40);
        await touch.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
        await page.waitForTimeout(200);
      };
      const swipe=async(x1,y1,x2,y2)=>{
        await touch.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:x1,y:y1}]});
        for(let i=1;i<=6;i++){
          await page.waitForTimeout(25);
          await touch.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x1+(x2-x1)*i/6,y:y1+(y2-y1)*i/6}]});
        }
        await touch.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
        await page.waitForTimeout(300);
      };
      page.on('pageerror',e=>errors.push(String(e)));
      await page.route('https://reader.local/**', async route=>{
        if(new URL(route.request().url()).pathname==='/images/fixture.svg') {
          await route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="300" height="520"><rect width="300" height="520" fill="#ded8c8"/><text x="30" y="100" font-size="28" fill="#212a23">An image-based page</text></svg>'}); return;
        }
        const file=path.join(assets,new URL(route.request().url()).pathname.slice(1));
        await route.fulfill({path:file,contentType:file.endsWith('.js')?'application/javascript':file.endsWith('.css')?'text/css':'text/html'});
      });
      await page.addInitScript(()=>{
        window.events={locations:[],selections:[],boundaries:[],annotations:[],links:[]};
        window.Native={handlesTouchNavigation:()=>location.search.includes('native'),location:x=>events.locations.push(JSON.parse(x)),selected:x=>{if(x)events.selections.push(JSON.parse(x))},boundary:(...x)=>events.boundaries.push(x),ready:()=>{},annotation:(...x)=>events.annotations.push(x),link:(...x)=>events.links.push(x)};
      });
      await page.goto('https://reader.local/index.html');
      await page.evaluate(({html,settings})=>Reader.load({session:'test',html,settings,offset:0,marks:[]}),{html,settings});
      await page.waitForFunction(()=>window.events.locations.some(x=>x.session==='test'));
      const first=await page.evaluate(()=>Reader.debug());
      assert.equal(first.mode,'pages'); assert.ok(first.pages>10); assert.equal(first.page,0); checks++;
      // Actual touch input, rather than calls to the navigation method.
      await swipe(size.width*.8,size.height*.65,size.width*.2,size.height*.65);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,1); checks++;
      await swipe(size.width*.2,size.height*.65,size.width*.8,size.height*.65);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,0); checks++;
      await tap(size.width*.94,size.height*.8);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,1); checks++;
      await tap(size.width*.06,size.height*.8);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,0); checks++;
      await tap(size.width*.5,size.height*.8);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,0); checks++;
      await page.evaluate(()=>Reader.find('curiosity'));
      const selectedPage=(await page.evaluate(()=>Reader.debug())).page;
      await tap(size.width*.94,size.height*.8);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,selectedPage); checks++;
      await page.evaluate(()=>Reader.clearSelection()); await page.evaluate(()=>Reader.jump(0));
      await page.evaluate(()=>Reader.step(1));
      const second=await page.evaluate(()=>Reader.debug()); assert.equal(second.page,1); assert.ok(second.offset>0); checks++;
      const saved=await page.evaluate(()=>Reader.location());
      const passage=first.text.slice(saved.offset,saved.offset+40);
      await page.evaluate(s=>Reader.settings(s),{...settings,size:30,margin:40,font:'sans'}); await page.waitForTimeout(100);
      const bigger=await page.evaluate(()=>Reader.debug()); assert.ok(bigger.pages>first.pages); checks++;
      await page.evaluate(offset=>Reader.jump(offset),saved.offset);
      const expectedPage=await page.evaluate(offset=>{
        const c=document.getElementById('content'),v=document.getElementById('viewport'),w=document.createTreeWalker(c,NodeFilter.SHOW_TEXT);let n,seen=0;
        while(n=w.nextNode()) {if(seen+n.length>offset){const r=document.createRange();r.setStart(n,offset-seen);r.setEnd(n,offset-seen+1);return Math.floor((r.getBoundingClientRect().left+v.scrollLeft)/v.clientWidth);}seen+=n.length;}
      },saved.offset);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,expectedPage); checks++;
      await page.evaluate(s=>Reader.settings(s),{...settings,mode:'scroll'}); await page.waitForTimeout(100);
      const scrolling=await page.evaluate(()=>Reader.debug()); assert.equal(scrolling.mode,'scroll'); checks++;
      await page.evaluate(()=>Reader.jump(0));
      await swipe(size.width*.5,size.height*.8,size.width*.5,size.height*.3);
      assert.ok(await page.evaluate(()=>document.getElementById('viewport').scrollTop>100)); checks++;
      await page.evaluate(()=>Reader.jump(-1)); await page.waitForTimeout(100);
      await swipe(size.width*.5,size.height*.8,size.width*.5,size.height*.3);
      assert.deepEqual(await page.evaluate(()=>events.boundaries.at(-1)),['test',1]); checks++;
      await page.evaluate(offset=>Reader.jump(offset),saved.offset);
      const samePassage=await page.evaluate(offset=>document.getElementById('content').textContent.slice(offset,offset+40),saved.offset);
      assert.equal(samePassage,passage); checks++;
      const find=await page.evaluate(()=>Reader.find('curiosity')); assert.ok(find>=0); await page.waitForTimeout(150);
      const selection=await page.evaluate(()=>Reader.selected()); assert.equal(selection.text,'curiosity'); assert.equal(selection.start,find); checks++;
      const mark={id:'mark1',type:'highlight',start:selection.start,end:selection.end,color:'#f3d777'};
      await page.evaluate(mark=>Reader.refreshMarks([mark]),mark);
      const highlighted=await page.locator('mark').allTextContents(); assert.equal(highlighted.join(''),'curiosity'); checks++;
      const full=await page.evaluate(()=>document.getElementById('content').textContent); assert.equal(full,first.text); checks++;
      // A highlight spanning multiple nested nodes must preserve both markup and offsets.
      const start=first.text.indexOf('Learn with curiosity');
      await page.evaluate(({start,end})=>Reader.refreshMarks([{id:'multi',type:'highlight',start,end,color:'#f3d777'}]),{start,end:start+45});
      assert.equal((await page.locator('mark').allTextContents()).join(''),first.text.slice(start,start+45)); checks++;
      assert.equal(await page.evaluate(()=>document.getElementById('content').textContent),first.text); checks++;
      await page.evaluate(()=>Reader.refreshMarks([])); assert.equal(await page.locator('mark').count(),0); checks++;
      // Resume in page mode, traverse both ends, and retain text in a night theme.
      await page.evaluate(({html,settings})=>Reader.load({session:'test2',html,settings:{...settings,background:'#19201d',foreground:'#dce3dc'},offset:-1,marks:[]}),{html,settings}); await page.waitForTimeout(100);
      const last=await page.evaluate(()=>Reader.debug()); assert.equal(last.page,last.pages-1); checks++;
      await page.evaluate(()=>Reader.step(1)); assert.deepEqual(await page.evaluate(()=>events.boundaries.at(-1)),['test2',1]); checks++;
      await page.evaluate(()=>Reader.jump(0)); await page.evaluate(()=>Reader.step(-1)); assert.deepEqual(await page.evaluate(()=>events.boundaries.at(-1)),['test2',-1]); checks++;
      await page.evaluate(()=>Reader.load({session:'preview',html:document.getElementById('content').innerHTML,settings:{mode:'pages',font:'serif',size:20,lineHeight:1.65,margin:24,background:'#f7f5ef',foreground:'#282c27'},offset:0,marks:[{id:'preview-mark',type:'highlight',start:77,end:86,color:'#f3d777'}]}));
      await page.waitForTimeout(100); await page.screenshot({path:path.join(output,`reader-${size.width}.png`)});
      // Edge navigation must leave existing annotations and chapter links usable.
      await page.evaluate(({html,settings})=>Reader.load({session:'targets',html:'<p><a href="reader://section/1">Open chapter</a></p>'+html,settings,offset:0,marks:[]}),{html,settings}); await page.waitForTimeout(100);
      let boundaryCount=await page.evaluate(()=>events.boundaries.length);
      let target=await page.locator('a').first().boundingBox(); await tap(target.x+target.width/2,target.y+target.height/2);
      assert.deepEqual(await page.evaluate(()=>events.links.at(-1)),['targets','reader://section/1']);
      assert.equal(await page.evaluate(()=>events.boundaries.length),boundaryCount); checks++;
      await page.evaluate(({html,settings})=>Reader.load({session:'marks',html:'<p>curiosity</p>'+html,settings,offset:0,marks:[{id:'edge-mark',type:'highlight',start:0,end:9,color:'#f3d777'}]}),{html,settings}); await page.waitForTimeout(100);
      boundaryCount=await page.evaluate(()=>events.boundaries.length);
      target=await page.locator('mark').first().boundingBox(); await tap(target.x+target.width/2,target.y+target.height/2);
      assert.deepEqual(await page.evaluate(()=>events.annotations.at(-1)),['marks','edge-mark']);
      assert.equal(await page.evaluate(()=>events.boundaries.length),boundaryCount); checks++;
      await page.evaluate(s=>Reader.load({session:'images',html:'<img src="https://reader.local/images/fixture.svg"><img src="https://reader.local/images/fixture.svg">',settings:s,offset:0,marks:[]}),settings);
      await page.locator('img').first().evaluate(img=>img.decode()); await page.waitForTimeout(100);
      const imageOnly=await page.evaluate(()=>Reader.debug()); assert.equal(imageOnly.total,0); assert.ok(imageOnly.pages>=2); checks++;
      await page.evaluate(()=>Reader.jump(-1)); const imageLast=await page.evaluate(()=>Reader.debug()); assert.equal(imageLast.page,imageLast.pages-1); checks++;
      const imageBefore=await page.locator('img').first().evaluate(img=>({src:img.src,width:img.width,height:img.height,filter:getComputedStyle(img).filter}));
      await page.evaluate(s=>Reader.settings(s),{...settings,font:'mono',size:30,background:'#19201d',foreground:'#dce3dc'}); await page.waitForTimeout(100);
      const imageAfter=await page.locator('img').first().evaluate(img=>({src:img.src,width:img.width,height:img.height,filter:getComputedStyle(img).filter}));
      assert.deepEqual(imageAfter,imageBefore); checks++;
      // Android owns paged gestures; JavaScript must not turn a second page for the same touch.
      await page.goto('https://reader.local/index.html?native');
      await page.evaluate(({html,settings})=>Reader.load({session:'native',html,settings,offset:0,marks:[]}),{html,settings});
      await page.waitForFunction(()=>events.locations.some(x=>x.session==='native'));
      await swipe(size.width*.8,size.height*.65,size.width*.2,size.height*.65);
      assert.equal((await page.evaluate(()=>Reader.debug())).page,0); checks++;
      await page.evaluate(()=>Reader.edgeTap(.94,.8));
      assert.equal((await page.evaluate(()=>Reader.debug())).page,1); checks++;
      assert.deepEqual(errors,[]); checks++; await page.close();
    }
    fs.writeFileSync(path.join(output,'reader-results.json'),JSON.stringify({checks,status:'passed'},null,2));
    console.log(`PASS: ${checks} browser checks across phone and tablet viewports`);
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
