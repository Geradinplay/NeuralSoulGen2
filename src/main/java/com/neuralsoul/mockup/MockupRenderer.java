package com.neuralsoul.mockup;

import javafx.scene.Node;
import javafx.scene.layout.Pane;
import java.util.HashMap;
import java.util.Map;

/** FX-thread-only host for HTML previews rendered in isolated worker processes. */
public final class MockupRenderer {
  private MockupRenderer() {}

  /** One session per chat row. Reuse HTML cards across streaming and layout rebuilds. */
  public static final class Session {
    private final Map<Integer,HtmlSlot> htmlSlots=new HashMap<>();
    private int index;
    private record HtmlSlot(String source,HtmlPreviewCard card) {}

    public void begin() { index=0; }
    public void end() {
      htmlSlots.entrySet().removeIf(entry->{
        if(entry.getKey()<index)return false;
        entry.getValue().card().close();
        return true;
      });
    }
    public void close() {
      htmlSlots.values().forEach(slot->slot.card().close());
      htmlSlots.clear();
    }
    public Node renderHtml(String source,boolean light) {
      int id=index++;
      HtmlSlot slot=htmlSlots.get(id);
      if(slot==null || !slot.source().equals(source)) {
        if(slot!=null)slot.card().close();
        slot=new HtmlSlot(source,new HtmlPreviewCard(source,light));
        htmlSlots.put(id,slot);
      }
      HtmlPreviewCard card=slot.card();
      if(card.getParent() instanceof Pane parent)parent.getChildren().remove(card);
      card.theme(light);
      return card;
    }
  }
}
