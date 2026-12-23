package com.neuralsoul.memory;

import com.neuralsoul.service.http.Json;
import com.neuralsoul.model.AgentIssue;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public final class QdrantMemoryService implements MemoryService {
  private final String collection;
  private final String bgeCollection;
  private final LocalMemoryService local;
  private final HashingTextVectorizer vectorizer = new HashingTextVectorizer();
  private final HttpClient http = HttpClient.newHttpClient();
  private final BgeM3EmbeddingClient bge;
  private final ExecutorService recallPool = Executors.newFixedThreadPool(2, r -> { Thread t=new Thread(r,"memory-recall"); t.setDaemon(true); return t; });
  private final URI base;
  private volatile boolean semanticEnabled = true;
  /** Last semantic (BGE) save failure, model-readable; consumed by the next context build. */
  private final ThreadLocal<List<AgentIssue>> operationIssues = ThreadLocal.withInitial(ArrayList::new);
  private final Deque<AgentIssue> savedIssues = new ArrayDeque<>();
  private void saveIssue(AgentIssue issue) {
    operationIssues.get().add(issue);
    synchronized(savedIssues) { if(savedIssues.size()>=32) savedIssues.removeFirst(); savedIssues.addLast(issue); }
  }
  @Override public List<AgentIssue> drainOperationIssues() {
    List<AgentIssue> result=List.copyOf(operationIssues.get()); operationIssues.remove(); return result;
  }
  @Override public List<AgentIssue> drainSaveIssues() {
    synchronized(savedIssues) { List<AgentIssue> result=List.copyOf(savedIssues); savedIssues.clear(); return result; }
  }

  public QdrantMemoryService(LocalMemoryService local, String baseUrl) {
    this(local, baseUrl, "neuralsoul_memory", "neuralsoul_memory_bge_m3");
  }

  public QdrantMemoryService(LocalMemoryService local, String baseUrl, String collection, String bgeCollection) {
    this.local=local;
    this.base=URI.create(baseUrl.endsWith("/")?baseUrl:baseUrl+"/");
    this.collection=Objects.requireNonNull(collection, "collection");
    this.bgeCollection=Objects.requireNonNull(bgeCollection, "bgeCollection");
    this.bge=new BgeM3EmbeddingClient("http://127.0.0.1:8081");
  }

  public void setSemanticEnabled(boolean enabled) { this.semanticEnabled = enabled; }
  public boolean isSemanticEnabled() { return semanticEnabled; }
  @Override public boolean semanticSearchEnabled() { return semanticEnabled; }

  public List<MemoryRecord> all(){return local.all();}
  public synchronized void add(String text){
    operationIssues.remove();
    System.out.println("[Memory] ADD requested text=" + abbrev(text, 220));
    local.add(text);
    upsertNewest();
  }
  public synchronized void delete(String id){
    // Qdrant point deletion is a POST action with a PointIdsList selector.
    request("POST","collections/"+collection+"/points/delete?wait=true", Json.write(Map.of("points",List.of(id))));
    // Filter by the original record id, independent of how many chunks were created.
    try {
      request("POST","collections/"+bgeCollection+"/points/delete?wait=true",
          Json.write(Map.of("filter",parentFilter(id,List.of()))));
    } catch(Exception e) { if(!String.valueOf(e).contains("HTTP 404")) throw e; }

    local.delete(id);
  }
  public synchronized void clear(){
    System.out.println("[Memory] CLEAR requested collection=" + collection
        + " bgeCollection=" + bgeCollection + " localRecords=" + local.all().size());
    local.clear();
    synchronized(savedIssues) { savedIssues.clear(); }
    operationIssues.remove();
    request("DELETE","collections/"+collection,null);
    try{request("DELETE","collections/"+bgeCollection,null);}catch(Exception e){
      System.out.println("[Memory/BGE] clear warning: " + e);
    }
    try{ensureCollection();ensureBgeCollection();}catch(Exception e){
      System.out.println("[Memory] recreate-after-clear warning: " + e);
    }
    System.out.println("[Memory] CLEAR completed collection=" + collection
        + " localRecords=" + local.all().size());
  }
  public void save(){local.save();}
  public void importJson(Path p)throws Exception{local.importJson(p);synchronize();}
  public void exportJson(Path p)throws Exception{local.exportJson(p);}
  public void importXlsx(Path p)throws Exception{local.importXlsx(p);synchronize();}
  public void exportXlsx(Path p)throws Exception{local.exportXlsx(p);}
  public CompletableFuture<String> summarize(Instant f,Instant t){return local.summarize(f,t);}
  public synchronized void flushConversation(List<String> m){
    System.out.println("[Memory] FLUSH conversation messages=" + (m == null ? 0 : m.size())
        + " localBefore=" + local.all().size());
    local.flushConversation(m);
    System.out.println("[Memory] FLUSH localAfter=" + local.all().size());
    upsertNewest();
  }

  public synchronized void persistRecovered(MemoryRecord record) throws java.io.IOException {
    local.putRecovered(record);
  }
  public synchronized void indexRecovered(MemoryRecord record) throws Exception {
    local.putRecovered(record);
    ensureCollection();
    upsert(record);
  }

  public synchronized void synchronize() throws Exception {
    ensureCollection();
    if (semanticEnabled) ensureBgeCollection();
    for(MemoryRecord r:local.all()) upsert(r);
  }

  public List<MemoryRecord> search(String query,int limit,double minScore) {
    if(query==null||query.isBlank()||limit<=0)return List.of();
    System.out.println("[Memory] ===== FAST RECALL =====");
    System.out.println("[Memory] Query: "+query+" · limit="+limit+" · minScore="+minScore);
    List<ScoredMemory> hits=searchCollection(collection, floats(vectorizer.vectorize(query)), limit, "FAST",operationIssues.get());
    List<MemoryRecord> result=hits.stream()
        .filter(h -> h.score>=minScore)
        .limit(limit)
        .map(ScoredMemory::record)
        .toList();
    System.out.println("[Memory] fast accepted="+result.size()+"/"+hits.size());
    System.out.println("[Memory] ===== /FAST RECALL =====");
    return result;
  }

  @Override
  public List<MemoryRecord> searchDeep(String query,int limit,double minScore) {
    if(query==null||query.isBlank()||limit<=0)return List.of();
    System.out.println("[Memory] ===== DEEP PARALLEL RECALL =====");
    System.out.println("[Memory] Query: "+query+" · limit="+limit+" · minScore="+minScore);
    long started=System.nanoTime();

    Queue<AgentIssue> issues = new ConcurrentLinkedQueue<>();
    CompletableFuture<List<ScoredMemory>> fast=CompletableFuture.supplyAsync(
        () -> searchCollection(collection, floats(vectorizer.vectorize(query)), limit, "FAST",issues), recallPool);
    CompletableFuture<List<ScoredMemory>> semantic = semanticEnabled
        ? CompletableFuture.supplyAsync(() -> {
      try { return searchCollection(bgeCollection, floats(bge.embed(query)), limit, "BGE",issues); }
      catch(Exception e){ System.out.println("[Memory/BGE] recall failed: "+e); issues.add(AgentIssue.from("Memory Search","BGE-M3",e)); return List.of(); }
        }, recallPool)
        : CompletableFuture.completedFuture(List.of());

    List<ScoredMemory> fastHits=fast.join();
    List<ScoredMemory> bgeHits=semantic.join();
    operationIssues.get().addAll(issues);
    Map<String,ScoredMemory> merged=new LinkedHashMap<>();
    // BGE is semantic evidence; fast hash keeps the existing threshold behavior.
    for(ScoredMemory hit:bgeHits) merged.merge(hit.record.id(),hit,(a,b)->a.score>=b.score?a:b);
    for(ScoredMemory hit:fastHits) if(hit.score>=minScore) merged.merge(hit.record.id(),hit,(a,b)->a.score>=b.score?a:b);
    List<ScoredMemory> ranked=new ArrayList<>(merged.values());
    ranked.sort(Comparator.comparingDouble(ScoredMemory::score).reversed());
    List<MemoryRecord> result=ranked.stream().limit(limit).map(ScoredMemory::record).toList();
    long ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
    System.out.println("[Memory] merged="+result.size()+" fast="+fastHits.size()+" bge="+bgeHits.size()+" in "+ms+" ms");
    System.out.println("[Memory] ===== /DEEP PARALLEL RECALL =====");
    return result;
  }

  private List<ScoredMemory> searchCollection(String collection,List<Double> vector,int limit,String source,Collection<AgentIssue> issues){
    try{
      Map<String,Object> payload=new LinkedHashMap<>();
      payload.put("vector",vector); payload.put("limit",limit); payload.put("with_payload",true);
      String raw=request("POST","collections/"+collection+"/points/search",Json.write(payload));
      Object result=Json.object(Json.read(raw)).get("result");
      if(!(result instanceof List<?> list))return List.of();
      List<ScoredMemory> hits=new ArrayList<>(); int n=0;
      for(Object o:list){
        Map<String,Object> hit=Json.object(o), pl=Json.object(hit.get("payload"));
        double score=hit.get("score") instanceof Number number?number.doubleValue():0.0;
        try{
          MemoryRecord r=new MemoryRecord(Objects.toString(pl.get("id"),""),Instant.parse(Objects.toString(pl.get("createdAt"))),Objects.toString(pl.get("type"),"memory"),Objects.toString(pl.get("text"),""));
          hits.add(new ScoredMemory(r,score,source));
          System.out.println("[Memory/"+source+"] #"+(++n)+" score="+score+" text="+abbrev(r.text(),180));
        }catch(Exception e){System.out.println("[Memory/"+source+"] bad payload: "+e);}
      }
      return hits;
    }catch(Exception e){System.out.println("[Memory/"+source+"] search failed: "+e);issues.add(AgentIssue.from("Memory Search","Qdrant "+source,e));return List.of();}
  }

  private record ScoredMemory(MemoryRecord record,double score,String source) {}

  private String abbrev(String text,int max){
    if(text==null)return "";
    String one=text.replace('\n',' ').replace('\r',' ');
    return one.length()<=max?one:one.substring(0,max)+"…";
  }

  private void upsertNewest(){
    try{
      ensureCollection();
      List<MemoryRecord> a=local.all();
      if(!a.isEmpty()) {
        MemoryRecord newest = a.get(0);
        System.out.println("[Memory] upsertNewest id=" + newest.id()
            + " type=" + newest.type() + " text=" + abbrev(newest.text(), 260));
        upsert(newest);
      } else {
        System.out.println("[Memory] upsertNewest skipped: local memory is empty");
      }
    }
    catch(CancellationException e){throw e;}
    catch(Exception e){System.out.println("[Memory] Qdrant upsert failed: "+e);saveIssue(AgentIssue.from("Memory Save","Qdrant",e).withMessage("Локальная запись сохранена; индекс не обновлён."));}
  }
  private void ensureBgeCollection() throws Exception {
    HttpResponse<String> get=send("GET","collections/"+bgeCollection,null);
    if(get.statusCode()==200)return;
    Map<String,Object> vectors=Map.of("size",BgeM3EmbeddingClient.DIMENSIONS,"distance","Cosine");
    HttpResponse<String> put=send("PUT","collections/"+bgeCollection,Json.write(Map.of("vectors",vectors)));
    if(put.statusCode()<200||put.statusCode()>=300) throw new IllegalStateException("BGE Qdrant collection: HTTP "+put.statusCode()+" "+put.body());
  }

  private void ensureCollection() throws Exception {
    HttpResponse<String> get=send("GET","collections/"+collection,null);
    if(get.statusCode()==200)return;
    Map<String,Object> vectors=Map.of("size",HashingTextVectorizer.DIMENSIONS,"distance","Cosine");
    HttpResponse<String> put=send("PUT","collections/"+collection,Json.write(Map.of("vectors",vectors)));
    if(put.statusCode()<200||put.statusCode()>=300)
      throw new IllegalStateException("Qdrant collection: HTTP "+put.statusCode()+" "+put.body());
  }
  private void upsert(MemoryRecord r)throws Exception{
    Map<String,Object> point=new LinkedHashMap<>();
    point.put("id",r.id());
    point.put("vector",floats(vectorizer.vectorize(r.text())));
    point.put("payload",Map.of("id",r.id(),"createdAt",r.createdAt().toString(),"type",r.type(),"text",r.text()));
    String body=Json.write(Map.of("points",List.of(point)));
    request("PUT","collections/"+collection+"/points?wait=true",body);
    if (!semanticEnabled) return;
    List<AgentIssue> splits=new ArrayList<>();
    String model="BGE-M3";
    try {
      ensureBgeCollection();
      List<float[]> vectors=new ArrayList<>();
      embedParts(r.text(),vectors,splits,0);
      List<Map<String,Object>> points=new ArrayList<>();
      List<String> ids=new ArrayList<>();
      for(int i=0;i<vectors.size();i++){
        String id=vectors.size()==1?r.id():chunkId(r.id(),i+1);
        ids.add(id);
        points.add(Map.of("id",id,"vector",floats(vectors.get(i)),"payload",point.get("payload")));
      }
      model="Qdrant BGE";
      // Write all new points before removing outdated chunks; a failed embedding never erases the previous index.
      request("PUT","collections/"+bgeCollection+"/points?wait=true",Json.write(Map.of("points",points)));
      request("POST","collections/"+bgeCollection+"/points/delete?wait=true",
          Json.write(Map.of("filter",parentFilter(r.id(),ids))));
      if(!splits.isEmpty()) saveIssue(splits.get(0).recovered("Сохранено автоматически: "+vectors.size()+" частей. Повтор не требуется."));
    } catch(Exception e) {
      if(e instanceof CancellationException) throw e;
      if(e instanceof InterruptedException) { Thread.currentThread().interrupt(); throw e; }
      System.out.println("[Memory/BGE] upsert failed, fast index kept: "+e);
      if(!splits.isEmpty() && !model.equals("BGE-M3")) saveIssue(splits.get(0));
      saveIssue(AgentIssue.from("Memory Save",model,e).withMessage("Локальная запись и FAST сохранены; семантический индекс не полностью обновлён."));
    }
  }

  static String chunkId(String parent,int part) {
    return UUID.nameUUIDFromBytes((parent+"#p"+part).getBytes(StandardCharsets.UTF_8)).toString();
  }
  static Map<String,Object> parentFilter(String id,List<String> keep) {
    Map<String,Object> filter=new LinkedHashMap<>();
    filter.put("must",List.of(Map.of("key","id","match",Map.of("value",id))));
    if(!keep.isEmpty()) filter.put("must_not",List.of(Map.of("has_id",keep)));
    return filter;
  }
  private void embedParts(String text,List<float[]> vectors,List<AgentIssue> splits,int depth) throws Exception {
    if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
    try { vectors.add(bge.embed(text)); }
    catch(Exception e) {
      AgentIssue issue=AgentIssue.from("Memory Save","BGE-M3",e);
      if(!"TOKEN_LIMIT".equals(issue.type()) || depth>=20 || text.codePointCount(0,text.length())<2 || vectors.size()>=1024) throw e;
      if(splits.isEmpty()) splits.add(issue);
      int midpoint=text.offsetByCodePoints(0,text.codePointCount(0,text.length())/2);
      int boundary=Math.max(text.lastIndexOf(' ',midpoint),text.lastIndexOf('\n',midpoint));
      int cut=boundary>midpoint/2 ? boundary+1 : midpoint;
      if(cut>0 && cut<text.length() && Character.isHighSurrogate(text.charAt(cut-1))) cut--;
      if(cut<=0 || cut>=text.length()) throw e;
      embedParts(text.substring(0,cut),vectors,splits,depth+1);
      embedParts(text.substring(cut),vectors,splits,depth+1);
    }
  }

  /** Splits text into parts of ~1200 chars at line/space boundaries for BGE embedding. */
  static List<String> splitForEmbedding(String text){
    List<String> parts=new ArrayList<>();
    int max=1200;
    int from=0;
    while(from<text.length()){
      int end=Math.min(from+max,text.length());
      if(end<text.length()){
        int cut=Math.max(text.lastIndexOf('\n',end),text.lastIndexOf(' ',end));
        if(cut>from+200) end=cut+1;
      }
      String part=text.substring(from,end).strip();
      if(!part.isBlank()) parts.add(part);
      from=end;
    }
    if(parts.isEmpty()) parts.add(text.strip());
    return parts;
  }

  private List<Double> floats(float[] v){List<Double>x=new ArrayList<>(v.length);for(float f:v)x.add((double)f);return x;}
  private String request(String method,String path,String body){
    try{
      HttpResponse<String> r=send(method,path,body);
      if(r.statusCode()<200||r.statusCode()>=300)
        throw new IllegalStateException("Qdrant HTTP "+r.statusCode()+": "+r.body());
      return r.body();
    }catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.util.concurrent.CancellationException("Qdrant interrupted");}
    catch(Exception e){throw new IllegalStateException(e);}
  }
  private HttpResponse<String> send(String method,String path,String body)throws Exception{
    HttpRequest.Builder b=HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(30)).header("Content-Type","application/json");
    b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body,StandardCharsets.UTF_8));
    return http.send(b.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }
}
