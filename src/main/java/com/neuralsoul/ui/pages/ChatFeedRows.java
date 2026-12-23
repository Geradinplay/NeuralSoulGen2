package com.neuralsoul.ui.pages;

import com.neuralsoul.model.ChatMessage;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import java.util.*;
import com.neuralsoul.mockup.MockupRenderer;
import java.util.function.Supplier;

/** Reconcile an immutable chat model with stable JavaFX rows, instead of clearing the feed per token. */
final class ChatFeedRows {
  private record Row(ChatMessage message,List<ChatMessage> legacyDiffs,StackPane container,MockupRenderer.Session mockups) {}
  @FunctionalInterface interface Renderer { Node render(ChatMessage message,List<ChatMessage> diffs,MockupRenderer.Session mockups); }
  private final VBox conversation;
  private final Renderer renderer;
  private final Supplier<Node> emptyRenderer;
  private Map<Integer,Row> rows = new HashMap<>();
  private Node empty;

  ChatFeedRows(VBox conversation,Renderer renderer,
               Supplier<Node> emptyRenderer) {
    this.conversation=conversation;
    this.renderer=renderer;
    this.emptyRenderer=emptyRenderer;
  }

  void render(List<ChatMessage> messages,Node permission,boolean invalidate) {
    ChatDiffLayout.Layout layout=ChatDiffLayout.group(messages);
    Map<Integer,Row> updated=new HashMap<>();
    List<Node> desired=new ArrayList<>();
    if(messages.isEmpty()) {
      if(empty==null || invalidate) empty=emptyRenderer.get();
      desired.add(empty);
    }
    for(int i=0;i<messages.size();i++) {
      if(layout.embedded().contains(i)) continue;
      ChatMessage message=messages.get(i);
      List<ChatMessage> diffs=List.copyOf(layout.attachments().getOrDefault(i,List.of()));
      Row previous=rows.get(i);
      if(previous==null || invalidate || !previous.message().equals(message) || !previous.legacyDiffs().equals(diffs)) {
        StackPane container=previous==null?new StackPane():previous.container();
        container.setAlignment(javafx.geometry.Pos.TOP_LEFT);
        container.setMinWidth(0);
        container.setMaxWidth(Double.MAX_VALUE);
        // Retain isolated HTML workers and their interactive state while the row streams.
        MockupRenderer.Session mockups=previous!=null && previous.message().author().equals(message.author())
            && previous.message().time().equals(message.time()) ? previous.mockups() : new MockupRenderer.Session();
        mockups.begin();
        container.getChildren().setAll(renderer.render(message,diffs,mockups));
        mockups.end();
        previous=new Row(message,diffs,container,mockups);
      }
      updated.put(i,previous);
      desired.add(previous.container());
    }
    if(permission!=null) desired.add(permission);
    Set<MockupRenderer.Session> retained=Collections.newSetFromMap(new IdentityHashMap<>());
    updated.values().forEach(row->retained.add(row.mockups()));
    rows.values().forEach(row->{if(!retained.contains(row.mockups()))row.mockups().close();});
    rows=updated;

    // Preserve identical prefix and suffix, including selection and open image/code controls.
    var children=conversation.getChildren();
    int prefix=0, common=Math.min(children.size(),desired.size());
    while(prefix<common && children.get(prefix)==desired.get(prefix)) prefix++;
    int oldEnd=children.size(),newEnd=desired.size();
    while(oldEnd>prefix && newEnd>prefix && children.get(oldEnd-1)==desired.get(newEnd-1)) {
      oldEnd--; newEnd--;
    }
    if(oldEnd>prefix) children.subList(prefix,oldEnd).clear();
    if(newEnd>prefix) children.addAll(prefix,desired.subList(prefix,newEnd));
  }
}
