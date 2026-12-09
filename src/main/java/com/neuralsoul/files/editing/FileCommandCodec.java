package com.neuralsoul.files.editing;
import com.neuralsoul.service.http.Json;
import java.util.*;

/** JSON object payload keeps code delimiters and escaped strings intact. */
public final class FileCommandCodec {
  private FileCommandCodec() {}
  public static boolean jsonPayload(String body) { return body.stripLeading().startsWith("{"); }
  /** Returns end of complete tool marker, or -1 while streaming. */
  public static int markerEnd(String input) {
    int colon=input.indexOf(':');
    if(colon>=0&&input.substring(0,colon).replaceAll("\\s+", "").equalsIgnoreCase("[[FILE_TOOL")){
      int start=colon+1;while(start<input.length()&&Character.isWhitespace(input.charAt(start)))start++;
      if(start==input.length())return -1;
      if(input.charAt(start)=='{'){
        int depth=0;boolean string=false,escape=false;
        for(int i=start;i<input.length();i++){char c=input.charAt(i);if(string){if(escape)escape=false;else if(c=='\\')escape=true;else if(c=='"')string=false;continue;}if(c=='"'){string=true;continue;}if(c=='{')depth++;else if(c=='}'&&--depth==0){int end=i+1;while(end<input.length()&&Character.isWhitespace(input.charAt(end)))end++;return input.startsWith("]]",end)?end+2:-1;}}
        return -1;
      }
    }
    int close=input.indexOf("]]",2);return close<0?-1:close+2;
  }
  public record Command(String operation,List<String> args){}
  public static Command decode(String body){Map<String,Object> m=Json.object(Json.read(body));String op=Json.text(m.get("operation")).toLowerCase(Locale.ROOT);return switch(op){
    case "apply_patch" -> new Command(op,List.of(Json.text(m.get("patch"))));
    case "write" -> new Command(op,List.of(Json.text(m.get("path")),Json.text(m.get("content")),"json"));
    case "edit" -> {Object all=m.getOrDefault("replaceAll",false);if(!(all instanceof Boolean))throw new IllegalArgumentException("replaceAll must be boolean");yield new Command(op,List.of(Json.text(m.get("path")),Json.text(m.get("oldString")),Json.text(m.get("newString")),all.toString(),"json"));}
    default -> throw new IllegalArgumentException("Unsupported JSON operation: "+op);
  };}
}
