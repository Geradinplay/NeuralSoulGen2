package com.neuralsoul.avatar;

import java.util.*;
import java.util.function.*;

/** A deliberately small expression language: no reflection or executable Java. */
public final class FormulaAnimation {
  private interface Expr { double eval(Map<String,Double> vars); }
  private record Line(String name, Expr expr) {}
  private final List<Line> lines;
  private final boolean stateful;
  private final long seed = new Random().nextLong();
  private final Map<String,Double> previous = new HashMap<>();
  private final Random rng = new Random(seed);
  private long frame = -1;
  private Map<String,Double> last = Map.of();
  private FormulaAnimation(List<Line> lines, boolean stateful) { this.lines=List.copyOf(lines); this.stateful=stateful; }
  public static FormulaAnimation compile(String text) {
    List<Line> lines=new ArrayList<>(); Set<String> names=new HashSet<>(List.of("t","dt","pi","e"));
    for(String raw:text.split("\\R")) {
      String line=raw.split("#",2)[0].trim(); if(line.isEmpty()) continue;
      String[] parts=line.split("=",2); String name=parts[0].trim();
      if(parts.length!=2 || !name.matches("[A-Za-z_][A-Za-z0-9_]*") || names.contains(name)) throw new IllegalArgumentException("Некорректная или повторная переменная: "+line);
      Parser p=new Parser(parts[1],names); Expr e=p.expression(); p.space(); if(p.pos!=p.s.length()) throw p.error();
      lines.add(new Line(name,e)); names.add(name);
    }
    if(lines.stream().noneMatch(l->l.name.startsWith("Param"))) throw new IllegalArgumentException("Нужна хотя бы одна формула Param...");
    return new FormulaAnimation(lines, text.matches("(?s).*\\b(prev|rand)\\s*\\(.*"));
  }
  public synchronized Map<String,Double> evaluate(double t,double dt) {
    if(!stateful) return evaluateFrame(t,dt);
    long requested=(long)Math.floor(Math.max(0,t)*60+1e-7);
    if(requested<frame){frame=-1;previous.clear();rng.setSeed(seed);}
    while(frame<requested){frame++;last=evaluateFrame(frame/60.0,1.0/60);}
    return last;
  }
  private Map<String,Double> evaluateFrame(double t,double dt) {
    Map<String,Double> vars=new HashMap<>(Map.of("t",t,"dt",dt,"pi",Math.PI,"e",Math.E)); Map<String,Double> out=new LinkedHashMap<>();
    if(stateful){previous.forEach((k,v)->vars.put("@prev:"+k,v));vars.put("@seed",rng.nextDouble());}
    for(Line line:lines) { double v=line.expr.eval(vars); if(!Double.isFinite(v)) throw new IllegalArgumentException("Неконечное значение: "+line.name); vars.put(line.name,v); if(line.name.startsWith("Param")) out.put(line.name,v); }
    if(stateful){previous.clear();for(Line line:lines)previous.put(line.name,vars.get(line.name));}
    return out;
  }
  private static final class Parser {
    final String s; final Set<String> names; int pos;
    Parser(String s,Set<String> names){this.s=s;this.names=names;}
    void space(){while(pos<s.length()&&Character.isWhitespace(s.charAt(pos)))pos++;}
    boolean eat(char c){space();if(pos<s.length()&&s.charAt(pos)==c){pos++;return true;}return false;}
    IllegalArgumentException error(){return new IllegalArgumentException("Ошибка формулы около позиции "+(pos+1)+": "+s);}
    Expr expression(){Expr a=term();while(true){if(eat('+'))a=bin(a,term(),(x,y)->x+y);else if(eat('-'))a=bin(a,term(),(x,y)->x-y);else return a;}}
    Expr term(){Expr a=unary();while(true){if(eat('*'))a=bin(a,unary(),(x,y)->x*y);else if(eat('/'))a=bin(a,unary(),(x,y)->x/y);else return a;}}
    Expr unary(){if(eat('+'))return unary();if(eat('-')){Expr x=unary();return v->-x.eval(v);}Expr a=atom();if(eat('^'))return bin(a,unary(),Math::pow);return a;}
    Expr atom(){space(); if(eat('(')){Expr x=expression();if(!eat(')'))throw error();return x;}if(pos>=s.length())throw error();int start=pos;char c=s.charAt(pos);
      if(Character.isDigit(c)||c=='.'){while(pos<s.length()&&(Character.isDigit(s.charAt(pos))||s.charAt(pos)=='.'))pos++;double x=Double.parseDouble(s.substring(start,pos));return v->x;}
      if(!Character.isLetter(c)&&c!='_')throw error();while(pos<s.length()&&(Character.isLetterOrDigit(s.charAt(pos))||s.charAt(pos)=='_'))pos++;String name=s.substring(start,pos);
      if(!eat('(')){if(!names.contains(name))throw new IllegalArgumentException("Неизвестная переменная: "+name);return v->v.get(name);}
      if(name.equals("prev")){space();int begin=pos;while(pos<s.length()&&(Character.isLetterOrDigit(s.charAt(pos))||s.charAt(pos)=='_'))pos++;String key=s.substring(begin,pos);if(key.isEmpty()||!eat(')'))throw error();return v->v.getOrDefault("@prev:"+key,0.0);}
      if(name.equals("rand")){if(!eat(')'))throw error();final long salt=Objects.hash(s,start);return v->new Random(Double.doubleToLongBits(v.getOrDefault("@seed",0.0))^salt).nextDouble();}
      List<Expr> args=new ArrayList<>();if(!eat(')')){do{args.add(expression());}while(eat(','));if(!eat(')'))throw error();}
      int n=switch(name){case "sin","cos","abs","sqrt","exp","log","floor","ceil"->1;case "min","max","pow","eq","gt","ge"->2;case "clamp","lerp","smoothstep","choose"->3;default->throw new IllegalArgumentException("Неизвестная функция: "+name);};if(args.size()!=n)throw new IllegalArgumentException(name+": ожидается "+n+" аргументов");
      if(name.equals("choose"))return v->args.get(0).eval(v)!=0?args.get(1).eval(v):args.get(2).eval(v);
      return v->{double a=args.get(0).eval(v),b=n>1?args.get(1).eval(v):0,c1=n>2?args.get(2).eval(v):0;return switch(name){case "sin"->Math.sin(a);case "cos"->Math.cos(a);case "abs"->Math.abs(a);case "sqrt"->Math.sqrt(a);case "exp"->Math.exp(a);case "log"->Math.log(a);case "floor"->Math.floor(a);case "ceil"->Math.ceil(a);case "eq"->a==b?1:0;case "gt"->a>b?1:0;case "ge"->a>=b?1:0;case "min"->Math.min(a,b);case "max"->Math.max(a,b);case "pow"->Math.pow(a,b);case "clamp"->Math.max(b,Math.min(c1,a));case "lerp"->a+(b-a)*c1;case "smoothstep"->{double z=Math.max(0,Math.min(1,(c1-a)/(b-a)));yield z*z*(3-2*z);}default->throw error();};};
    }
    Expr bin(Expr a,Expr b,DoubleBinaryOperator op){return v->op.applyAsDouble(a.eval(v),b.eval(v));}
  }
}
