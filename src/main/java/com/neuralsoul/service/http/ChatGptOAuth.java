package com.neuralsoul.service.http;

import com.sun.net.httpserver.HttpServer;
import java.awt.Desktop;
import java.io.IOException;
import java.math.BigInteger;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Public-client OAuth flow for ChatGPT plan usage. Never logs credentials or auth URLs. */
final class ChatGptOAuth {
  private static final String AUTH = "https://auth.openai.com";
  private static final String RESOURCE = "https://api.openai.com/v1";
  private static final String SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct";
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NEVER).build();
  private static final Path DIR = Path.of(System.getProperty("user.home"), ".neuralsoul", "chatgpt-auth");
  private ChatGptOAuth() {}

  record Session(String client, String subject, String access, String refresh, String scope, long expires) {
    boolean validGrant() { return !access.isBlank() && !refresh.isBlank() && !client.isBlank() && !subject.isBlank()
        && Arrays.asList(scope.split("\\s+")).contains("chatgpt.tokens.use.direct"); }
    @Override public String toString() { return "ChatGPT OAuth session (redacted)"; }
  }

  private static String random() { byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes); return b64(bytes); }
  private static String b64(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
  private static byte[] unb64(String value) { return Base64.getUrlDecoder().decode(value); }
  private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
  private static String str(Map<String, Object> map, String key) { return Objects.toString(map.get(key), ""); }
  private static String required(Map<String, Object> map, String key) throws IOException {
    String result = str(map, key); if (result.isBlank()) throw new IOException("OAuth: missing " + key); return result;
  }
  private static long seconds(Map<String, Object> map, String key) throws IOException {
    if (!(map.get(key) instanceof Number n)) throw new IOException("OAuth: missing " + key); return n.longValue();
  }
  private static String form(Map<String, String> values) {
    StringJoiner out = new StringJoiner("&"); values.forEach((k,v) -> out.add(enc(k)+"="+enc(v))); return out.toString();
  }
  static Map<String, String> query(String raw) throws IOException {
    Map<String, String> values = new HashMap<>();
    if (raw == null) return values;
    for (String item : raw.split("&")) {
      String[] pair = item.split("=", 2);
      String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
      String val = pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
      if (values.putIfAbsent(key, val) != null) throw new IOException("OAuth: duplicate callback parameter");
    }
    return values;
  }
  private static Map<String, Object> json(HttpRequest request) throws Exception {
    var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    if (response.statusCode() != 200) throw new IOException("ChatGPT OAuth HTTP " + response.statusCode());
    return Json.object(Json.read(response.body()));
  }
  private static Map<String, Object> token(Map<String, String> values) throws Exception {
    return json(HttpRequest.newBuilder(URI.create(AUTH + "/api/accounts/oauth/token"))
        .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(form(values))).build());
  }
  private static Path path(String id) { return DIR.resolve(UUID.fromString(id).toString()+".json"); }
  /** Restrict files to this OS account. No credential is written into GUI settings. */
  private static void protect(Path path, boolean directory) throws IOException {
    var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
    if (posix != null) { posix.setPermissions(PosixFilePermissions.fromString(directory?"rwx------":"rw-------")); return; }
    var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
    if (acl == null) throw new IOException("Нет защищённого хранилища OAuth");
    var builder = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
        .setPermissions(EnumSet.allOf(AclEntryPermission.class));
    if (directory) builder.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT);
    acl.setAcl(List.of(builder.build()));
  }
  private static void ensureDir() throws IOException {
    Files.createDirectories(DIR); if (Files.isSymbolicLink(DIR)) throw new IOException("Unsafe OAuth storage"); protect(DIR,true);
  }
  private static void write(Path path, String data) throws IOException {
    ensureDir(); Path tmp = Files.createTempFile(DIR,"oauth-",".tmp");
    try { protect(tmp,false); Files.writeString(tmp,data,StandardCharsets.UTF_8);
      Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    } finally { Files.deleteIfExists(tmp); }
  }
  private static synchronized String hostId() throws IOException {
    ensureDir(); Path path = DIR.resolve("host-id");
    if (Files.exists(path)) return "urn:uuid:"+UUID.fromString(Files.readString(path).strip());
    String id = UUID.randomUUID().toString(); write(path,id); return "urn:uuid:"+id;
  }
  static Session load(String id) {
    try {
      Path path=path(id); if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) return null;
      protect(path,false); var m=Json.object(Json.read(Files.readString(path)));
      Session s=new Session(str(m,"client"),str(m,"subject"),str(m,"access"),str(m,"refresh"),str(m,"scope"),seconds(m,"expires"));
      return s.validGrant()?s:null;
    } catch(Exception ex) { return null; }
  }
  static void save(String id, Session s) throws IOException {
    if (!s.validGrant()) throw new IOException("ChatGPT plan permission missing");
    write(path(id),Json.write(Map.of("client",s.client,"subject",s.subject,"access",s.access,"refresh",s.refresh,"scope",s.scope,"expires",s.expires)));
  }
  static void clear(String id) throws IOException { Files.deleteIfExists(path(id)); }
  static Session login(String id, Session previous) throws Exception {
    String state=random(), nonce=random(), verifier=random();
    String challenge=b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    String host=hostId();
    HttpServer server=HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),0);
    String redirect="http://127.0.0.1:"+server.getAddress().getPort()+"/auth/callback";
    CompletableFuture<Map<String,String>> callback=new CompletableFuture<>();
    server.createContext("/auth/callback", exchange -> {
      try {
        if (!"GET".equals(exchange.getRequestMethod()) || !"/auth/callback".equals(exchange.getRequestURI().getPath())) { exchange.sendResponseHeaders(404,-1); return; }
        var params=query(exchange.getRequestURI().getRawQuery());
        if (!state.equals(params.get("state"))) { exchange.sendResponseHeaders(400,-1); return; }
        byte[] reply="Authorization received. Return to NeuralSoul to see the connection result.".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","text/plain; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control","no-store");
        exchange.sendResponseHeaders(200,reply.length); exchange.getResponseBody().write(reply);
        callback.complete(params);
      } catch(Exception ex) { callback.completeExceptionally(new IOException("OAuth callback failed")); }
      finally { exchange.close(); }
    });
    Map<String,String> params=new LinkedHashMap<>();
    params.put("client_id",previous==null?"dynamic_agent_client":previous.client);
    if(previous==null) params.put("agent_name_hint","NeuralSoul");
    params.put("ext_agent_host_id",host); params.put("response_type","code"); params.put("redirect_uri",redirect);
    params.put("scope",SCOPE); params.put("resource",RESOURCE); params.put("state",state); params.put("nonce",nonce);
    params.put("code_challenge_method","S256"); params.put("code_challenge",challenge);
    Map<String,String> result;
    try {
      server.start(); Desktop.getDesktop().browse(URI.create(AUTH+"/api/accounts/authorize?"+form(params)));
      result=callback.get(5,TimeUnit.MINUTES);
    } finally { server.stop(0); }
    if(result.containsKey("error")) throw new IOException("ChatGPT: авторизация отклонена");
    String client=result.getOrDefault("client_id",previous==null?"":previous.client);
    String code=result.getOrDefault("code","");
    if(client.isBlank()||client.equals("dynamic_agent_client")||code.isBlank()||(previous!=null&&!previous.client.equals(client)))
      throw new IOException("OAuth: invalid registration callback");
    var tokens=token(Map.of("grant_type","authorization_code","client_id",client,"code",code,"code_verifier",verifier,"redirect_uri",redirect,"resource",RESOURCE));
    String subject=verifyIdentity(required(tokens,"id_token"),client,nonce);
    if(previous!=null&&!previous.subject.equals(subject)) throw new IOException("OAuth: выбран другой аккаунт");
    return session(tokens,client,subject,null);
  }
  private static Session session(Map<String,Object> m,String client,String subject,Session old) throws IOException {
    if(!"Bearer".equalsIgnoreCase(required(m,"token_type"))) throw new IOException("OAuth: invalid token type");
    String scope=m.containsKey("scope")?str(m,"scope"):old==null?"":old.scope;
    String refresh=m.containsKey("refresh_token")?str(m,"refresh_token"):old==null?"":old.refresh;
    long expires=seconds(m,"expires_in"); if(expires<=0) throw new IOException("OAuth: invalid expiry");
    Session s=new Session(client,subject,required(m,"access_token"),refresh,scope,Instant.now().getEpochSecond()+expires);
    if(!s.validGrant()) throw new IOException("Не разрешено использование лимитов ChatGPT"); return s;
  }
  static Session refresh(Session old) throws Exception {
    return session(token(Map.of("grant_type","refresh_token","client_id",old.client,"refresh_token",old.refresh,"resource",RESOURCE)),old.client,old.subject,old);
  }
  private static String verifyIdentity(String jwt,String client,String nonce) throws Exception {
    String[] parts=jwt.split("\\.",-1); if(parts.length!=3) throw new IOException("Invalid ID token");
    var header=Json.object(Json.read(new String(unb64(parts[0]),StandardCharsets.UTF_8)));
    if(!"RS256".equals(header.get("alg"))) throw new IOException("Unsupported ID token algorithm");
    String kid=required(header,"kid");
    var jwks=json(HttpRequest.newBuilder(URI.create(AUTH+"/.well-known/jwks.json")).timeout(Duration.ofSeconds(20)).GET().build());
    PublicKey key=null;
    if(jwks.get("keys") instanceof List<?> list) for(Object item:list) {
      var k=Json.object(item); if(kid.equals(k.get("kid"))&&"RSA".equals(k.get("kty"))) {
        key=KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(new BigInteger(1,unb64(required(k,"n"))),new BigInteger(1,unb64(required(k,"e"))))); break;
      }
    }
    if(key==null) throw new IOException("Unknown ID token signing key");
    Signature sig=Signature.getInstance("SHA256withRSA"); sig.initVerify(key); sig.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
    if(!sig.verify(unb64(parts[2]))) throw new IOException("Invalid ID token signature");
    var claims=Json.object(Json.read(new String(unb64(parts[1]),StandardCharsets.UTF_8)));
    long now=Instant.now().getEpochSecond(); Object aud=claims.get("aud");
    boolean audience=client.equals(aud)||(aud instanceof List<?> a&&a.contains(client)&&(a.size()==1||client.equals(claims.get("azp"))));
    if(!AUTH.equals(claims.get("iss"))||!audience||!nonce.equals(claims.get("nonce"))||seconds(claims,"exp")<now-5||seconds(claims,"iat")>now+5
       ||(claims.containsKey("nbf")&&seconds(claims,"nbf")>now+5)) throw new IOException("Invalid ID token claims");
    return required(claims,"sub");
  }
  static void revoke(Session s) throws Exception {
    if(s==null)return;
    var config=json(HttpRequest.newBuilder(URI.create(AUTH+"/.well-known/openid-configuration")).timeout(Duration.ofSeconds(15)).GET().build());
    URI endpoint=URI.create(required(config,"revocation_endpoint"));
    if(!"https".equals(endpoint.getScheme())||!"auth.openai.com".equals(endpoint.getHost())||endpoint.getUserInfo()!=null||endpoint.getPort()!=-1) throw new IOException("Invalid revocation endpoint");
    var r=HTTP.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(20)).header("Content-Type","application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString(form(Map.of("token",s.refresh,"token_type_hint","refresh_token","client_id",s.client)))).build(),HttpResponse.BodyHandlers.discarding());
    if(r.statusCode()!=200)throw new IOException("OAuth revocation HTTP "+r.statusCode());
  }
}
