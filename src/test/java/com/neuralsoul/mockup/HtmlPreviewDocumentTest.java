package com.neuralsoul.mockup;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class HtmlPreviewDocumentTest {
  @Test void retainsOpaqueScriptEnabledSandboxAndRestrictiveCsp() {
    String html="<style>.panel{display:grid}</style><button onclick=\"this.textContent='Done'\">Run</button>";
    String document=HtmlPreviewDocument.build(html,false);
    assertTrue(document.contains("sandbox=\"allow-scripts\""));
    assertFalse(document.contains("allow-same-origin"));
    assertTrue(document.contains("default-src 'none'"));
    assertTrue(document.contains("script-src 'unsafe-inline'"));
    assertTrue(document.contains("style-src 'unsafe-inline'"));
    assertTrue(document.contains("connect-src 'none'"));
    assertTrue(document.contains("form-action 'none'"));
    assertTrue(document.contains("object-src 'none'"));
    assertTrue(document.contains("frame-src 'none'"));
    assertTrue(document.contains("&lt;style&gt;.panel{display:grid}&lt;/style&gt;"));
    assertTrue(document.contains("onclick=&quot;this.textContent='Done'&quot;"));
  }

  @Test void escapesSuppliedHtmlSoItCannotChangeTheOuterDocument() {
    String html="\"><iframe sandbox='allow-same-origin'></iframe><script>run()</script>";
    String document=HtmlPreviewDocument.build(html,true);
    assertTrue(document.contains("&quot;&gt;&lt;iframe sandbox='allow-same-origin'&gt;"));
    assertFalse(document.contains("<iframe sandbox='allow-same-origin'>"));
    assertTrue(document.contains("--ns-bg:#f8f6ff"));
  }

  @Test void preservesHtmlSizeLimit() {
    assertDoesNotThrow(()->HtmlPreviewDocument.build("x".repeat(MockupProtocol.MAX_CHARS),false));
    assertThrows(IllegalArgumentException.class,
        ()->HtmlPreviewDocument.build("x".repeat(MockupProtocol.MAX_CHARS+1),false));
  }
}
