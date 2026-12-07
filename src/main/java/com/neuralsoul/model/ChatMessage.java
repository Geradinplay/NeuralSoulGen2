package com.neuralsoul.model;

import com.neuralsoul.avatar.AvatarTags;
import java.time.LocalTime;
import java.util.List;

/** Avatar commands are metadata, never part of the visible or spoken answer. */
public record ChatMessage(String author, String text, List<AvatarTags.Command> avatarCommands, LocalTime time) {
  public ChatMessage { avatarCommands = List.copyOf(avatarCommands); }
  public ChatMessage(String author, String text) { this(author, text, List.of()); }
  public ChatMessage(String author, String text, List<AvatarTags.Command> commands) {
    this(author, text, commands, LocalTime.now());
  }
}
