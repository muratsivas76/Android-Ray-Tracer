package net.murat.material;

import android.graphics.Bitmap;
import net.murat.light.Light;
import net.murat.light.MuratAmbientLight;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;
import net.murat.util.ColorUtil;

/**
 * GlassMaterial glass ball with a painted overlay: text, emoji and an optional image. It works
 * exactly like PureDielectricTextMaterial, only the glass underneath is the stylized GlassMaterial.
 *
 * <p>The text layer is a normal TextMaterial, so every text option works exactly the same way. Get
 * it with getTextLayer() and use its setters. The image lies under the text.
 *
 * <p>The image is loaded by the caller (scene parser) and handed over with setImage(). Its path is
 * kept only so that toString() can write it back to the scene file.
 *
 * <p>imageWidth and imageHeight are in object units. If both are set the image is stretched to
 * them. If only one is set the other follows the aspect ratio. If both are 0, imageSize is used.
 *
 * <p>A backgroundColor with non zero alpha paints the whole surface, as in TextMaterial.
 */
public class GlassTextMaterial extends GlassMaterial {

  private static final double BACK_EPSILON = 1e-6;

  private final TextMaterial textLayer;
  private final Light rawLight = new MuratAmbientLight(0xFFFFFFFF, 1.0);
  private final Point3 tempLocalPoint = new Point3();

  private Matrix4 inverseTransform = new Matrix4();
  private double overlayAmbient = 0.45; // 1.0 = overlay ignores the lights
  private boolean isTriangleEtc = false;

  private String imagePath = "";
  private int[] imagePixels;
  private int imageWidth;
  private int imageHeight;
  private double imageSize = 0.0; // image height in object units, 0 = fit the billboard
  private double imageOffsetX = 0.0; // fraction of billboardWidth, positive moves right
  private double imageOffsetY = 0.0; // fraction of billboardHeight, positive moves up
  private double imageDrawWidth = 0.0; // "imageWidth" in scene files, 0 = automatic
  private double imageDrawHeight = 0.0; // "imageHeight" in scene files, 0 = automatic

  public GlassTextMaterial(String text) {
    super();
    this.textLayer = createTextLayer(text);
  }

  public GlassTextMaterial(
      String text,
      int glassColor,
      int specularColor,
      double ior,
      double transparency,
      double absorptionDistance,
      double shininess,
      double specularStrength) {
    super(
        glassColor,
        specularColor,
        ior,
        transparency,
        absorptionDistance,
        shininess,
        specularStrength);
    this.textLayer = createTextLayer(text);
  }

  private static TextMaterial createTextLayer(String text) {
    TextMaterial layer = new TextMaterial(text == null ? "" : text);
    // Text on the far side would show through the glass mirrored, so it is off by default
    layer.setReflectedText(false);
    return layer;
  }

  /**
   * Returns the unlit overlay color (0xAARRGGBB) at a world point: text over image. Alpha 0 means
   * clear glass.
   */
  public int getOverlayColor(Point3 point, Vector3 normal) {
    int top = textLayer.getColorAt(point, normal, rawLight, point);
    int topAlpha = top >>> 24;
    if (topAlpha == 255 || imagePixels == null) {
      return top;
    }
    int bottom = sampleImage(point);
    double a = topAlpha / 255.0;
    double rest = (bottom >>> 24) / 255.0 * (1.0 - a);
    double alpha = a + rest;
    if (alpha <= 0.0) {
      return 0x00000000;
    }
    int r = (int) ((((top >> 16) & 0xFF) * a + ((bottom >> 16) & 0xFF) * rest) / alpha + 0.5);
    int g = (int) ((((top >> 8) & 0xFF) * a + ((bottom >> 8) & 0xFF) * rest) / alpha + 0.5);
    int b = (int) (((top & 0xFF) * a + (bottom & 0xFF) * rest) / alpha + 0.5);
    return ((int) (alpha * 255.0 + 0.5) << 24) | (r << 16) | (g << 8) | b;
  }

  /** Bilinear sample of the image, projected along the same axis as the text. */
  private int sampleImage(Point3 point) {
    inverseTransform.transformPoint(point, tempLocalPoint);

    if (!textLayer.isReflectedText() && !isTriangleEtc && tempLocalPoint.z < -BACK_EPSILON) {
      return 0x00000000;
    }

    double boxWidth = textLayer.getBillboardWidth();
    double boxHeight = textLayer.getBillboardHeight();
    double x = tempLocalPoint.x - imageOffsetX * boxWidth;
    double y = (isTriangleEtc ? tempLocalPoint.z : tempLocalPoint.y) - imageOffsetY * boxHeight;

    // Object units covered by one image pixel, per axis
    double unit =
        imageSize > 0.0
            ? imageSize / imageHeight
            : Math.min(boxWidth / imageWidth, boxHeight / imageHeight);
    double unitX = unit;
    double unitY = unit;
    if (imageDrawWidth > 0.0) {
      unitX = imageDrawWidth / imageWidth;
      unitY = imageDrawHeight > 0.0 ? imageDrawHeight / imageHeight : unitX;
    } else if (imageDrawHeight > 0.0) {
      unitY = imageDrawHeight / imageHeight;
      unitX = unitY;
    }

    double tx = x / unitX + imageWidth / 2.0 - 0.5;
    double ty = (isTriangleEtc ? y : -y) / unitY + imageHeight / 2.0 - 0.5;

    if (tx <= -1.0 || ty <= -1.0 || tx >= imageWidth || ty >= imageHeight) {
      return 0x00000000;
    }

    int x0 = (int) Math.floor(tx);
    int y0 = (int) Math.floor(ty);
    double fx = tx - x0;
    double fy = ty - y0;

    int c00 = texel(x0, y0);
    int c10 = texel(x0 + 1, y0);
    int c01 = texel(x0, y0 + 1);
    int c11 = texel(x0 + 1, y0 + 1);

    // Colors are weighted by their alpha, so transparent texels do not darken the edges
    double w00 = (1.0 - fx) * (1.0 - fy) * (c00 >>> 24);
    double w10 = fx * (1.0 - fy) * (c10 >>> 24);
    double w01 = (1.0 - fx) * fy * (c01 >>> 24);
    double w11 = fx * fy * (c11 >>> 24);
    double alpha = w00 + w10 + w01 + w11;
    if (alpha <= 0.0) {
      return 0x00000000;
    }

    int color = (int) (alpha + 0.5) << 24;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double sum =
          ((c00 >> shift) & 0xFF) * w00
              + ((c10 >> shift) & 0xFF) * w10
              + ((c01 >> shift) & 0xFF) * w01
              + ((c11 >> shift) & 0xFF) * w11;
      color |= (int) (sum / alpha + 0.5) << shift;
    }
    return color;
  }

  private int texel(int x, int y) {
    if (x < 0 || y < 0 || x >= imageWidth || y >= imageHeight) {
      return 0x00000000;
    }
    return imagePixels[y * imageWidth + x];
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = tm != null ? tm : new Matrix4();
    textLayer.setObjectTransform(tm);
  }

  // ===== SETTERS/GETTERS =====

  public TextMaterial getTextLayer() {
    return textLayer;
  }

  /** Keeps the path for toString() and copies the pixels. The bitmap is not recycled here. */
  public void setImage(String imagePath, Bitmap bitmap) {
    this.imagePath = imagePath == null ? "" : imagePath;
    this.imagePixels = null;
    if (bitmap == null) {
      return;
    }
    this.imageWidth = bitmap.getWidth();
    this.imageHeight = bitmap.getHeight();
    int[] pixels = new int[imageWidth * imageHeight];
    bitmap.getPixels(pixels, 0, imageWidth, 0, 0, imageWidth, imageHeight);
    this.imagePixels = pixels;
  }

  public String getImagePath() {
    return imagePath;
  }

  public double getImageSize() {
    return imageSize;
  }

  public void setImageSize(double imageSize) {
    this.imageSize = Math.max(0.0, imageSize);
  }

  /** Drawn image width in object units, the "imageWidth" scene parameter. */
  public double getImageWidth() {
    return imageDrawWidth;
  }

  public void setImageWidth(double width) {
    this.imageDrawWidth = Math.max(0.0, width);
  }

  /** Drawn image height in object units, the "imageHeight" scene parameter. */
  public double getImageHeight() {
    return imageDrawHeight;
  }

  public void setImageHeight(double height) {
    this.imageDrawHeight = Math.max(0.0, height);
  }

  public double getImageOffsetX() {
    return imageOffsetX;
  }

  public double getImageOffsetY() {
    return imageOffsetY;
  }

  public void setImageOffset(double imageOffsetX, double imageOffsetY) {
    this.imageOffsetX = imageOffsetX;
    this.imageOffsetY = imageOffsetY;
  }

  public double getOverlayAmbient() {
    return overlayAmbient;
  }

  public void setOverlayAmbient(double overlayAmbient) {
    this.overlayAmbient = Math.max(0.0, Math.min(1.0, overlayAmbient));
  }

  public void setTriangleEtc(boolean triangleEtc) {
    this.isTriangleEtc = triangleEtc;
    textLayer.setTriangleEtc(triangleEtc);
  }

  @Override
  public String toString() {
    TextMaterial t = textLayer;
    StringBuilder sb = new StringBuilder();
    sb.append("GlassTextMaterial gtm {\n");
    line(sb, "glassColor", ColorUtil.toColorString(getGlassColor()));
    line(sb, "specularColor", ColorUtil.toColorString(getSpecularColor()));
    line(sb, "ior", String.valueOf(getIndexOfRefraction()));
    line(sb, "transparency", String.valueOf(getTransparency()));
    line(sb, "absorptionDistance", String.valueOf(getAbsorptionDistance()));
    line(sb, "shininess", String.valueOf(getShininess()));
    line(sb, "specularStrength", String.valueOf(getSpecularStrength()));
    line(sb, "upperHemisphereColor", String.valueOf(isUpperHemisphereColor()));
    line(sb, "trappedLightLevel", String.valueOf(getTrappedLightLevel()));
    appendArtParameters(sb);
    line(sb, "text", t.getText().replace('\n', '|'));
    line(sb, "fontName", t.getFontName());
    line(sb, "fontStyle", String.valueOf(t.getFontStyle()));
    line(sb, "textSize", String.valueOf(t.getTextSize()));
    line(sb, "foregroundColor", ColorUtil.toColorString(t.getForegroundColor()));
    line(sb, "backgroundColor", ColorUtil.toColorString(t.getBackgroundColor()));
    line(sb, "useGradient", String.valueOf(t.isUseGradient()));
    line(sb, "gradientColor", ColorUtil.toColorString(t.getGradientColor()));
    line(sb, "gradientAngle", String.valueOf(t.getGradientAngle()));
    line(sb, "outlineColor", ColorUtil.toColorString(t.getOutlineColor()));
    line(sb, "outlineWidth", String.valueOf(t.getOutlineWidth()));
    line(sb, "lineSpacing", String.valueOf(t.getLineSpacing()));
    line(sb, "align", String.valueOf(t.getAlign()));
    line(sb, "offsetX", String.valueOf(t.getOffsetX()));
    line(sb, "offsetY", String.valueOf(t.getOffsetY()));
    line(sb, "isReflectedText", String.valueOf(t.isReflectedText()));
    line(sb, "billboardWidth", String.valueOf(t.getBillboardWidth()));
    line(sb, "billboardHeight", String.valueOf(t.getBillboardHeight()));
    line(sb, "overlayAmbient", String.valueOf(overlayAmbient));
    if (imagePath.length() > 0) {
      line(sb, "imagePath", imagePath);
      line(sb, "imageSize", String.valueOf(imageSize));
      line(sb, "imageOffsetX", String.valueOf(imageOffsetX));
      line(sb, "imageOffsetY", String.valueOf(imageOffsetY));
      line(sb, "imageWidth", String.valueOf(imageDrawWidth));
      line(sb, "imageHeight", String.valueOf(imageDrawHeight));
    }
    sb.append("    }");
    return sb.toString();
  }

  private static void line(StringBuilder sb, String name, String value) {
    sb.append("        ").append(name).append(" = ").append(value).append(";\n");
  }
}
