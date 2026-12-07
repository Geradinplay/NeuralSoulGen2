package com.neuralsoul.avatar;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;

/** Avatar commands are separate from the double-bracket tool protocol. */
public final class AvatarTags {
  private AvatarTags() {}
  public record Command(String animation, String expression) {}
  private static final Pattern FIELD=Pattern.compile("(?i)\\s*(animation|expression)\\s*:\\s*([^,\\[\\]\\r\\n]+?)\\s*");
  private static final Pattern START=Pattern.compile("(?i)^\\[\\s*(animation|expression)\\s*:");
  public static Command parse(String block) {
    if(!block.startsWith("[")||!block.endsWith("]"))return null;
    String a=null,e=null;
    for(String part:block.substring(1,block.length()-1).split(",",-1)){
      Matcher m=FIELD.matcher(part);if(!m.matches()||m.group(2).isBlank())return null;
      if(m.group(1).equalsIgnoreCase("animation")){if(a!=null)return null;a=m.group(2).strip();}
      else {if(e!=null)return null;e=m.group(2).strip();}
    }
    return a==null&&e==null?null:new Command(a,e);
  }
  public static String clean(String text, Consumer<Command> commands){
    StringBuilder out=new StringBuilder();Stream s=new Stream(out::append,commands);s.accept(text);s.finish();return out.toString();
  }
  /** Holds only an ambiguous tag prefix or an unfinished avatar command. */
  public static final class Stream {
    private final StringBuilder pending=new StringBuilder();
    private final Consumer<String> output;private final Consumer<Command> commands;
    private int codeTicks;
    public Stream(Consumer<String> output,Consumer<Command> commands){this.output=output;this.commands=commands;}
    public void accept(String text){if(text!=null){pending.append(text);drain(false);}}
    public void finish(){drain(true);}
    private void drain(boolean end){
      while(pending.length()>0){
        int at=pending.indexOf("`");
        if(codeTicks==0){int bracket=pending.indexOf("[");if(at<0||(bracket>=0&&bracket<at))at=bracket;}
        if(at<0){output.accept(pending.toString());pending.setLength(0);return;}
        if(at>0){output.accept(pending.substring(0,at));pending.delete(0,at);continue;}
        if(pending.charAt(0)=='`'){
          int n=1;while(n<pending.length()&&pending.charAt(n)=='`')n++;
          if(n==pending.length()&&!end)return;
          if(codeTicks==0)codeTicks=n;else if(codeTicks==n)codeTicks=0;
          output.accept(pending.substring(0,n));pending.delete(0,n);continue;
        }
        if(pending.length()>1&&pending.charAt(1)=='['){output.accept("[[");pending.delete(0,2);continue;}
        String p=pending.toString();String tail=p.substring(1).stripLeading().toLowerCase(Locale.ROOT);
        boolean prefix="animation".startsWith(tail)||"expression".startsWith(tail)||tail.matches("(?:animation|expression)\\s*");
        if(START.matcher(p).find()){
          int close=p.indexOf(']');int nested=p.indexOf('[',1);
          if(close<0&&nested<0&&!end&&p.length()<8192)return;
          if(close>=0&&(nested<0||nested>close)){
            String block=p.substring(0,close+1);Command c=parse(block);pending.delete(0,close+1);
            if(c!=null)commands.accept(c);else output.accept(block);continue;
          }
        }else if(prefix&&!end&&p.length()<8192)return;
        output.accept("[");pending.deleteCharAt(0);
      }
    }
  }
  public static String instruction(Collection<String> animations,Collection<String> expressions){
    return "AVATAR CONTROL (optional):\nUse avatar commands only in the final answer, outside code or quotations. "
      +"Use at most one tag when appropriate: [animation:head_shake, expression:happy]. "
      +"Both fields can be combined, or either may be omitted. Use exact names from the lists below; never invent names. "
      +"The tag controls the avatar and is not spoken.\nAnimations: "+String.join(", ",animations)
      +"\nExpressions: "+String.join(", ",expressions);
  }
}
