package com.neuralsoul.ui.components;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Region;
import javafx.scene.text.TextFlow;

/** A selectable, baseline-aligned inline object in the existing JavaFX TextFlow. */
final class ChatFormulaView extends Region {
  private record Key(String latex,boolean display,int size,boolean bold,boolean light) {}
  private record Picture(WritableImage image,double width,double height,double baseline) {}
  private static final Map<Key,Optional<Picture>> CACHE = new LinkedHashMap<>(32,.75f,true);
  private static long cachePixels;
  private final String source;
  private final Picture picture;
  private final ImageView image;
  private double scale=1;

  static ChatFormulaView create(ChatMathSyntax.Formula formula,int size,boolean bold,boolean light,
                                boolean thinking,TextFlow host) {
    Key key=new Key(formula.latex(),formula.display(),size,bold,light);
    Optional<Picture> entry=CACHE.get(key);
    if(entry==null) {
      ChatMathRasterizer.Raster raster=ChatMathRasterizer.render(key.latex(),key.display(),key.size(),key.bold(),key.light());
      if(raster==null) entry=Optional.empty();
      else {
        WritableImage result=new WritableImage(raster.width(),raster.height());
        result.getPixelWriter().setPixels(0,0,raster.width(),raster.height(),
            PixelFormat.getIntArgbInstance(),raster.pixels(),0,raster.width());
        entry=Optional.of(new Picture(result,raster.width()/2.0,raster.height()/2.0,raster.baseline()/2.0));
        cachePixels+=(long)raster.width()*raster.height();
      }
      CACHE.put(key,entry);
      while(CACHE.size()>192 || cachePixels>6_000_000L) {
        var it=CACHE.entrySet().iterator();
        var oldest=it.next(); it.remove();
        if(oldest.getValue().isPresent()) {
          var p=oldest.getValue().get();
          cachePixels-=(long)p.image().getWidth()*(long)p.image().getHeight();
        }
      }
    }
    return entry.map(p->new ChatFormulaView(formula.source(),p,thinking,host)).orElse(null);
  }

  private ChatFormulaView(String source,Picture picture,boolean thinking,TextFlow host) {
    this.source=source; this.picture=picture;
    image=new ImageView(picture.image()); image.setPreserveRatio(true); image.setSmooth(true);
    image.setManaged(false); image.setMouseTransparent(true);
    getChildren().add(image);
    if(thinking) setOpacity(.78);
    setAccessibleText(source);
    Tooltip.install(this,new Tooltip(source));
    // Formulas are indivisible inline objects. Scale unusually wide ones to available space.
    host.widthProperty().addListener((obs,old,value)->fit(value.doubleValue()));
    fit(host.getWidth());
  }

  private void fit(double available) {
    double width=available>40?Math.min(picture.width(),available-8):picture.width();
    scale=width/picture.width();
    double height=picture.height()*scale;
    image.setFitWidth(width); image.setFitHeight(height);
    setMinSize(width,height); setPrefSize(width,height); setMaxSize(width,height);
    requestLayout();
  }

  @Override public double getBaselineOffset() { return picture.baseline()*scale; }
  @Override protected void layoutChildren() { image.relocate(0,0); }
  String source() { return source; }
}
