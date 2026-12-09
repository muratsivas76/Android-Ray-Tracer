package net.murat.material;

import android.graphics.Bitmap;
import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;
import net.murat.util.ColorUtil;

/**
 * TransparentEmojiMaterial - Textured emoji over a procedural checkerboard background. Android
 * adaptation: Uses Bitmap + int[] for fast, GC-free sampling.
 *
 * <p>Two optional switches bring the emoji quality close to {@link TransparentPNGMaterial}. Both
 * default to false, so old scenes render exactly as before:
 *
 * <ul>
 *   <li>smoothSampling = true: bilinear filtering with premultiplied alpha weights and a
 *       continuous alpha blend with the checkerboard (no hard 200 / 5 alpha thresholds), so the
 *       edges are not jagged.
 *   <li>shadedLighting = true: every non-ambient light is scaled by N.L, like TransparentPNGMaterial
 *       does. Without it each light adds its full intensity, which over-exposes pale emoji (for
 *       example [u+1f95b]) to flat white.
 * </ul>
 */
public class TransparentEmojiMaterial implements Material {
  private final Bitmap image;
  private final int[] imagePixels;
  private final int imgWidth;
  private final int imgHeight;

  private double transparency;
  private final int checkerColor1Packed;
  private final int checkerColor2Packed;
  private final double checkerSize;
  private final double uOffset;
  private final double vOffset;
  private final double uScale;
  private final double vScale;
  private final boolean isRepeatTexture;
  private final boolean isMessy;

  private Matrix4 objectInverseTransform;
  private double billboardWidth = 1.0;
  private double billboardHeight = 1.0;

  /** When true: bilinear filtering and soft alpha edges. Default false keeps the old look. */
  private boolean smoothSampling = false;

  /** When true: non-ambient lights are scaled by N.L. Default false keeps the old look. */
  private boolean shadedLighting = false;

  private final int checker1R, checker1G, checker1B, checker1A;
  private final int checker2R, checker2G, checker2B, checker2A;

  private static final int OPAQUE_THRESHOLD = 200;
  private static final int CHECKER_SUPERSAMPLE = 4;
  private static final double CHECKER_AA_FOOTPRINT_COEFF = 0.02;

  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLightDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  // Results of the last smooth sample (avoids allocating objects per pixel).
  private double smoothAlpha = 0.0;
  private int smoothRGB = 0;

  private String imagePath = "textures/turkeyFlag.png";

  public TransparentEmojiMaterial(
      Bitmap image,
      int checkerColor1,
      int checkerColor2,
      double checkerSize,
      double uOffset,
      double vOffset,
      double uScale,
      double vScale,
      boolean isRepeatTexture,
      boolean isMessy) {

    this.image = image;
    if (image != null) {
      this.imgWidth = image.getWidth();
      this.imgHeight = image.getHeight();
      this.imagePixels = new int[imgWidth * imgHeight];
      image.getPixels(this.imagePixels, 0, imgWidth, 0, 0, imgWidth, imgHeight);
    } else {
      this.imgWidth = 0;
      this.imgHeight = 0;
      this.imagePixels = null;
    }

    this.checkerColor1Packed = checkerColor1;
    this.checkerColor2Packed = checkerColor2;
    this.checkerSize = Math.max(0.01, checkerSize);
    this.uOffset = uOffset;
    this.vOffset = vOffset;
    this.uScale = Math.max(0.01, uScale);
    this.vScale = Math.max(0.01, vScale);
    this.isRepeatTexture = isRepeatTexture;
    this.isMessy = isMessy;
    this.objectInverseTransform = new Matrix4();

    this.checker1R = (checkerColor1 >> 16) & 0xFF;
    this.checker1G = (checkerColor1 >> 8) & 0xFF;
    this.checker1B = checkerColor1 & 0xFF;
    this.checker1A = (checkerColor1 >> 24) & 0xFF;

    this.checker2R = (checkerColor2 >> 16) & 0xFF;
    this.checker2G = (checkerColor2 >> 8) & 0xFF;
    this.checker2B = checkerColor2 & 0xFF;
    this.checker2A = (checkerColor2 >> 24) & 0xFF;
  }

  public TransparentEmojiMaterial(Bitmap image, double checkerSize, double uScale, double vScale) {
    this(image, 0xFFC8C8C8, 0xFF969696, checkerSize, 0.0, 0.0, uScale, vScale, false, false);
  }

  public TransparentEmojiMaterial(Bitmap image, double uScale, double vScale) {
    this(image, 0.1, uScale, vScale);
  }

  public TransparentEmojiMaterial(Bitmap image) {
    this(image, 0.1, 1.0, 1.0);
  }

  public TransparentEmojiMaterial() {
    this(null, 0.1, 1.0, 1.0);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
  }

  private int getBackgroundCheckerboardColor(double u, double v) {
    int ix = (int) Math.floor(u / checkerSize);
    int iy = (int) Math.floor(v / checkerSize);
    return ((ix + iy) % 2 == 0) ? checkerColor1Packed : checkerColor2Packed;
  }

  private double getCheckerCoverage(double u, double v, double footprint) {
    double half = footprint * 0.5;
    double u0 = u - half;
    double u1 = u + half;
    double v0 = v - half;
    double v1 = v + half;

    int color1Count = 0;
    int total = CHECKER_SUPERSAMPLE * CHECKER_SUPERSAMPLE;

    for (int i = 0; i < CHECKER_SUPERSAMPLE; i++) {
      for (int j = 0; j < CHECKER_SUPERSAMPLE; j++) {
        double su = u0 + (u1 - u0) * (i + 0.5) / CHECKER_SUPERSAMPLE;
        double sv = v0 + (v1 - v0) * (j + 0.5) / CHECKER_SUPERSAMPLE;
        int ix = (int) Math.floor(su / checkerSize);
        int iy = (int) Math.floor(sv / checkerSize);
        if ((ix + iy) % 2 == 0) color1Count++;
      }
    }

    return color1Count / (double) total;
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    objectInverseTransform.transformPoint(point, tempLocalPoint);

    double u_bg = (tempLocalPoint.x / billboardWidth) + 0.5;
    double v_bg = (tempLocalPoint.y / billboardHeight) + 0.5;
    v_bg = 1.0 - v_bg;

    double footprint = checkerSize * CHECKER_AA_FOOTPRINT_COEFF;
    double coverage = getCheckerCoverage(u_bg, v_bg, footprint);

    int bgR = (int) (checker1R * coverage + checker2R * (1.0 - coverage));
    int bgG = (int) (checker1G * coverage + checker2G * (1.0 - coverage));
    int bgB = (int) (checker1B * coverage + checker2B * (1.0 - coverage));
    int bgA = isMessy ? (int) (checker1A * coverage + checker2A * (1.0 - coverage)) : 255;

    int baseR = bgR;
    int baseG = bgG;
    int baseB = bgB;
    int outA = bgA;

    if (imagePixels != null) {
      double scaledU = u_bg / uScale + uOffset;
      double scaledV = v_bg / vScale + vOffset;

      double finalU, finalV;
      boolean withinTexture = true;
      if (isRepeatTexture) {
        finalU = scaledU - Math.floor(scaledU);
        finalV = scaledV - Math.floor(scaledV);
      } else {
        if (scaledU < 0.0 || scaledU > 1.0 || scaledV < 0.0 || scaledV > 1.0) {
          withinTexture = false;
          finalU = 0.0;
          finalV = 0.0;
        } else {
          finalU = scaledU;
          finalV = scaledV;
        }
      }

      if (withinTexture) {
        if (smoothSampling) {
          // Bilinear sample, then a continuous blend with the checkerboard (no alpha thresholds)
          sampleSmooth(finalU, finalV);
          if (smoothAlpha > 0.0) {
            double alphaS = Math.min(1.0, smoothAlpha / 255.0);
            double invAlphaS = 1.0 - alphaS;
            int imgRs = (smoothRGB >> 16) & 0xFF;
            int imgGs = (smoothRGB >> 8) & 0xFF;
            int imgBs = smoothRGB & 0xFF;

            baseR = clamp((int) Math.round(imgRs * alphaS + bgR * invAlphaS));
            baseG = clamp((int) Math.round(imgGs * alphaS + bgG * invAlphaS));
            baseB = clamp((int) Math.round(imgBs * alphaS + bgB * invAlphaS));

            double bgAs = bgA / 255.0;
            outA = clamp((int) Math.round((alphaS + bgAs * invAlphaS) * 255.0));
          }
        } else {
          int x = (int) (finalU * (imgWidth - 1));
          int y = (int) (finalV * (imgHeight - 1));

          x = Math.max(0, Math.min(imgWidth - 1, x));
          y = Math.max(0, Math.min(imgHeight - 1, y));

          // Fast array lookup
          int argb = imagePixels[y * imgWidth + x];
          int alpha = (argb >> 24) & 0xFF;

          if (alpha >= OPAQUE_THRESHOLD) {
            baseR = (argb >> 16) & 0xFF;
            baseG = (argb >> 8) & 0xFF;
            baseB = argb & 0xFF;
            outA = bgA;
          } else if (alpha <= 5) {
            baseR = bgR;
            baseG = bgG;
            baseB = bgB;
            outA = bgA;
          } else {
            int imgR = (argb >> 16) & 0xFF;
            int imgG = (argb >> 8) & 0xFF;
            int imgB = argb & 0xFF;

            float alphaF = alpha / 255f;
            float invAlpha = 1.0f - alphaF;

            baseR = (int) (imgR * alphaF + bgR * invAlpha);
            baseG = (int) (imgG * alphaF + bgG * invAlpha);
            baseB = (int) (imgB * alphaF + bgB * invAlpha);

            float bgAf = bgA / 255f;
            outA = clamp((int) ((alphaF + bgAf * invAlpha) * 255f));
          }
        }
      }
    }

    transparency = 1.0 - (outA / 255.0);

    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // Same lighting formula as TransparentPNGMaterial when shadedLighting is on
    double factor = intensity;
    if (shadedLighting && !(light instanceof MuratAmbientLight)) {
      factor *= Math.max(0.0, normal.dot(tempLightDir));
    }

    int r = (int) (baseR * factor * lightR / 255.0);
    int g = (int) (baseG * factor * lightG / 255.0);
    int b = (int) (baseB * factor * lightB / 255.0);

    r = clamp(r);
    g = clamp(g);
    b = clamp(b);

    return (outA << 24) | (r << 16) | (g << 8) | b;
  }

  /**
   * Bilinear sample at normalized texture coordinates (0..1). Colors are weighted by alpha
   * (premultiplied) so transparent pixels do not bleed their hidden color into the edges. The
   * result is stored in smoothAlpha (0..255) and smoothRGB (non-premultiplied 0xRRGGBB).
   */
  private void sampleSmooth(double u, double v) {
    double fx = u * imgWidth - 0.5;
    double fy = v * imgHeight - 0.5;

    int x0 = (int) Math.floor(fx);
    int y0 = (int) Math.floor(fy);
    double tx = fx - x0;
    double ty = fy - y0;
    int x1 = x0 + 1;
    int y1 = y0 + 1;

    if (isRepeatTexture) {
      x0 = wrap(x0, imgWidth);
      x1 = wrap(x1, imgWidth);
      y0 = wrap(y0, imgHeight);
      y1 = wrap(y1, imgHeight);
    } else {
      x0 = Math.max(0, Math.min(imgWidth - 1, x0));
      x1 = Math.max(0, Math.min(imgWidth - 1, x1));
      y0 = Math.max(0, Math.min(imgHeight - 1, y0));
      y1 = Math.max(0, Math.min(imgHeight - 1, y1));
    }

    int p00 = imagePixels[y0 * imgWidth + x0];
    int p10 = imagePixels[y0 * imgWidth + x1];
    int p01 = imagePixels[y1 * imgWidth + x0];
    int p11 = imagePixels[y1 * imgWidth + x1];

    double w00 = (1.0 - tx) * (1.0 - ty);
    double w10 = tx * (1.0 - ty);
    double w01 = (1.0 - tx) * ty;
    double w11 = tx * ty;

    double a00 = ((p00 >> 24) & 0xFF) * w00;
    double a10 = ((p10 >> 24) & 0xFF) * w10;
    double a01 = ((p01 >> 24) & 0xFF) * w01;
    double a11 = ((p11 >> 24) & 0xFF) * w11;

    double a = a00 + a10 + a01 + a11;
    if (a <= 0.0) {
      smoothAlpha = 0.0;
      smoothRGB = 0;
      return;
    }

    double r =
        (((p00 >> 16) & 0xFF) * a00
                + ((p10 >> 16) & 0xFF) * a10
                + ((p01 >> 16) & 0xFF) * a01
                + ((p11 >> 16) & 0xFF) * a11)
            / a;
    double g =
        (((p00 >> 8) & 0xFF) * a00
                + ((p10 >> 8) & 0xFF) * a10
                + ((p01 >> 8) & 0xFF) * a01
                + ((p11 >> 8) & 0xFF) * a11)
            / a;
    double bl =
        ((p00 & 0xFF) * a00 + (p10 & 0xFF) * a10 + (p01 & 0xFF) * a01 + (p11 & 0xFF) * a11) / a;

    smoothAlpha = a;
    smoothRGB =
        (clamp((int) Math.round(r)) << 16)
            | (clamp((int) Math.round(g)) << 8)
            | clamp((int) Math.round(bl));
  }

  private int wrap(int value, int size) {
    int m = value % size;
    return (m < 0) ? m + size : m;
  }

  private int clamp(int value) {
    return Math.max(0, Math.min(255, value));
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

  public double getBillboardWidth() {
    return billboardWidth;
  }

  public void setBillboardWidth(double billboardWidth) {
    this.billboardWidth = billboardWidth;
  }

  public double getBillboardHeight() {
    return billboardHeight;
  }

  public void setBillboardHeight(double billboardHeight) {
    this.billboardHeight = billboardHeight;
  }

  public double getUOffset() {
    return uOffset;
  }

  public double getVOffset() {
    return vOffset;
  }

  public double getUScale() {
    return uScale;
  }

  public double getVScale() {
    return vScale;
  }

  public boolean isItRepeatTexture() {
    return true;
  }

  public boolean isSmoothSampling() {
    return smoothSampling;
  }

  public void setSmoothSampling(boolean smoothSampling) {
    this.smoothSampling = smoothSampling;
  }

  public boolean isShadedLighting() {
    return shadedLighting;
  }

  public void setShadedLighting(boolean shadedLighting) {
    this.shadedLighting = shadedLighting;
  }

  public void setImagePath(String npath) {
    this.imagePath = npath;
  }

  public String getImagePath() {
    return this.imagePath;
  }

  public Bitmap getImage() {
    return image;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("TransparentEmojiMaterial tem {\n");
    sb.append("        imagePath = ").append(getImagePath()).append(";\n");
    sb.append("        checkerColor1 = ")
        .append(ColorUtil.toColorString(checkerColor1Packed))
        .append(";\n");
    sb.append("        checkerColor2 = ")
        .append(ColorUtil.toColorString(checkerColor2Packed))
        .append(";\n");
    sb.append("        checkerSize = ").append(checkerSize).append(";\n");
    sb.append("        uOffset = ").append(uOffset).append(";\n");
    sb.append("        vOffset = ").append(vOffset).append(";\n");
    sb.append("        uScale = ").append(uScale).append(";\n");
    sb.append("        vScale = ").append(vScale).append(";\n");
    sb.append("        isRepeatTexture = ").append(isRepeatTexture).append(";\n");
    sb.append("        isMessy = ").append(isMessy).append(";\n");
    sb.append("        billboardWidth = ").append(billboardWidth).append(";\n");
    sb.append("        billboardHeight = ").append(billboardHeight).append(";\n");
    sb.append("        smoothSampling = ").append(smoothSampling).append(";\n");
    sb.append("        shadedLighting = ").append(shadedLighting).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
