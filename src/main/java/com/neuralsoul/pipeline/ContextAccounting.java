package com.neuralsoul.pipeline;

import com.neuralsoul.service.api.ConversationTurn;
import java.util.*;

/** Pure accounting of the real prompt; no model requests or GUI dependencies. */
final class ContextAccounting {
  private ContextAccounting() {}
  record Parts(int system,int summary,int history,int memory,int request,int tools,
               int overhead,int historyMessages,int images) {}
  static Parts count(List<ConversationTurn> prompt, List<ConversationTurn> retained, String memoryBlock) {
    Set<ConversationTurn> historical=Collections.newSetFromMap(new IdentityHashMap<>());
    historical.addAll(retained);
    double system=0,summary=0,history=0,memory=0,request=0,tools=0;
    int messages=0,images=0;
    boolean seenRequest=false;
    for(ConversationTurn turn:prompt) {
      String value=Objects.toString(turn.content(),"");
      images+=turn.images().size();
      double tokens=estimate(value);
      if(historical.contains(turn)) { history+=tokens; messages++; }
      else if("system".equals(turn.role()) && value.startsWith("[CONVERSATION SUMMARY]\n")) summary+=tokens;
      else if(!seenRequest && "user".equals(turn.role())) {
        seenRequest=true;
        if(memoryBlock!=null && !memoryBlock.isEmpty() && value.endsWith(memoryBlock)) {
          memory+=estimate(memoryBlock);
          request+=estimate(value.substring(0,value.length()-memoryBlock.length()));
        } else request+=tokens;
      } else if(!seenRequest && "system".equals(turn.role())) system+=tokens;
      else tools+=tokens;
    }
    return new Parts(ceil(system),ceil(summary),ceil(history),ceil(memory),ceil(request),ceil(tools),
        64+8*prompt.size(),messages,images);
  }
  static int ceil(double n) { return (int)Math.min(Integer.MAX_VALUE,Math.ceil(Math.max(0,n))); }
  /** Same heuristic as the original context-budget estimator. */
  static double estimate(String value) {
    if(value==null || value.isEmpty()) return 0;
    double tokens=0;
    for(int i=0;i<value.length();) {
      int cp=value.codePointAt(i); i+=Character.charCount(cp);
      if(Character.isWhitespace(cp)) tokens+=0.04;
      else if((cp>=0x0400&&cp<=0x052F)||(cp>=0x2DE0&&cp<=0x2DFF)) tokens+=0.50;
      else if(cp<128&&(Character.isLetterOrDigit(cp)||"_-./".indexOf(cp)>=0)) tokens+=0.25;
      else if(cp<128) tokens+=0.35;
      else tokens+=0.45;
    }
    return tokens;
  }
}
