package com.neuralsoul.files.editing;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;

/** OpenCode-style Begin Patch format. All hunks are validated before commit. */
public final class PatchParser {
  public static EditEngine.Plan plan(String patch,Function<String,Path> resolve)throws IOException{
    List<String> rows=Arrays.asList(patch.replace("\r\n","\n").stripTrailing().split("\n",-1));
    if(rows.size()<3||!rows.get(0).equals("*** Begin Patch")||!rows.get(rows.size()-1).equals("*** End Patch"))throw new IllegalArgumentException("Expected *** Begin Patch / *** End Patch");
    List<EditEngine.Change> out=new ArrayList<>(); Set<Path> seen=new HashSet<>(); int i=1,end=rows.size()-1;
    while(i<end){String header=rows.get(i++);String op=List.of("Add","Delete","Update").stream().filter(x->header.startsWith("*** "+x+" File: ")).findFirst().orElseThrow(()->new IllegalArgumentException("Invalid patch header: "+header));Path p=resolve.apply(header.substring(("*** "+op+" File: ").length()).trim());if(!seen.add(p))throw new IllegalArgumentException("Repeated file: "+p);String before=EditEngine.read(p);
      if(op.equals("Delete")){if(before==null)throw new IOException("Missing file: "+p);out.add(new EditEngine.Change(p,before,null));continue;}
      if(op.equals("Add")){if(before!=null)throw new IOException("File exists: "+p);StringBuilder content=new StringBuilder();while(i<end&&!rows.get(i).startsWith("*** ")){String l=rows.get(i++);if(!l.startsWith("+"))throw new IllegalArgumentException("Add lines must start with +");content.append(l.substring(1)).append('\n');}out.add(new EditEngine.Change(p,null,content.toString()));continue;}
      if(before==null)throw new IOException("Missing file: "+p);Path dest=p;if(i<end&&rows.get(i).startsWith("*** Move to: ")){dest=resolve.apply(rows.get(i++).substring(13).trim());if(!seen.add(dest)||EditEngine.read(dest)!=null)throw new IOException("Move destination exists or repeated: "+dest);}
      String nl=before.contains("\r\n")?"\r\n":"\n";List<String> src=new ArrayList<>(EditEngine.lines(before));int cursor=0;boolean had=false;
      while(i<end&&!rows.get(i).startsWith("*** ")){String h=rows.get(i++);if(!h.equals("@@")&&!h.startsWith("@@ "))throw new IllegalArgumentException("Expected @@ hunk: "+h);had=true;if(h.length()>2){List<Integer> anchors=EditEngine.find(src,List.of(h.substring(3)),cursor,false);if(anchors.isEmpty())anchors=EditEngine.find(src,List.of(h.substring(3)),cursor,true);if(anchors.size()!=1)throw new IllegalArgumentException("Missing or ambiguous hunk anchor: "+h);cursor=anchors.get(0);}
        List<String> old=new ArrayList<>(),next=new ArrayList<>();while(i<end&&!rows.get(i).startsWith("@@")&&!rows.get(i).startsWith("*** ")){String l=rows.get(i++);if(l.isEmpty()||" +-".indexOf(l.charAt(0))<0)throw new IllegalArgumentException("Invalid hunk line: "+l);if(l.charAt(0)!='+')old.add(l.substring(1));if(l.charAt(0)!='-')next.add(l.substring(1));}boolean eof=i<end&&rows.get(i).equals("*** End of File");if(eof)i++;if(old.isEmpty())throw new IllegalArgumentException("Hunk requires context or removed lines");List<Integer> matches=EditEngine.find(src,old,cursor,false);if(eof)matches=matches.stream().filter(x->x+old.size()==src.size()||x+old.size()==src.size()-1&&src.get(src.size()-1).isEmpty()).toList();if(matches.size()!=1)throw new IllegalArgumentException("Missing or ambiguous hunk in "+p);int at=matches.get(0);src.subList(at,at+old.size()).clear();src.addAll(at,next);cursor=at+next.size();}
      if(!had&&dest.equals(p))throw new IllegalArgumentException("Empty update: "+p);String after=String.join(nl,src);if(dest.equals(p))out.add(new EditEngine.Change(p,before,after));else{out.add(new EditEngine.Change(dest,null,after));out.add(new EditEngine.Change(p,before,null));}
    }if(out.isEmpty())throw new IllegalArgumentException("Empty patch");return new EditEngine.Plan(out);
  }
}
