package com.neuralsoul.files.editing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Plans changes without writing; validates snapshots again before committing. */
public final class EditEngine {
  public record Change(Path path, String before, String after) {}
  public record Plan(List<Change> changes) {
    public Plan { changes = List.copyOf(changes); }
    public String paths() { return String.join("\n", changes.stream().map(c -> c.path().toString()).toList()); }
    public String diff() {
      StringBuilder out = new StringBuilder();
      for (Change c : changes) {
        out.append("--- ").append(c.before == null ? "/dev/null" : c.path).append('\n');
        out.append("+++ ").append(c.after == null ? "/dev/null" : c.path).append('\n');
        List<String> a = lines(c.before), b = lines(c.after);
        int pre = 0, tail = 0;
        while (pre < a.size() && pre < b.size() && a.get(pre).equals(b.get(pre))) pre++;
        while (tail < a.size()-pre && tail < b.size()-pre && a.get(a.size()-1-tail).equals(b.get(b.size()-1-tail))) tail++;
        if (pre == a.size() && pre == b.size()) { out.append("  (no textual changes)\n"); continue; }
        int start = Math.max(0, pre-3);
        int ae = Math.min(a.size(),a.size()-tail+3), be = Math.min(b.size(),b.size()-tail+3);
        out.append("@@ -").append(start+1).append(',').append(ae-start).append(" +").append(start+1).append(',').append(be-start).append(" @@\n");
        for(int i=start;i<pre;i++) out.append(' ').append(a.get(i)).append('\n');
        int n=a.size()-tail-pre,m=b.size()-tail-pre;
        if ((long)n*m <= 1_000_000) {
          int[][] dp=new int[n+1][m+1];
          for(int i=n-1;i>=0;i--) for(int j=m-1;j>=0;j--) dp[i][j]=a.get(pre+i).equals(b.get(pre+j))?1+dp[i+1][j+1]:Math.max(dp[i+1][j],dp[i][j+1]);
          int i=0,j=0;
          while(i<n||j<m) {
            if(i<n&&j<m&&a.get(pre+i).equals(b.get(pre+j))) {out.append(' ').append(a.get(pre+i++)).append('\n');j++;}
            else if(j==m||(i<n&&dp[i+1][j]>=dp[i][j+1])) out.append('-').append(a.get(pre+i++)).append('\n');
            else out.append('+').append(b.get(pre+j++)).append('\n');
          }
        } else { for(int i=pre;i<a.size()-tail;i++)out.append('-').append(a.get(i)).append('\n'); for(int i=pre;i<b.size()-tail;i++)out.append('+').append(b.get(i)).append('\n'); }
        for(int i=a.size()-tail;i<ae;i++)out.append(' ').append(a.get(i)).append('\n');
      }
      return out.toString();
    }
    public synchronized void commit() throws IOException {
      for(Change c:changes) if(!Objects.equals(read(c.path),c.before)) throw new IOException("File changed since preview: "+c.path);
      List<Change> done=new ArrayList<>();
      try { for(Change c:changes) { if(Objects.equals(c.before,c.after))continue; if(!Objects.equals(read(c.path),c.before))throw new IOException("File changed: "+c.path); put(c.path,c.after); done.add(c); } }
      catch(IOException|RuntimeException failure) { Collections.reverse(done); for(Change c:done) try { put(c.path,c.before); } catch(IOException|RuntimeException rollback) { failure.addSuppressed(rollback); } throw failure; }
      for (Change c : done) FileBackupHistory.record(c);
    }
  }
  public static String read(Path p) throws IOException {
    if(!Files.exists(p,LinkOption.NOFOLLOW_LINKS))return null;
    if(Files.isSymbolicLink(p)||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IOException("Not a regular file: "+p);
    return Files.readString(p,StandardCharsets.UTF_8);
  }
  private static void put(Path p,String value)throws IOException {
    if(value==null){Files.delete(p);return;}
    Files.createDirectories(p.getParent()); Path tmp=Files.createTempFile(p.getParent(),".ns-edit-",".tmp");
    try {Files.writeString(tmp,value,StandardCharsets.UTF_8); try {Files.move(tmp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(tmp,p,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(tmp);}
  }
  static List<String> lines(String s){return s==null||s.isEmpty()?List.of():Arrays.asList(s.replace("\r\n","\n").split("\n",-1));}
  public static Plan write(Path p,String value)throws IOException{return new Plan(List.of(new Change(p,read(p),value)));}
  public static Plan edit(Path p,String old,String replacement,boolean all)throws IOException{
    String original=read(p);if(original==null)throw new IOException("File not found: "+p);if(old.isEmpty())throw new IllegalArgumentException("oldString must not be empty");
    String nl=original.contains("\r\n")?"\r\n":"\n"; String s=original.replace("\r\n","\n"),o=old.replace("\r\n","\n"),r=replacement.replace("\r\n","\n");
    int pos=s.indexOf(o);
    if(pos>=0){if(!all&&s.indexOf(o,pos+o.length())>=0)throw new IllegalArgumentException("Ambiguous edit: multiple matches");s=all?s.replace(o,r):s.substring(0,pos)+r+s.substring(pos+o.length());}
    else {List<String> source=new ArrayList<>(lines(s)),needle=lines(o);List<Integer> hits=find(source,needle,0,true);if(hits.isEmpty())throw new IllegalArgumentException("oldString not found");if(!all&&hits.size()!=1)throw new IllegalArgumentException("Ambiguous whitespace match");Collections.reverse(hits);int last=source.size();for(int hit:hits){if(hit+needle.size()>last)throw new IllegalArgumentException("Overlapping matches");last=hit;String actual=source.get(hit), supplied=needle.get(0);String actualIndent=actual.substring(0,actual.length()-actual.stripLeading().length()), suppliedIndent=supplied.substring(0,supplied.length()-supplied.stripLeading().length());List<String> repl=new ArrayList<>();if(!r.isEmpty())for(String line:lines(r))repl.add(line.isBlank()?line:line.startsWith(suppliedIndent)?actualIndent+line.substring(suppliedIndent.length()):line);source.subList(hit,hit+needle.size()).clear();source.addAll(hit,repl);}s=String.join("\n",source);}
    return new Plan(List.of(new Change(p,original,s.replace("\n",nl))));
  }
  static List<Integer> find(List<String> src,List<String> pattern,int from,boolean relaxed){List<Integer> hits=new ArrayList<>();for(int i=from;i+pattern.size()<=src.size();i++){boolean ok=true;for(int j=0;j<pattern.size();j++){String a=src.get(i+j),b=pattern.get(j);if(!(relaxed?a.strip().equals(b.strip()):a.equals(b))){ok=false;break;}}if(ok)hits.add(i);}return hits;}
}
