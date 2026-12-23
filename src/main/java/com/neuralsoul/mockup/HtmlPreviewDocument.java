package com.neuralsoul.mockup;

/** Builds the trusted outer document and an opaque-origin, script-enabled child.
 * No application objects or Java bridge are exposed to either document. */
final class HtmlPreviewDocument {
  private HtmlPreviewDocument() {}
  static String build(String html,boolean light) {
    if(html.length()>MockupProtocol.MAX_CHARS) throw new IllegalArgumentException("HTML слишком большой");
    String bg=light?"#f8f6ff":"#202332",text=light?"#29243b":"#e9e7f6",
        muted=light?"#69627b":"#a4a2ba",accent=light?"#6548b8":"#a68af7",border=light?"#d8d1e9":"#41445e";
    // The CSP precedes all model-controlled content. No allow-same-origin, forms,
    // popups, top navigation, or access to the parent document.
    String child="<!doctype html><html><head><meta charset=\"utf-8\">"
        +"<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; object-src 'none'; media-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'\">"
        +"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
        +"<style>:root{--ns-bg:"+bg+";--ns-text:"+text+";--ns-muted:"+muted+";--ns-accent:"+accent+";--ns-border:"+border+";color-scheme:"+(light?"light":"dark")+"}"
        +"*{box-sizing:border-box}html,body{margin:0;padding:0;background:var(--ns-bg);color:var(--ns-text);font:14px system-ui,sans-serif;overflow-wrap:anywhere}"
        +"body{padding:12px}::selection{background:#7054c8;color:white}button,input,select,textarea{font:inherit;color:inherit}img,svg,canvas{max-width:100%}"
        +"button{cursor:pointer;background:var(--ns-accent);color:"+(light?"white":"#211c30")+";border:0;border-radius:6px;padding:7px 10px} "
        +"input,select,textarea{background:var(--ns-bg);border:1px solid var(--ns-border);border-radius:5px;padding:6px} "
        +"</style></head><body>"
        // Install the measurement routine before any supplied scripts execute.
        +"<script>(function(){var p=parent,send=p.postMessage.bind(p),last=0;function measure(){var b=document.body;if(!b)return;var h=Math.ceil(Math.max(b.getBoundingClientRect().height,b.scrollHeight));if(h!==last){last=h;send({nsHeight:h},'*')}};window.setInterval(measure,150);window.addEventListener('load',measure);})();</script>"
        +inputScript()+html+"</body></html>";
    return "<!doctype html><html><head><meta charset=\"utf-8\">"
        +"<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-src about:; object-src 'none'; connect-src 'none'; form-action 'none'; base-uri 'none'\">"
        +"<style>html,body{margin:0;padding:0;overflow:hidden;background:"+bg+"}iframe{display:block;border:0;width:100%;height:160px}</style></head><body>"
        +"<iframe id=\"preview\" sandbox=\"allow-scripts\" srcdoc=\""+escapeAttribute(child)+"\"></iframe>"
        +"""
<script>
(function(){
  var pending=null,result=null;
  window.__nsHeight=160;
  window.__nsRequestCopy=function(id){
    pending=id;result=null;
    document.getElementById('preview').contentWindow.postMessage({nsInput:{type:'copy',id:id}},'*');
  };
  window.__nsTakeCopy=function(){var r=result;result=null;return r;};
  window.addEventListener('message',function(e){
    var f=document.getElementById('preview'),d=e.data;
    if(e.source!==f.contentWindow||!d)return;
    if(typeof d.nsHeight==='number'&&isFinite(d.nsHeight)){
      var h=Math.max(72,Math.min(900,Math.ceil(d.nsHeight)));
      if(Math.abs(h-window.__nsHeight)>2){window.__nsHeight=h;f.style.height=h+'px';}
    }
    if(pending!==null&&d.nsCopy===pending&&typeof d.text==='string'){
      result=JSON.stringify({id:pending,text:d.text.slice(0,65536)});pending=null;
    }
  });
})();
</script></body></html>
""";

  }
  /** Input forwarding inside the child origin, without exposing the application or JVM. */
  private static String inputScript() {
    return """
<script>
(function(){
  var pressed=null, hovered=null, focused=null, picker=null, anchor=null, textAnchor=null;
  var startX=0,startY=0,dragged=false,allowClick=true;
  var send=parent.postMessage.bind(parent);
  function field(el){
    return el&&(el.tagName==='TEXTAREA'||(el.tagName==='INPUT'&&['text','search','url','tel','email','password','number'].indexOf(el.type)>=0));
  }
  function control(el){return el&&el.closest('input,textarea,select,button,label,a[href],[contenteditable],[tabindex]');}
  function boundary(c){
    if(!document.caretRangeFromPoint)return null;
    var x=Math.max(0,Math.min(innerWidth-1,c.x)),y=Math.max(0,Math.min(innerHeight-1,c.y));
    var r=document.caretRangeFromPoint(x,y);
    if(r&&r.startContainer.nodeType===3&&document.body.contains(r.startContainer)&&r.startContainer.textContent.trim()){
      var test=document.createRange();test.selectNodeContents(r.startContainer);
      var inside=Array.prototype.some.call(test.getClientRects(),function(b){return x>=b.left&&x<=b.right&&y>=b.top&&y<=b.bottom;});
      if(inside)return r;
    }
    // WebKit can return the body or null when the pointer is just past the end of a line.
    // Resolve the nearest rendered text line, then let WebKit do the glyph hit testing.
    var walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null,false),node,best=null,distance=Infinity,probe=document.createRange(),count=0;
    while((node=walker.nextNode())&&count++<2500){
      var el=node.parentElement;if(!el||!node.textContent.trim()||el.closest('script,style,textarea,input,select,button,[hidden]'))continue;
      var st=getComputedStyle(el);if(st.visibility==='hidden'||st.display==='none'||st.userSelect==='none'||st.webkitUserSelect==='none')continue;
      probe.selectNodeContents(node);
      var rects=probe.getClientRects();
      for(var i=0;i<rects.length;i++){
        var b=rects[i];if(b.width<=0||b.height<=0)continue;
        var px=Math.max(b.left+.1,Math.min(b.right-.1,x)),py=Math.max(b.top+.1,Math.min(b.bottom-.1,y));
        var d=Math.pow(x-px,2)+10000*Math.pow(y-py,2);
        if(d<distance){distance=d;best={x:px,y:py,node:node,line:b};}
      }
    }
    if(best){
      r=document.caretRangeFromPoint(best.x,best.y);
      if(r&&r.startContainer===best.node&&r.startOffset>0&&x>=best.line.left&&x<=best.line.right)return r;
      // At the outside of a line the native API sometimes jumps to offset zero.
      // Resolve the closest glyph in that text node instead.
      var text=best.node.textContent,closest=Infinity,offset=0,rtl=getComputedStyle(best.node.parentElement).direction==='rtl';
      for(var j=0;j<text.length;){
        var next=j+(text.codePointAt(j)>65535?2:1);probe.setStart(best.node,j);probe.setEnd(best.node,next);
        var boxes=probe.getClientRects();
        for(var k=0;k<boxes.length;k++){
          var g=boxes[k];if(g.width<=0||g.height<=0||g.bottom<=best.line.top||g.top>=best.line.bottom)continue;
          var midY=(g.top+g.bottom)/2,left=Math.pow(x-g.left,2)+Math.pow(y-midY,2),right=Math.pow(x-g.right,2)+Math.pow(y-midY,2);
          if(left<closest){closest=left;offset=rtl?next:j;}
          if(right<closest){closest=right;offset=rtl?j:next;}
        }
        j=next;
      }
      var out=document.createRange();out.setStart(best.node,offset);out.collapse(true);return out;
    }
    return null;
  }
  function mark(c){
    var end=boundary(c),sel=window.getSelection();
    if(!anchor||!end||!sel)return;
    try{
      if(sel.setBaseAndExtent)sel.setBaseAndExtent(anchor.startContainer,anchor.startOffset,end.startContainer,end.startOffset);
      else {sel.removeAllRanges();sel.addRange(anchor);sel.extend(end.startContainer,end.startOffset);}
    }catch(e){}
  }
  function clearSelection(){var sel=window.getSelection();if(sel)sel.removeAllRanges();}
  function selectionText(){
    if(field(focused)){
      if(focused.type==='password')return '';
      if(typeof focused.selectionStart==='number')return focused.value.slice(focused.selectionStart,focused.selectionEnd);
    }
    var sel=window.getSelection();return sel?sel.toString():'';
  }
  function selectAll(){
    if(field(focused)){try{focused.select();return;}catch(e){}}
    var sel=window.getSelection(),range=document.createRange();
    range.selectNodeContents(focused&&focused.isContentEditable?focused:document.body);
    sel.removeAllRanges();sel.addRange(range);
  }
  function caretFor(el,c){
    // Mirror the actual control text layout (including wrapping and scroll position) for hit testing.
    var r=el.getBoundingClientRect(),st=getComputedStyle(el),mirror=document.createElement('div');
    var props=['fontFamily','fontSize','fontWeight','fontStyle','lineHeight','letterSpacing','textAlign','direction','paddingTop','paddingRight','paddingBottom','paddingLeft','borderTopWidth','borderRightWidth','borderBottomWidth','borderLeftWidth','boxSizing'];
    props.forEach(function(p){mirror.style[p]=st[p];});
    mirror.style.position='fixed';mirror.style.left=r.left+'px';mirror.style.top=r.top+'px';
    mirror.style.width=r.width+'px';mirror.style.height=r.height+'px';mirror.style.borderStyle='solid';
    mirror.style.borderColor='transparent';mirror.style.color='transparent';mirror.style.background='transparent';
    mirror.style.overflow='hidden';mirror.style.zIndex='2147483647';
    mirror.style.whiteSpace=el.tagName==='TEXTAREA'?'pre-wrap':'pre';mirror.style.overflowWrap='break-word';
    var value=el.value||'',node=document.createTextNode(el.type==='password'?value.replace(/./g,'•'):value);
    mirror.appendChild(node);document.body.appendChild(mirror);
    mirror.scrollLeft=el.scrollLeft;mirror.scrollTop=el.scrollTop;
    var hit=document.caretRangeFromPoint&&document.caretRangeFromPoint(Math.max(r.left+1,Math.min(r.right-1,c.x)),Math.max(r.top+1,Math.min(r.bottom-1,c.y)));
    var index=hit&&hit.startContainer===node?hit.startOffset:(c.x<r.left+r.width/2?0:value.length);
    mirror.remove();return index;
  }
  function markField(el,c){
    if(!field(el)||typeof el.selectionStart!=='number')return;
    var end=caretFor(el,c),a=textAnchor===null?end:textAnchor;
    try{el.setSelectionRange(Math.min(a,end),Math.max(a,end),end<a?'backward':'forward');}catch(e){}
  }
  function fire(el,name,init){return !el||el.dispatchEvent(new MouseEvent(name,Object.assign({bubbles:true,cancelable:true},init)));}
  function pointer(el,name,init){return !el||typeof PointerEvent!=='function'||el.dispatchEvent(new PointerEvent(name,Object.assign({bubbles:true,cancelable:true,pointerId:1,pointerType:'mouse',isPrimary:true},init)));}
  function input(el){el.dispatchEvent(new Event('input',{bubbles:true}));}
  function change(el){el.dispatchEvent(new Event('change',{bubbles:true}));}
  function slider(el,x){
    if(!el||el.tagName!=='INPUT'||el.type!=='range')return;
    var r=el.getBoundingClientRect(),lo=Number(el.min||0),hi=Number(el.max||100),step=Number(el.step||1)||1;
    var next=lo+Math.max(0,Math.min(1,(x-r.left)/Math.max(1,r.width)))*(hi-lo);
    el.value=String(Math.max(lo,Math.min(hi,lo+Math.round((next-lo)/step)*step))); input(el);
  }
  function target(c){return document.elementFromPoint(c.x,c.y);}
  function textInput(el,c){
    if(!el||el.disabled||el.readOnly)return;
    var type=el.tagName==='INPUT'?el.type:'';
    var isText=el.tagName==='TEXTAREA'||(el.tagName==='INPUT'&&['text','search','url','tel','email','password','number'].indexOf(type)>=0);
    if(!isText)return;
    var value=el.value||'',a=typeof el.selectionStart==='number'?el.selectionStart:value.length,b=typeof el.selectionEnd==='number'?el.selectionEnd:a;
    var next=value,caret=a;
    if(c.kind==='typed'&&!c.ctrl&&!c.alt&&c.char&&c.char.charCodeAt(0)>=32){
      next=value.slice(0,a)+c.char+value.slice(b);caret=a+c.char.length;
    }else if(c.kind==='pressed'&&c.code==='BACK_SPACE'){
      if(a===b)a=Math.max(0,a-1);next=value.slice(0,a)+value.slice(b);caret=a;
    }else if(c.kind==='pressed'&&c.code==='DELETE'){
      if(a===b)b=Math.min(value.length,b+1);next=value.slice(0,a)+value.slice(b);caret=a;
    }else if(c.kind==='pressed'&&c.code==='ENTER'&&el.tagName==='TEXTAREA'){
      next=value.slice(0,a)+'\\n'+value.slice(b);caret=a+1;
    }else if(c.kind==='pressed'&&(c.code==='LEFT'||c.code==='RIGHT'||c.code==='HOME'||c.code==='END')){
      var backwards=el.selectionDirection==='backward',base=backwards?b:a,active=backwards?a:b;
      caret=c.code==='HOME'?0:c.code==='END'?value.length:c.code==='LEFT'?Math.max(0,c.shift?active-1:a===b?a-1:a):Math.min(value.length,c.shift?active+1:a===b?b+1:b);
      try{if(c.shift)el.setSelectionRange(Math.min(base,caret),Math.max(base,caret),caret<base?'backward':'forward');else el.setSelectionRange(caret,caret)}catch(e){}return;
    }else if(c.kind==='pressed'&&c.ctrl&&c.code==='A'){try{el.select()}catch(e){}return;}
    else return;
    el.value=next;try{el.setSelectionRange(caret,caret)}catch(e){}input(el);
  }
  function openSelect(el){
    if(picker){picker.remove();picker=null;}
    var r=el.getBoundingClientRect(),list=document.createElement('div');
    list.setAttribute('style','position:fixed;z-index:2147483647;max-height:180px;overflow:auto;background:var(--ns-bg);border:1px solid var(--ns-border);border-radius:6px;padding:4px;box-shadow:0 4px 12px #0004;display:flex;flex-direction:column;gap:2px;');
    list.style.left=Math.max(0,r.left)+'px';list.style.top=Math.max(0,Math.min(r.bottom,window.innerHeight-180))+'px';list.style.minWidth=Math.max(80,r.width)+'px';
    Array.prototype.slice.call(el.options,0,100).forEach(function(option,i){
      if(option.disabled)return;
      var button=document.createElement('button');button.type='button';button.textContent=option.text;
      button.style.cssText='text-align:left;background:var(--ns-bg);color:var(--ns-text);border:0;padding:6px;border-radius:3px';
      if(i===el.selectedIndex)button.style.background='var(--ns-border)';
      button.addEventListener('click',function(){el.selectedIndex=i;input(el);change(el);list.remove();picker=null;focused=el;});
      list.appendChild(button);
    });
    document.body.appendChild(list);picker=list;
  }
  function keyboard(c){
    var el=focused||document.activeElement||document.body;
    if(!el)return;
    if(c.kind==='pressed'&&c.ctrl&&c.code==='A'){selectAll();return;}
    if(c.ctrl&&['C','X','V'].indexOf(c.code)>=0)return;
    var key=c.kind==='typed'?c.char:({BACK_SPACE:'Backspace',DELETE:'Delete',ENTER:'Enter',TAB:'Tab',LEFT:'ArrowLeft',RIGHT:'ArrowRight',UP:'ArrowUp',DOWN:'ArrowDown',SPACE:' ',ESCAPE:'Escape',CONTROL:'Control',SHIFT:'Shift',ALT:'Alt',HOME:'Home',END:'End',PAGE_UP:'PageUp',PAGE_DOWN:'PageDown'}[c.code]||(/^[A-Z]$/.test(c.code)?(c.shift?c.code:c.code.toLowerCase()):c.code));
    var name=c.kind==='pressed'?'keydown':c.kind==='released'?'keyup':'keypress';
    var code=/^[A-Z]$/.test(c.code)?'Key'+c.code:/^DIGIT[0-9]$/.test(c.code)?'Digit'+c.code.slice(-1):c.code;
    var evt=new KeyboardEvent(name,{bubbles:true,cancelable:true,key:key,code:code,shiftKey:!!c.shift,ctrlKey:!!c.ctrl,altKey:!!c.alt});
    if(!el.dispatchEvent(evt))return;
    if(c.kind==='pressed'&&c.code==='TAB'){
      var fields=Array.prototype.slice.call(document.querySelectorAll('button,input,textarea,select,a[href],[tabindex]')).filter(function(n){return !n.disabled&&n.tabIndex>=0;});
      if(fields.length){var i=fields.indexOf(el);focused=fields[(i+(c.shift?-1:1)+fields.length)%fields.length];focused.focus();}return;
    }
    if(c.kind==='pressed'&&el.tagName==='SELECT'&&(c.code==='UP'||c.code==='DOWN')){
      el.selectedIndex=Math.max(0,Math.min(el.options.length-1,el.selectedIndex+(c.code==='UP'?-1:1)));input(el);change(el);if(picker){picker.remove();picker=null;}return;
    }
    if(c.kind==='pressed'&& (c.code==='SPACE'||c.code==='ENTER')&&(el.tagName==='BUTTON'||(el.tagName==='INPUT'&&['checkbox','radio','button','submit'].indexOf(el.type)>=0))){el.click();return;}
    if(el.isContentEditable){
      if(c.kind==='typed'&&!c.ctrl&&!c.alt&&c.char&&c.char.charCodeAt(0)>=32)document.execCommand('insertText',false,c.char);
      else if(c.kind==='pressed'&&c.code==='BACK_SPACE')document.execCommand('delete');
      else if(c.kind==='pressed'&&c.code==='DELETE')document.execCommand('forwardDelete');
      else if(c.kind==='pressed'&&c.code==='ENTER')document.execCommand('insertParagraph');
      return;
    }
    textInput(el,c);
  }
  window.addEventListener('message',function(e){
    if(e.source!==parent||!e.data||!e.data.nsInput)return;
    var c=e.data.nsInput;
    if(c.type==='copy'){send({nsCopy:c.id,text:selectionText().slice(0,65536)},'*');return;}
    if(c.type==='selectAll'){selectAll();return;}
    if(c.type==='cancel'){pressed=null;anchor=null;textAnchor=null;dragged=false;return;}
    if(c.type==='key'){keyboard(c);return;}
    if(c.type==='scroll'){var t=target(c);while(t&&t!==document.body&&t.scrollHeight<=t.clientHeight)t=t.parentElement;if(t&&t!==document.body)t.scrollTop-=c.dy;else window.scrollBy(0,-c.dy);return;}
    if(c.type!=='mouse')return;
    var el=target(c), init={clientX:c.x,clientY:c.y,button:0,buttons:c.down?1:0,shiftKey:!!c.shift,ctrlKey:!!c.ctrl,altKey:!!c.alt,detail:c.count||1};
    if(c.kind==='move'||c.kind==='drag'){
      if(el!==hovered){fire(hovered,'mouseout',init);fire(el,'mouseover',init);hovered=el;}
      pointer(el,'pointermove',init);fire(el,'mousemove',init);
      if(pressed&&c.down){
        if(Math.hypot(c.x-startX,c.y-startY)>3)dragged=true;
        if(allowClick&&dragged){slider(pressed,c.x);if(textAnchor!==null)markField(pressed,c);else if(anchor)mark(c);}
      }return;
    }
    if(c.kind==='press'){
      pressed=el;anchor=null;textAnchor=null;dragged=false;allowClick=true;startX=c.x;startY=c.y;
      if(!el)return;
      var focus=control(el),candidate=focus&&focus.closest('input,textarea,select,button,[contenteditable],[tabindex]');
      if(candidate){focused=candidate;try{candidate.focus()}catch(e){}}
      else if(!picker||!picker.contains(el)){if(focused)focused.blur();focused=null;}
      if(picker&&!picker.contains(el)&&(!focus||focus.tagName!=='SELECT')){picker.remove();picker=null;}
      allowClick=pointer(el,'pointerdown',init);allowClick=fire(el,'mousedown',init)&&allowClick;
      if(!allowClick)return;
      if(field(el)){
        clearSelection();textAnchor=caretFor(el,c);
        try{el.setSelectionRange(textAnchor,textAnchor)}catch(e){}
      }else if(!focus||focus.isContentEditable){
        clearSelection();anchor=boundary(c);
      }else clearSelection();
      slider(el,c.x);return;
    }
    if(c.kind==='release'){
      var down=pressed;pressed=null;
      pointer(el,'pointerup',init);fire(el,'mouseup',init);
      if(!down)return;
      if(Math.hypot(c.x-startX,c.y-startY)>3)dragged=true;
      if(allowClick&&dragged){if(textAnchor!==null)markField(down,c);else if(anchor)mark(c);}
      if(down.tagName==='INPUT'&&down.type==='range'){if(allowClick){slider(down,c.x);change(down);}anchor=null;textAnchor=null;return;}
      var originalControl=control(down),endControl=control(el);
      var activation=down===el?el:(originalControl&&originalControl===endControl?originalControl:null);
      if(!dragged&&activation&&!activation.disabled&&(!originalControl||(!originalControl.disabled&&originalControl.tagName!=='A'))){
        if(activation.tagName==='SELECT')openSelect(activation);
        else if(activation.tagName!=='INPUT'||activation.type!=='file'){fire(activation,'click',init);if(c.count===2)fire(activation,'dblclick',init);}
      }
      anchor=null;textAnchor=null;return;
    }
    // Older hosts sent click after release. Ignore it to avoid double activation.

  });
})();
</script>
""";
  }

  private static String escapeAttribute(String s) {
    return s.replace("&","&amp;").replace("\"","&quot;").replace("<","&lt;").replace(">","&gt;");
  }
}
