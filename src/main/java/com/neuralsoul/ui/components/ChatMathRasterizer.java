package com.neuralsoul.ui.components;

import org.scilab.forge.jlatexmath.TeXConstants;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local, bounded TeX-to-pixels conversion. Model text must not load files or define macros. */
final class ChatMathRasterizer {
  record Raster(int width,int height,int baseline,int[] pixels) {}
  private static final Pattern COMMAND = Pattern.compile("\\\\([A-Za-z]+|[^A-Za-z])");
  private static final Pattern ENV = Pattern.compile("\\\\(?:begin|end)\\s*\\{([^{}]+)\\}");
  private static final Pattern ARRAY_FORMAT = Pattern.compile("\\\\begin\\s*\\{array\\}\\s*\\{([lcr|]{1,32})\\}");
  private static final Set<String> ENVIRONMENTS = Set.of("matrix","pmatrix","bmatrix","Bmatrix","vmatrix","Vmatrix",
      "smallmatrix","array","aligned","align","align*","gathered","gather","gather*","cases","split","multline","multline*","eqnarray","eqnarray*");
  // Whitelist math-only builtins; in particular exclude includegraphics, macro definitions,
  // external references, user-controlled dimensions, scaling and custom environment definitions.
  private static final Set<String> SAFE = Set.copyOf(java.util.Arrays.asList((
      "frac dfrac tfrac cfrac sqrt binom dbinom tbinom text textnormal textbf textit textrm textsf texttt " +
      "mathrm mathit mathbf mathsf mathtt mathcal mathbb mathfrak mathnormal boldsymbol bm operatorname " +
      "left right middle big Big bigg Bigg bigl bigr Bigl Bigr biggl biggr Biggl Biggr " +
      "overline underline widehat widetilde hat bar vec dot ddot dddot tilde acute grave breve check mathring " +
      "overbrace underbrace overset underset stackrel boxed phantom hphantom vphantom " +
      "sum prod coprod int iint iiint oint lim limsup liminf min max sup inf det gcd log ln exp sin cos tan cot sec csc " +
      "sinh cosh tanh coth arcsin arccos arctan arg ker dim hom deg Pr mod bmod pmod pod " +
      "alpha beta gamma delta epsilon varepsilon zeta eta theta vartheta iota kappa lambda mu nu xi pi varpi rho varrho " +
      "sigma varsigma tau upsilon phi varphi chi psi omega Gamma Delta Theta Lambda Xi Pi Sigma Upsilon Phi Psi Omega " +
      "infty partial nabla ell hbar imath jmath Re Im wp aleph emptyset varnothing forall exists nexists neg lnot " +
      "times cdot div pm mp ast star circ bullet oplus ominus otimes oslash odot cap cup setminus land lor wedge vee " +
      "le leq leqslant ge geq geqslant ne neq approx sim simeq equiv cong propto ll gg prec succ preceq succeq " +
      "in notin ni subset superset supset subseteq supseteq subsetneq supsetneq parallel perp mid nmid models vdash dashv " +
      "to gets mapsto rightarrow leftarrow leftrightarrow Rightarrow Leftarrow Leftrightarrow longrightarrow longleftarrow " +
      "longleftrightarrow Longrightarrow Longleftarrow Longleftrightarrow uparrow downarrow updownarrow Uparrow Downarrow " +
      "nearrow searrow swarrow nwarrow hookrightarrow hookleftarrow overrightarrow overleftarrow xrightarrow xleftarrow " +
      "ldots cdots vdots ddots dots dotsb dotsc dotsm dotsi dotso langle rangle lbrace rbrace lceil rceil lfloor rfloor " +
      "vert Vert langle rangle backslash prime degree angle triangle square Diamond therefore because " +
      "quad qquad enspace thinspace medspace thickspace negthinspace limits nolimits displaystyle textstyle scriptstyle scriptscriptstyle " +
      "begin end hline not mathop mathrel mathbin mathord mathopen mathclose mathpunct mathinner"
      ).split(" ")));

  static boolean allowed(String latex) {
    if(latex==null || latex.isBlank() || latex.length()>4096) return false;
    int depth=0;
    for(int i=0;i<latex.length();i++) {
      char c=latex.charAt(i);
      if(c=='\\') { i++; continue; }
      if(c=='{' && ++depth>32) return false;
      if(c=='}' && --depth<0) return false;
      if(c=='%' || c==0) return false; // no TeX comments / hidden syntax
    }
    if(depth!=0) return false;
    Matcher m=COMMAND.matcher(latex);
    int count=0;
    while(m.find()) {
      if(++count>512) return false;
      String cmd=m.group(1);
      if(cmd.length()==1 && "\\{}[]|,;:! %#$&_".contains(cmd)) continue;
      if(!SAFE.contains(cmd)) return false;
    }
    Matcher e=ENV.matcher(latex);
    int environments=0;
    while(e.find()) {
      if(++environments>32 || !ENVIRONMENTS.contains(e.group(1))) return false;
      if(e.group(1).equals("array") && e.group().startsWith("\\begin")) {
        Matcher format=ARRAY_FORMAT.matcher(latex);
        format.region(e.start(),latex.length());
        if(!format.lookingAt()) return false;
      }
    }
    return true;
  }

  /** Render at twice the logical JavaFX size for crisp high-DPI text. */
  static synchronized Raster render(String latex,boolean display,int size,boolean bold,boolean light) {
    if(!allowed(latex)) return null;
    try {
      Color color=light?new Color(0x20283a):new Color(0xf4f4f4);
      TeXFormula formula=new TeXFormula(latex);
      TeXIcon icon=formula.createTeXIcon(display?TeXConstants.STYLE_DISPLAY:TeXConstants.STYLE_TEXT,
          Math.max(11,Math.min(30,size))*2f, bold?TeXFormula.BOLD:TeXFormula.SERIF,color);
      icon.setInsets(new Insets(2,2,2,2),true);
      icon.setForeground(color);
      int w=icon.getIconWidth(),h=icon.getIconHeight();
      if(w<1 || h<1 || w>4096 || h>2048 || (long)w*h>1_500_000) return null;
      BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
      Graphics2D graphics=image.createGraphics();
      try { icon.paintIcon(null,graphics,0,0); } finally { graphics.dispose(); }
      return new Raster(w,h,Math.max(0,h-icon.getIconDepth()),image.getRGB(0,0,w,h,null,0,w));
    } catch(RuntimeException | LinkageError | StackOverflowError malformed) {
      return null; // incomplete, unsupported or malformed formulas are shown verbatim
    }
  }
}
