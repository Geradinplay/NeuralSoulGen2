package com.neuralsoul.mockup;

import com.neuralsoul.avatar.AvatarTags;
import com.neuralsoul.config.AgentPrompts;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class MockupProtocolTest {
  @Test void recognizesOnlyHtmlOpenersWithEitherLineEnding() {
    assertEquals(List.of("```neuralsoul-html\n", "```neuralsoul-html\r\n"), MockupProtocol.OPENERS);
    for (String opener : MockupProtocol.OPENERS) {
      String block=opener+"<button>Run</button>"+MockupProtocol.CLOSE;
      assertEquals(2, MockupProtocol.start("x "+block,0));
      assertEquals(opener, MockupProtocol.openerAt(block,0));
      assertTrue(MockupProtocol.isBlock(opener));
      assertEquals(block.length(), MockupProtocol.end(block,0));
    }
    assertEquals(-1, MockupProtocol.start("```neuralsoul-ui\n{}\n```",0));
    assertFalse(MockupProtocol.isBlock("```neuralsoul-ui\n"));
    assertEquals(-1, MockupProtocol.start("```html\n<p>source</p>\n```",0));
  }

  @Test void keepsHtmlVerbatimWhileCleaningProse() {
    String block=MockupProtocol.OPEN+"<script>const a='[expression:angry]'; const b='[[FILE_TOOL:write|x|y]]';</script>"+MockupProtocol.CLOSE;
    List<AvatarTags.Command> commands=new ArrayList<>();
    String result=MockupProtocol.mapProse("Before [expression:happy]\n"+block+"\nAfter",
        part->AvatarTags.clean(part,commands::add),true);
    assertEquals("Before \n"+block+"\nAfter",result);
    assertEquals(List.of(new AvatarTags.Command(null,"happy")),commands);
    assertEquals("Before \n\n\nAfter",MockupProtocol.prose(result));
  }

  @Test void excludesAllHtmlBlocksFromSpeechIncludingUnfinishedTail() {
    String complete=MockupProtocol.OPEN+"<style>p{color:red}</style><p>First</p>"+MockupProtocol.CLOSE;
    String unfinished=MockupProtocol.OPEN_CRLF+"<script>const unfinished = '";
    assertEquals("Start\n\nMiddle\n",MockupProtocol.prose("Start"+complete+"\nMiddle"+unfinished));
    assertEquals(unfinished,MockupProtocol.mapProse(unfinished,String::toUpperCase,true));
  }

  @Test void waitsForClosingFenceLineToFinishDuringStreaming() {
    String block=MockupProtocol.OPEN+"<p>Preview</p>"+MockupProtocol.CLOSE;
    assertEquals(-1,MockupProtocol.end(block,0,false));
    assertEquals(block.length(),MockupProtocol.end(block+"\n",0,false));
    assertEquals(block.length(),MockupProtocol.end(block+"\r\n",0,false));
    assertEquals(-1,MockupProtocol.end(block+"javascript",0));
    assertEquals(-1,MockupProtocol.end("```neuralsoul-ui\n{}\n```",0));
  }

  @Test void ignoresFenceLikeTextUntilAnActualClosingLine() {
    String block=MockupProtocol.OPEN+"<script>const value=`\n```not-a-fence`;</script>"+MockupProtocol.CLOSE;
    assertEquals(block.length(),MockupProtocol.end(block,0));
  }

  @Test void defaultPromptAdvertisesOnlyHtmlRendering() {
    String prompt=AgentPrompts.defaultGeneralPrompt();
    assertTrue(prompt.contains(MockupProtocol.OPEN));
    assertTrue(prompt.contains("CSS and JavaScript"));
    assertFalse(prompt.contains("neuralsoul-ui"));
    assertFalse(prompt.contains("MockupSpec"));
  }
}
