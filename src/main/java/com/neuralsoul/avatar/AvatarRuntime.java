package com.neuralsoul.avatar;

import com.neuralsoul.avatar.animations.generators.VTSIdleGenerator;
import com.neuralsoul.service.audio.LipSyncService;
import com.neuralsoul.avatar.animations.customeAnimations.*;
import java.util.*;
import java.util.concurrent.*;

/** One owner of the animation loop. Legacy animation steps remain at 60 Hz;
 * outgoing frames are capped independently so 30 FPS does not slow motion. */
public final class AvatarRuntime implements AutoCloseable {
  private final AvatarClient client=new AvatarClient();
  private final VTSIdleGenerator idle=new VTSIdleGenerator(client);
  private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"avatar-loop");t.setDaemon(true);return t;});
  private volatile LipSyncService lipSync = new LipSyncService();
  private String previousLipForm, previousLipOpen;
  private static final Set<String> MOUTH_KEYS = Set.of("NSMouthOpen","NSMouthForm","ParamMouthOpen","ParamMouthOpenY","ParamMouthForm","MouthOpen","MouthSmile","VoiceVolume","VoiceFrequency","VoiceVolumePlusMouthOpen","VoiceFrequencyPlusMouthSmile");
  public void setLipSyncService(LipSyncService service) { lipSync = Objects.requireNonNull(service); }
  public void configureLipSync(LipSyncService.Config config) { lipSync.configure(config); }
  public LipSyncService.Frame lipSyncFrame() { return lipSync.latest(); }
  public void testLipSync() { lipSync.test(); }
  public void stopLipSyncTest() { lipSync.stopTest(); }
  public void previewLipSync(double open, double form) { lipSync.preview(open, form); }
  public boolean manualLipSyncPreviewActive() { return lipSync.manualPreviewActive(); }
  private volatile int fps=60;
  private volatile boolean idleEnabled=true;
  private volatile String error="";
  private volatile Map<String,Double> latest=Map.of();
  private final Map<String,Double> blended=new HashMap<>();
  private long lastTick;
  private double accumulator;
  private Map<String,Double> legacy=Map.of();
  private FormulaAnimation formula, baseFormula, overlayFormula;
  private Map<String,String> library=Map.of();
  private volatile Map<String,String> emotions=Map.of();
  public void setEmotions(Map<String,String> entries){emotions=Map.copyOf(entries);}
  public void enqueue(AvatarTags.Command command){
    if(!client.ready()||worker.isShutdown())return;
    try{worker.execute(()->{
      if(!client.ready())return;
      try{applyCommand(command);}catch(RuntimeException ex){error="Ошибка команды аватара: "+ex.getMessage();}
    });}catch(RejectedExecutionException ignored){}
  }
  private synchronized void applyCommand(AvatarTags.Command command){
    String animation=command.animation();
    if(animation!=null&&!library.containsKey(animation))animation=null;
    String stored=command.expression()==null?null:emotions.get(command.expression());
    if(stored!=null){var entry=AvatarLibrary.Emotion.read(stored);
      expression(entry.file(),entry.seconds(),animation==null&&library.containsKey(entry.animation())?entry.animation():"");}
    if(animation!=null&&library.containsKey(animation))playBuiltIn(animation);
  }
  private String baseDefinition;
  private double baseTime, overlayDuration;
  private long overlayStarted;
  private boolean overlayLoop;
  public synchronized void setLibrary(Map<String,String> entries){
    library=Map.copyOf(entries);String definition=library.get("default");
    if(!Objects.equals(baseDefinition,definition)){
      try {baseFormula=definition==null?null:FormulaAnimation.compile(AvatarLibrary.Entry.read(definition).formula());}
      catch(RuntimeException ex){baseFormula=null;error="Ошибка Idle: "+ex.getMessage();}
      baseDefinition=definition;baseTime=0;
    }
  }
  private long started, previousFormulaFrame;
  private double duration=3;
  private boolean loop;
  private String expression;
  private long expressionEnd;
  public AvatarRuntime(){worker.execute(this::tickSafe);}
  public AvatarClient client(){return client;}
  public void setFps(int value){fps=value==30?30:60;}
  public void setIdleEnabled(boolean value){idleEnabled=value;}
  public Map<String,Double> latest(){return latest;}
  public String status(){return error.isEmpty()?client.status():error;}
  public synchronized void connect(String uri){error="";client.connect(uri);}
  public synchronized void disconnect(){stop();client.close();blended.clear();previousLipForm=null;previousLipOpen=null;}
  public synchronized void play(FormulaAnimation animation,double seconds,boolean repeat){
    if(!Double.isFinite(seconds)||seconds<=0)throw new IllegalArgumentException("Длительность должна быть больше 0");
    idle.clearOverlays(); overlayFormula=null; formula=animation;duration=seconds;loop=repeat;started=System.nanoTime();previousFormulaFrame=started;error="";
  }
  public synchronized void playBuiltIn(String name){
    String stored=library.get(name);if(stored==null)throw new IllegalArgumentException("Нет анимации: "+name);
    var entry=AvatarLibrary.Entry.read(stored);var compiled=FormulaAnimation.compile(entry.formula());
    formula=null;idle.clearOverlays();error="";
    if(name.equals("default")){baseFormula=compiled;baseTime=0;overlayFormula=null;return;}
    overlayFormula=compiled;overlayDuration=entry.duration();overlayLoop=entry.loop();overlayStarted=System.nanoTime();
  }
  public synchronized void expression(String file,double seconds,String animation){
    if(expression!=null)client.sendExpression(expression,false);client.sendExpression("drop",true);expression=null;
    if(!file.equals("drop")&&!file.equals("drop.exp3.json")){
      client.sendExpression(file,true);expression=file;expressionEnd=System.nanoTime()+(long)(seconds*1e9);
      if(animation!=null&&!animation.isBlank())playBuiltIn(animation);
    }
  }
  public synchronized void stop(){lipSync.stopTest();formula=null;overlayFormula=null;idle.clearOverlays();if(expression!=null)client.sendExpression(expression,false);expression=null;client.sendExpression("drop",true);}
  private void tickSafe(){
    long began=System.nanoTime();
    try{tick();}catch(RuntimeException e){synchronized(this){formula=null;overlayFormula=null;error="Ошибка анимации: "+e.getMessage();}}
    finally {
      if(!worker.isShutdown()) {
        long period=1_000_000_000L/fps;
        long delay=Math.max(1_000_000L,period-(System.nanoTime()-began));
        try{worker.schedule(this::tickSafe,delay,TimeUnit.NANOSECONDS);}catch(RejectedExecutionException ignored){}
      }
    }
  }
  private synchronized void tick(){
    long now=System.nanoTime();double dt=lastTick==0?0:Math.min(.1,(now-lastTick)/1e9);lastTick=now;
    LipSyncService lip = lipSync;
    LipSyncService.Frame lipFrame;
    boolean manual, testing;
    synchronized(lip) { lipFrame = lip.sample(now); manual = lip.manualPreviewActive(); testing = lip.testActive(now); }
    if(!client.ready()&&formula==null&&overlayFormula==null){accumulator=0;return;}
    if(expression!=null&&now>=expressionEnd){client.sendExpression(expression,false);expression=null;}
    accumulator+=dt;
    while(accumulator>=1.0/60){accumulator-=1.0/60;if(idleEnabled)baseTime+=1.0/60;}
    // An invalid animation formula must not suppress the independent speech channel.
    Map<String,Double> values=new HashMap<>();
    try {
    legacy=idleEnabled&&baseFormula!=null?baseFormula.evaluate(baseTime,1.0/60):Map.of();
    if(formula!=null){double t=(now-started)/1e9;if(!loop&&t>=duration){formula=null;}else {values.putAll(formula.evaluate(loop?t%duration:t,(now-previousFormulaFrame)/1e9));previousFormulaFrame=now;}}
    if(formula==null){values.putAll(legacy);if(overlayFormula!=null){double t=(now-overlayStarted)/1e9;if(!overlayLoop&&t>=overlayDuration)overlayFormula=null;else overlayFormula.evaluate(overlayLoop?t%overlayDuration:t,1.0/fps).forEach((k,v)->values.merge(k,v,Double::sum));}}
    } catch (RuntimeException ex) {
      formula=null; overlayFormula=null; values.clear();
      error="Ошибка анимации: "+ex.getMessage();
    }
    LipSyncService.Config c=lip.config();
    Set<String> mouthKeys=new HashSet<>(MOUTH_KEYS);
    mouthKeys.add(c.openParameter()); mouthKeys.add(c.formParameter());
    if(previousLipOpen!=null)mouthKeys.add(previousLipOpen);
    if(previousLipForm!=null)mouthKeys.add(previousLipForm);
    values.keySet().removeAll(mouthKeys);
    blended.keySet().removeAll(mouthKeys);
    // Previously controlled parameters return to neutral when no longer animated.
    for(String key:blended.keySet())values.putIfAbsent(key,0.0);
    double alpha=1-Math.pow(.7,60.0/fps);
    values.replaceAll((k,v)->blended.getOrDefault(k,0.0)+(v-blended.getOrDefault(k,0.0))*alpha);
    blended.clear();blended.putAll(values);
    // Mouth has its own transport message and is never part of Idle.
    boolean driveOpen=manual || (c.enabled() && (testing || lipFrame.open()>0 || lipFrame.rms()>c.gate()));
    boolean driveForm=(manual || (driveOpen && c.spectral())) && !c.openParameter().equals(c.formParameter());
    Map<String,Double> mouth=new HashMap<>();
    if(previousLipOpen!=null && (!driveOpen || !previousLipOpen.equals(c.openParameter()))) mouth.put(previousLipOpen,0.0);
    if(previousLipForm!=null && (!driveForm || !previousLipForm.equals(c.formParameter()))) mouth.put(previousLipForm,.5);
    if(driveOpen) mouth.put(c.openParameter(),lipFrame.open());
    if(driveForm) mouth.put(c.formParameter(),lipFrame.form());
    latest=Map.copyOf(values);
    // Keep pending neutral reset until transport admits the frame.
    if(client.sendFrame(values,mouth)) {previousLipOpen=driveOpen?c.openParameter():null;previousLipForm=driveForm?c.formParameter():null;}
  }
  @Override public synchronized void close(){stop();worker.shutdownNow();client.close();}
}
