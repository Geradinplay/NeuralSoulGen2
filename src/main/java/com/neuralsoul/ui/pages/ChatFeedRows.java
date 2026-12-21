package com.neuralsoul.ui.pages;

import com.neuralsoul.model.ChatMessage;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Reconcile an immutable chat model with stable JavaFX rows, instead of clearing the feed per token. */
final class ChatFeedRows {
  private record Row(ChatMessage message,List<ChatMessage> legacyDiffs,StackPane container) {}
  private final VBox conversation;
  private final BiFunction<ChatMessage,List<ChatMessage>,Node> renderer;
  private final Supplier<Node> emptyRenderer;
  private Map<Integer,Row> rows = new HashMap<>();
  private Node empty;

  ChatFeedRows(VBox conversation,BiFunction<ChatMessage,List<ChatMessage>,Node> renderer,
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
        container.getChildren().setAll(renderer.apply(message,diffs));
        previous=new Row(message,diffs,container);
      }
      updated.put(i,previous);
      desired.add(previous.container());
    }
    if(permission!=null) desired.add(permission);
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
