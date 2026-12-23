package com.neuralsoul.mockup;

import java.io.FilePermission;
import java.net.InetAddress;
import java.nio.file.Path;
import java.security.Permission;

/** Defense in depth for the separate Java 17 renderer process only.
 * Disallows Java network I/O, command execution and WebKit URLLoader file access.
 * Does not claim to be an OS sandbox for native WebKit vulnerabilities. */
@SuppressWarnings("removal")
final class HtmlPreviewGuard extends SecurityManager {
  private final Path scratch;
  HtmlPreviewGuard(Path scratch){this.scratch=scratch.toAbsolutePath().normalize();}
  private static SecurityException denied(){return new SecurityException("HTML preview access denied");}
  @Override public void checkConnect(String host,int port){throw denied();}
  @Override public void checkConnect(String host,int port,Object context){throw denied();}
  @Override public void checkListen(int port){throw denied();}
  @Override public void checkAccept(String host,int port){throw denied();}
  @Override public void checkMulticast(InetAddress address){throw denied();}
  @Override public void checkExec(String cmd){throw denied();}
  @Override public void checkLink(String lib){
    // JavaFX may load its own lazily initialized platform libraries.
    // No Java objects are exposed to the HTML process.
  }
  @Override public void checkRead(String file){if(fromWebLoader())throw denied();}
  @Override public void checkRead(String file,Object context){checkRead(file);}
  @Override public void checkWrite(String file){if(!insideScratch(file))throw denied();}
  @Override public void checkDelete(String file){if(!insideScratch(file))throw denied();}
  @Override public void checkPermission(Permission p){
    String name=p.getName();
    if(p instanceof java.net.SocketPermission)throw denied();
    if(("accessClipboard".equals(name)||"readClipboard".equals(name)||"writeClipboard".equals(name)))throw denied();
    if(p instanceof FilePermission && (p.getActions().contains("execute") ||
        ((p.getActions().contains("write")||p.getActions().contains("delete")) && !insideScratch(name))))throw denied();
    if(p instanceof RuntimePermission && ("setSecurityManager".equals(name)||"createSecurityManager".equals(name)))throw denied();
  }
  @Override public void checkPermission(Permission p,Object context){checkPermission(p);}
  private boolean insideScratch(String file){
    try{return Path.of(file).toAbsolutePath().normalize().startsWith(scratch);}catch(RuntimeException e){return false;}
  }
  private boolean fromWebLoader(){
    for(Class<?> c:getClassContext()) if(c.getName().startsWith("com.sun.webkit.network."))return true;
    return false;
  }
}
