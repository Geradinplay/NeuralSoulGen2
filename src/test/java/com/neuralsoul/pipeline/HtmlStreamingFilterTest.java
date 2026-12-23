package com.neuralsoul.pipeline;

import com.neuralsoul.mockup.MockupProtocol;
import com.neuralsoul.model.Profile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real streaming boundary without inference, speech services or UI workers. */
final class HtmlStreamingFilterTest {
  private static final String BLOCK=MockupProtocol.OPEN
      +"<style>.panel{display:grid}</style><script>const tool='[[FILE_TOOL:write|x|y]]';"
      +"const avatar='[expression:angry]';</script><button>Run</button>"+MockupProtocol.CLOSE;

  @Test void htmlIsOpaqueAndNeverSpokenAtEveryChunkBoundary() throws Exception {
    String response="Before\n"+BLOCK+"\nAfter";
    for(int split=0;split<=response.length();split++) {
      Filter filter=new Filter();
      filter.accept(response.substring(0,split));
      filter.accept(response.substring(split));
      filter.finish();
      assertEquals(response,filter.visible(),"visible split="+split);
      assertEquals(response,filter.chat.toString(),"chat split="+split);
      assertEquals("Before\n\nAfter",filter.speech.toString(),"speech split="+split);
    }
  }

  @Test void handlesCharacterByCharacterCrLfHtmlAndMultipleBlocks() throws Exception {
    String response="A"+BLOCK.replaceFirst("\n","\r\n")+"\nB"+BLOCK+"\nC";
    Filter filter=new Filter();
    for(int i=0;i<response.length();i++)filter.accept(response.substring(i,i+1));
    filter.finish();
    assertEquals(response,filter.visible());
    assertEquals(response,filter.chat.toString());
    assertEquals("A\nB\nC",filter.speech.toString());
  }

  @Test void detectsRealToolCallAfterHtmlButNotInsideIt() throws Exception {
    Filter filter=new Filter();
    filter.accept(BLOCK+"\n");
    RuntimeException tool=assertThrows(RuntimeException.class,
        ()->filter.accept("[[FILE_TOOL:read|example.txt]]"));
    assertEquals("FileToolDetected",tool.getClass().getSimpleName());
    assertEquals(BLOCK+"\n",filter.visible());
    assertFalse(filter.speech.toString().contains("FILE_TOOL"));
  }

  @Test void incompleteHtmlIsReplacedWithoutLeakingToSpeech() throws Exception {
    Filter filter=new Filter();
    filter.accept("Before"+MockupProtocol.OPEN+"<script>[[FILE_TOOL:read|x]]");
    filter.finish();
    assertEquals("Before",filter.speech.toString());
    assertEquals("Before"+MockupProtocol.OPEN+"incomplete"+MockupProtocol.CLOSE,filter.visible());
    assertEquals(filter.visible(),filter.chat.toString());
  }

  @Test void oversizedHtmlIsDiscardedUntilClosingFenceAndProseResumes() throws Exception {
    Filter filter=new Filter();
    filter.accept("Before"+MockupProtocol.OPEN+"x".repeat(MockupProtocol.MAX_CHARS+100));
    filter.accept("discarded [[FILE_TOOL:read|x]]"+MockupProtocol.CLOSE+"\nAfter");
    filter.finish();
    assertEquals("Before\nAfter",filter.speech.toString());
    assertEquals("Before"+MockupProtocol.OPEN+"oversized"+MockupProtocol.CLOSE+"\nAfter",filter.visible());
    assertEquals(filter.visible(),filter.chat.toString());
  }

  private static final class Filter {
    final StringBuilder chat=new StringBuilder(),speech=new StringBuilder();
    private final Object delegate;
    private final Method accept,finish,visible;
    Filter() throws Exception {
      GenerationPipeline pipeline=new GenerationPipeline(null,null);
      Class<?> type=Class.forName(GenerationPipeline.class.getName()+"$StreamingMemoryToolFilter");
      var constructor=type.getDeclaredConstructor(GenerationPipeline.class,Profile.class,String.class,Consumer.class,Consumer.class);
      constructor.setAccessible(true);
      Consumer<String> prose=text->{chat.append(text);speech.append(text);};
      Consumer<String> html=chat::append;
      delegate=constructor.newInstance(pipeline,Profile.NORMAL,null,prose,html);
      accept=method(type,"accept",String.class);
      finish=method(type,"finish");
      visible=method(type,"visibleText");
    }
    void accept(String text) throws Exception { invoke(accept,text); }
    void finish() throws Exception { invoke(finish); }
    String visible() throws Exception { return (String)invoke(visible); }
    private Object invoke(Method method,Object... args) throws Exception {
      try{return method.invoke(delegate,args);}
      catch(InvocationTargetException e){
        if(e.getCause() instanceof Exception cause)throw cause;
        throw e;
      }
    }
    private static Method method(Class<?> type,String name,Class<?>... args) throws Exception {
      Method method=type.getDeclaredMethod(name,args);method.setAccessible(true);return method;
    }
  }
}
