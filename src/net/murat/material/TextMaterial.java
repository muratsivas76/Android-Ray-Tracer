package net.murat.material;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;
import net.murat.tool.LatinTool;
import net.murat.util.ColorUtil;

/**
 * Text only material. There is no width or height to tune: the text image is sized from the text
 * itself and is then centered on the billboard area without stretching or clipping.
 *
 * <p>textSize = 0 fits the text into billboardWidth x billboardHeight automatically. A positive
 * textSize is the height of one text line in object space units. The character '|' in the text
 * starts a new line (it survives the ar::: and lt::: conversions unchanged).
 *
 * <p>The text is projected along the object Z axis, so it also shows on the back of a closed shape.
 * isReflectedText = false keeps it on the front half (object z >= 0) only.
 *
 * <p>billboardWidth and billboardHeight are optional (default 1.0) and can be left out of a scene.
 */
public class TextMaterial implements Material {
  public static final int ALIGN_LEFT = 0;
  public static final int ALIGN_CENTER = 1;
  public static final int ALIGN_RIGHT = 2;

  private static final float BASE_TEXT_PIXELS = 160f; // sharpness of the text image
  private static final int MAX_TEXTURE_SIDE = 2048;
  private static final int DEFAULT_FOREGROUND = 0xFFFFFFFF;
  private static final int DEFAULT_GRADIENT = 0xFFFFD700;
  private static final int DEFAULT_OUTLINE = 0xFF000000;
  private static final double BACK_EPSILON = 1e-6; // keeps flat shapes at z = 0 visible

  private String text;
  private String fontName = "default";
  private int fontStyle = Typeface.BOLD;
  private double textSize = 0.0;
  private int foregroundColor = DEFAULT_FOREGROUND;
  private int backgroundColor = 0x00000000;
  private boolean useGradient = false;
  private int gradientColor = DEFAULT_GRADIENT;
  private double gradientAngle = 0.0; // 0 = left to right, 90 = top to bottom
  private int outlineColor = DEFAULT_OUTLINE;
  private double outlineWidth = 0.0; // fraction of the text size, 0 = no outline
  private double lineSpacing = 1.0;
  private int align = ALIGN_CENTER;
  private double offsetX = 0.0; // fraction of billboardWidth, positive moves right
  private double offsetY = 0.0; // fraction of billboardHeight, positive moves up
  private double billboardWidth = 1.0;
  private double billboardHeight = 1.0;
  private boolean isTriangleEtc = false;
  private boolean isReflectedText = true; // false = no text on the back side

  private Matrix4 objectInverseTransform = new Matrix4();
  private double transparency = 1.0;

  // Cached text image, rebuilt only after a setting changes
  private volatile boolean dirty = true;
  private int[] texturePixels;
  private int texWidth;
  private int texHeight;
  private double linePixels; // height of one text line in the image

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  // ============================================================
  // CONSTRUCTORS
  // ============================================================

  public TextMaterial(String text) {
    this.text = prepare(text);
  }

  public TextMaterial(
      String text,
      String fontName,
      int fontStyle,
      double textSize,
      int foregroundColor,
      int backgroundColor,
      boolean useGradient,
      int gradientColor) {
    this(text);
    setFontName(fontName);
    setFontStyle(fontStyle);
    setTextSize(textSize);
    this.foregroundColor = foregroundColor;
    this.backgroundColor = backgroundColor;
    this.useGradient = useGradient;
    this.gradientColor = gradientColor;
  }

  // Handles [u+XXXX], ar::: and lt::: the same way the scene parser does
  private static String prepare(String value) {
    return LatinTool.adjustedText(value);
  }

  // ============================================================
  // TEXT IMAGE
  // ============================================================

  private synchronized void rebuild() {
    if (!dirty) {
      return;
    }
    texturePixels = null;

    String content = text.replace('|', '\n');
    if (content.trim().length() > 0) {
      String[] lines = content.split("\n");

      Paint paint = new Paint();
      paint.setAntiAlias(true);
      paint.setSubpixelText(true);
      paint.setTypeface(Typeface.create(OurFontFactory.getFont(fontName), fontStyle));

      // Shrink very long texts so the image stays within the size limit
      float pixels = BASE_TEXT_PIXELS;
      int width = 0;
      int height = 0;
      float padding = 0f;
      float lineHeight = 0f;
      float[] widths = new float[lines.length];
      float widest = 0f;
      Paint.FontMetrics metrics = null;

      for (int attempt = 0; attempt < 2; attempt++) {
        paint.setTextSize(pixels);
        metrics = paint.getFontMetrics();
        widest = 0f;
        for (int i = 0; i < lines.length; i++) {
          widths[i] = paint.measureText(lines[i]);
          widest = Math.max(widest, widths[i]);
        }
        // Room for italic overhang and for the outline
        padding = (float) (pixels * (0.12 + outlineWidth));
        lineHeight = (float) ((metrics.descent - metrics.ascent) * lineSpacing);
        width = (int) Math.ceil(widest + 2f * padding);
        height =
            (int)
                Math.ceil(
                    metrics.bottom - metrics.top + (lines.length - 1) * lineHeight + 2f * padding);

        int largest = Math.max(width, height);
        if (largest <= MAX_TEXTURE_SIDE) {
          break;
        }
        pixels *= (float) (MAX_TEXTURE_SIDE - 2) / largest;
      }

      width = Math.max(1, Math.min(MAX_TEXTURE_SIDE, width));
      height = Math.max(1, Math.min(MAX_TEXTURE_SIDE, height));

      Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(bitmap);

      float firstBaseline = padding - metrics.top;

      // Outline first, so the fill is drawn over it
      if (outlineWidth > 0.0) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth((float) (2.0 * outlineWidth * pixels));
        paint.setColor(outlineColor);
        drawLines(canvas, paint, lines, widths, widest, padding, firstBaseline, lineHeight);
      }

      paint.setStyle(Paint.Style.FILL);
      paint.setColor(foregroundColor);
      if (useGradient) {
        double angle = Math.toRadians(gradientAngle);
        float dx = (float) Math.cos(angle);
        float dy = (float) Math.sin(angle);
        float half = (Math.abs(dx) * width + Math.abs(dy) * height) / 2f;
        paint.setShader(
            new LinearGradient(
                width / 2f - dx * half,
                height / 2f - dy * half,
                width / 2f + dx * half,
                height / 2f + dy * half,
                foregroundColor,
                gradientColor,
                Shader.TileMode.CLAMP));
      }
      drawLines(canvas, paint, lines, widths, widest, padding, firstBaseline, lineHeight);

      int[] pixelsArray = new int[width * height];
      bitmap.getPixels(pixelsArray, 0, width, 0, 0, width, height);
      bitmap.recycle();

      texWidth = width;
      texHeight = height;
      linePixels = metrics.descent - metrics.ascent;
      texturePixels = pixelsArray;
    }
    dirty = false;
  }

  private void drawLines(
      Canvas canvas,
      Paint paint,
      String[] lines,
      float[] widths,
      float widest,
      float padding,
      float firstBaseline,
      float lineHeight) {
    for (int i = 0; i < lines.length; i++) {
      float x = padding;
      if (align == ALIGN_CENTER) {
        x += (widest - widths[i]) / 2f;
      } else if (align == ALIGN_RIGHT) {
        x += widest - widths[i];
      }
      canvas.drawText(lines[i], x, firstBaseline + i * lineHeight, paint);
    }
  }

  // ============================================================
  // MATERIAL INTERFACE
  // ============================================================

  @Override
  public void setObjectTransform(Matrix4 inverseTransform) {
    if (inverseTransform != null) {
      this.objectInverseTransform = inverseTransform;
    } else {
      this.objectInverseTransform = new Matrix4();
    }
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    if (dirty) {
      rebuild();
    }

    int argb = backgroundColor;
    if (texturePixels != null) {
      argb = over(sample(point), backgroundColor);
    }

    int alpha = (argb >>> 24) & 0xFF;

    LightProperties.getLightProperties(light, point, tempLightProps);
    int lightColor = tempLightProps.color;
    double factor = tempLightProps.intensity;
    if (!(light instanceof MuratAmbientLight)) {
      factor *= Math.max(0.0, normal.dot(tempLightProps.direction));
    }

    int r = (int) (((argb >> 16) & 0xFF) * factor * ((lightColor >> 16) & 0xFF) / 255.0);
    int g = (int) (((argb >> 8) & 0xFF) * factor * ((lightColor >> 8) & 0xFF) / 255.0);
    int b = (int) ((argb & 0xFF) * factor * (lightColor & 0xFF) / 255.0);

    r = Math.max(0, Math.min(255, r));
    g = Math.max(0, Math.min(255, g));
    b = Math.max(0, Math.min(255, b));

    this.transparency = 1.0 - (alpha / 255.0);

    return (alpha << 24) | (r << 16) | (g << 8) | b;
  }

  /** Bilinear sample of the text image at a world point, transparent outside the text box. */
  private int sample(Point3 point) {
    objectInverseTransform.transformPoint(point, tempLocalPoint);

    // Back side of the object. Triangles are flat and use the XZ plane, so they are skipped
    if (!isReflectedText && !isTriangleEtc && tempLocalPoint.z < -BACK_EPSILON) {
      return 0x00000000;
    }

    double x;
    double y;
    if (isTriangleEtc) {
      x = tempLocalPoint.x;
      y = tempLocalPoint.z;
    } else {
      x = tempLocalPoint.x;
      y = tempLocalPoint.y;
    }
    x -= offsetX * billboardWidth;
    y -= offsetY * billboardHeight;

    // Size of one image pixel in object units; the same in both directions, so no stretching
    double unit =
        textSize > 0.0
            ? textSize / linePixels
            : Math.min(billboardWidth / texWidth, billboardHeight / texHeight);

    double tx = x / unit + texWidth / 2.0 - 0.5;
    // A triangle's v axis points along +z, a billboard's image grows downwards along -y
    double ty = (isTriangleEtc ? y : -y) / unit + texHeight / 2.0 - 0.5;

    if (tx <= -1.0 || ty <= -1.0 || tx >= texWidth || ty >= texHeight) {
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

    int r =
        (int)
            ((((c00 >> 16) & 0xFF) * w00
                        + ((c10 >> 16) & 0xFF) * w10
                        + ((c01 >> 16) & 0xFF) * w01
                        + ((c11 >> 16) & 0xFF) * w11)
                    / alpha
                + 0.5);
    int g =
        (int)
            ((((c00 >> 8) & 0xFF) * w00
                        + ((c10 >> 8) & 0xFF) * w10
                        + ((c01 >> 8) & 0xFF) * w01
                        + ((c11 >> 8) & 0xFF) * w11)
                    / alpha
                + 0.5);
    int b =
        (int)
            (((c00 & 0xFF) * w00 + (c10 & 0xFF) * w10 + (c01 & 0xFF) * w01 + (c11 & 0xFF) * w11)
                    / alpha
                + 0.5);

    return ((int) (alpha + 0.5) << 24) | (r << 16) | (g << 8) | b;
  }

  private int texel(int x, int y) {
    if (x < 0 || y < 0 || x >= texWidth || y >= texHeight) {
      return 0x00000000;
    }
    return texturePixels[y * texWidth + x];
  }

  /** Standard "source over" compositing of two ARGB colors. */
  private static int over(int top, int bottom) {
    int topAlpha = top >>> 24;
    if (topAlpha == 255) {
      return top;
    }
    if (topAlpha == 0) {
      return bottom;
    }
    double a = topAlpha / 255.0;
    double rest = (bottom >>> 24) / 255.0 * (1.0 - a);
    double alpha = a + rest;
    int r = (int) ((((top >> 16) & 0xFF) * a + ((bottom >> 16) & 0xFF) * rest) / alpha + 0.5);
    int g = (int) ((((top >> 8) & 0xFF) * a + ((bottom >> 8) & 0xFF) * rest) / alpha + 0.5);
    int b = (int) (((top & 0xFF) * a + (bottom & 0xFF) * rest) / alpha + 0.5);
    return ((int) (alpha * 255.0 + 0.5) << 24) | (r << 16) | (g << 8) | b;
  }

  @Override
  public double getReflectivity() {
    return 0.0;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.0;
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  // ============================================================
  // GETTERS & SETTERS
  // ============================================================

  public String getText() {
    return text;
  }

  public void setText(String text) {
    this.text = prepare(text);
    this.dirty = true;
  }

  public String getFontName() {
    return fontName;
  }

  public void setFontName(String fontName) {
    this.fontName =
        (fontName == null || fontName.trim().length() == 0) ? "default" : fontName.trim();
    this.dirty = true;
  }

  public int getFontStyle() {
    return fontStyle;
  }

  /** 0 = normal, 1 = bold, 2 = italic, 3 = bold italic. */
  public void setFontStyle(int fontStyle) {
    this.fontStyle = fontStyle & 3;
    this.dirty = true;
  }

  public double getTextSize() {
    return textSize;
  }

  public void setTextSize(double textSize) {
    this.textSize = Math.max(0.0, textSize);
  }

  public int getForegroundColor() {
    return foregroundColor;
  }

  public void setForegroundColor(int foregroundColor) {
    this.foregroundColor = foregroundColor;
    this.dirty = true;
  }

  public int getBackgroundColor() {
    return backgroundColor;
  }

  public void setBackgroundColor(int backgroundColor) {
    this.backgroundColor = backgroundColor;
  }

  public boolean isUseGradient() {
    return useGradient;
  }

  public int getGradientColor() {
    return gradientColor;
  }

  public double getGradientAngle() {
    return gradientAngle;
  }

  public void setGradient(boolean useGradient, int gradientColor) {
    this.useGradient = useGradient;
    this.gradientColor = gradientColor;
    this.dirty = true;
  }

  public void setGradientAngle(double gradientAngle) {
    this.gradientAngle = gradientAngle;
    this.dirty = true;
  }

  public int getOutlineColor() {
    return outlineColor;
  }

  public double getOutlineWidth() {
    return outlineWidth;
  }

  public void setOutline(int outlineColor, double outlineWidth) {
    this.outlineColor = outlineColor;
    this.outlineWidth = Math.max(0.0, Math.min(0.25, outlineWidth));
    this.dirty = true;
  }

  public double getLineSpacing() {
    return lineSpacing;
  }

  public void setLineSpacing(double lineSpacing) {
    this.lineSpacing = lineSpacing > 0.0 ? lineSpacing : 1.0;
    this.dirty = true;
  }

  public int getAlign() {
    return align;
  }

  public void setAlign(int align) {
    this.align = (align >= ALIGN_LEFT && align <= ALIGN_RIGHT) ? align : ALIGN_CENTER;
    this.dirty = true;
  }

  public double getOffsetX() {
    return offsetX;
  }

  public double getOffsetY() {
    return offsetY;
  }

  public void setOffset(double offsetX, double offsetY) {
    this.offsetX = offsetX;
    this.offsetY = offsetY;
  }

  public double getBillboardWidth() {
    return billboardWidth;
  }

  public void setBillboardWidth(double billboardWidth) {
    this.billboardWidth = billboardWidth > 0.0 ? billboardWidth : 1.0;
  }

  public double getBillboardHeight() {
    return billboardHeight;
  }

  public void setBillboardHeight(double billboardHeight) {
    this.billboardHeight = billboardHeight > 0.0 ? billboardHeight : 1.0;
  }

  public boolean isReflectedText() {
    return isReflectedText;
  }

  public void setReflectedText(boolean reflectedText) {
    this.isReflectedText = reflectedText;
  }

  public void setTriangleEtc(boolean triangleEtc) {
    this.isTriangleEtc = triangleEtc;
  }

  // ============================================================
  // TO STRING
  // ============================================================

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("TextMaterial text {\n");
    sb.append("        text = ").append(text.replace('\n', '|')).append(";\n");
    sb.append("        fontName = ").append(fontName).append(";\n");
    sb.append("        fontStyle = ").append(fontStyle).append(";\n");
    sb.append("        textSize = ").append(textSize).append(";\n");
    sb.append("        foregroundColor = ")
        .append(ColorUtil.toColorString(foregroundColor))
        .append(";\n");
    sb.append("        backgroundColor = ")
        .append(ColorUtil.toColorString(backgroundColor))
        .append(";\n");
    sb.append("        useGradient = ").append(useGradient).append(";\n");
    sb.append("        gradientColor = ")
        .append(ColorUtil.toColorString(gradientColor))
        .append(";\n");
    sb.append("        gradientAngle = ").append(gradientAngle).append(";\n");
    sb.append("        outlineColor = ")
        .append(ColorUtil.toColorString(outlineColor))
        .append(";\n");
    sb.append("        outlineWidth = ").append(outlineWidth).append(";\n");
    sb.append("        lineSpacing = ").append(lineSpacing).append(";\n");
    sb.append("        align = ").append(align).append(";\n");
    sb.append("        offsetX = ").append(offsetX).append(";\n");
    sb.append("        offsetY = ").append(offsetY).append(";\n");
    sb.append("        isReflectedText = ").append(isReflectedText).append(";\n");
    // Optional values are written only when changed from the default
    if (billboardWidth != 1.0) {
      sb.append("        billboardWidth = ").append(billboardWidth).append(";\n");
    }
    if (billboardHeight != 1.0) {
      sb.append("        billboardHeight = ").append(billboardHeight).append(";\n");
    }
    sb.append("    }");
    return sb.toString();
  }
}
