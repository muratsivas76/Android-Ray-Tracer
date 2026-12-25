package net.murat.material;

import android.graphics.Bitmap;
import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;

/**
 * TransparentPNGMaterial - Textures a surface with a transparent PNG image. Android adaptation:
 * Uses Bitmap + int[] for fast, GC-free sampling.
 *
 * <p>Sampling modes:
 *
 * <ul>
 *   <li>smoothSampling = false (default, original behavior): nearest pixel lookup and a hard alpha
 *       cutoff (alpha below 5 is fully transparent, everything else is fully opaque).
 *   <li>smoothSampling = true: bilinear filtering with premultiplied alpha weights (no dark or
 *       white fringes at the edges) and soft edge transparency derived from the pixel alpha.
 *       Recommended for emoji and any anti-aliased PNG.
 * </ul>
 */
public class TransparentPNGMaterial implements Material {
  private Bitmap texture;
  private int[] texturePixels;
  private int texWidth;
  private int texHeight;

  private Matrix4 objectInverseTransform = new Matrix4();
  private double transparency = 1.0;

  private double uOffset = 0.0;
  private double vOffset = 0.0;
  private double uScale = 1.0;
  private double vScale = 1.0;
  private boolean isRepeatTexture = false;
  private double billboardWidth = 1.0;
  private double billboardHeight = 1.0;

  /** When true: bilinear filtering and soft alpha edges. Default false keeps the old look. */
  private boolean smoothSampling = false;

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLightDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  // Results of the last smooth sample (avoids allocating objects per pixel).
  private double smoothAlpha = 0.0;
  private int smoothRGB = 0;

  private String imagePath = "textures/turkeyFlag.png";

  public TransparentPNGMaterial(Bitmap texture) {
    setTexture(texture);
  }

  public TransparentPNGMaterial(
      Bitmap texture,
      double uOffset,
      double vOffset,
      double uScale,
      double vScale,
      boolean isRepeatTexture) {
    setTexture(texture);
    this.uOffset = uOffset;
    this.vOffset = vOffset;
    this.uScale = (uScale > 0.0) ? uScale : 1.0;
    this.vScale = (vScale > 0.0) ? vScale : 1.0;
    this.isRepeatTexture = isRepeatTexture;
  }

  /** Same as the constructor above, with the sampling mode chosen explicitly. */
  public TransparentPNGMaterial(
      Bitmap texture,
      double uOffset,
      double vOffset,
      double uScale,
      double vScale,
      boolean isRepeatTexture,
      boolean smoothSampling) {
    this(texture, uOffset, vOffset, uScale, vScale, isRepeatTexture);
    this.smoothSampling = smoothSampling;
  }

  public TransparentPNGMaterial() {
    this.texture = null;
    this.texturePixels = null;
  }

  public void setTexture(Bitmap texture) {
    this.texture = texture;
    if (texture != null) {
      this.texWidth = texture.getWidth();
      this.texHeight = texture.getHeight();
      this.texturePixels = new int[texWidth * texHeight];
      texture.getPixels(this.texturePixels, 0, texWidth, 0, 0, texWidth, texHeight);
    } else {
      this.texWidth = 0;
      this.texHeight = 0;
      this.texturePixels = null;
    }
  }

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
    if (texturePixels == null) {
      transparency = 1.0;
      return 0x00000000;
    }

    objectInverseTransform.transformPoint(point, tempLocalPoint);

    double u = (tempLocalPoint.x / billboardWidth) + 0.5;
    double v = (tempLocalPoint.y / billboardHeight) + 0.5;
    v = 1.0 - v;

    double scaledU = u / uScale + uOffset;
    double scaledV = v / vScale + vOffset;

    double finalU, finalV;
    if (isRepeatTexture) {
      finalU = scaledU - Math.floor(scaledU);
      finalV = scaledV - Math.floor(scaledV);
    } else {
      if (scaledU < 0.0 || scaledU > 1.0 || scaledV < 0.0 || scaledV > 1.0) {
        transparency = 1.0;
        return 0x00000000;
      }
      finalU = scaledU;
      finalV = scaledV;
    }

    int alpha;
    int baseR;
    int baseG;
    int baseB;
    // Transparency reported for this pixel (0.0 = opaque). Only smooth mode makes it fractional.
    double pixelTransparency = 0.0;

    if (smoothSampling) {
      sampleSmooth(finalU, finalV);
      alpha = (int) Math.round(smoothAlpha);
      baseR = (smoothRGB >> 16) & 0xFF;
      baseG = (smoothRGB >> 8) & 0xFF;
      baseB = smoothRGB & 0xFF;
      if (alpha < 250) {
        pixelTransparency = 1.0 - (alpha / 255.0);
      }
    } else {
      int px = (int) (finalU * (texWidth - 1));
      int py = (int) (finalV * (texHeight - 1));

      px = Math.max(0, Math.min(texWidth - 1, px));
      py = Math.max(0, Math.min(texHeight - 1, py));

      // Fast array lookup
      int argb = texturePixels[py * texWidth + px];
      alpha = (argb >> 24) & 0xFF;
      baseR = (argb >> 16) & 0xFF;
      baseG = (argb >> 8) & 0xFF;
      baseB = argb & 0xFF;
    }

    if (alpha < 5) {
      transparency = 1.0;
      return 0x00000000;
    }

    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    int r, g, b;
    if (light instanceof MuratAmbientLight) {
      r = (int) (baseR * intensity * lightR / 255.0);
      g = (int) (baseG * intensity * lightG / 255.0);
      b = (int) (baseB * intensity * lightB / 255.0);
    } else {
      double NdotL = Math.max(0.0, normal.dot(tempLightDir));
      double factor = NdotL * intensity;
      r = (int) (baseR * factor * lightR / 255.0);
      g = (int) (baseG * factor * lightG / 255.0);
      b = (int) (baseB * factor * lightB / 255.0);
    }

    r = clamp(r);
    g = clamp(g);
    b = clamp(b);

    transparency = pixelTransparency;

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  /**
   * Bilinear sample at normalized texture coordinates (0..1). Colors are weighted by alpha
   * (premultiplied) so transparent pixels do not bleed their hidden color into the edges. The
   * result is stored in smoothAlpha (0..255) and smoothRGB (non-premultiplied 0xRRGGBB).
   */
  private void sampleSmooth(double u, double v) {
    double fx = u * texWidth - 0.5;
    double fy = v * texHeight - 0.5;

    int x0 = (int) Math.floor(fx);
    int y0 = (int) Math.floor(fy);
    double tx = fx - x0;
    double ty = fy - y0;
    int x1 = x0 + 1;
    int y1 = y0 + 1;

    if (isRepeatTexture) {
      x0 = wrap(x0, texWidth);
      x1 = wrap(x1, texWidth);
      y0 = wrap(y0, texHeight);
      y1 = wrap(y1, texHeight);
    } else {
      x0 = Math.max(0, Math.min(texWidth - 1, x0));
      x1 = Math.max(0, Math.min(texWidth - 1, x1));
      y0 = Math.max(0, Math.min(texHeight - 1, y0));
      y1 = Math.max(0, Math.min(texHeight - 1, y1));
    }

    int p00 = texturePixels[y0 * texWidth + x0];
    int p10 = texturePixels[y0 * texWidth + x1];
    int p01 = texturePixels[y1 * texWidth + x0];
    int p11 = texturePixels[y1 * texWidth + x1];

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

  public double getUOffset() {
    return uOffset;
  }

  public void setUOffset(double uOffset) {
    this.uOffset = uOffset;
  }

  public double getVOffset() {
    return vOffset;
  }

  public void setVOffset(double vOffset) {
    this.vOffset = vOffset;
  }

  public double getUScale() {
    return uScale;
  }

  public void setUScale(double uScale) {
    this.uScale = (uScale > 0.0) ? uScale : 1.0;
  }

  public double getVScale() {
    return vScale;
  }

  public void setVScale(double vScale) {
    this.vScale = (vScale > 0.0) ? vScale : 1.0;
  }

  public boolean isRepeatTexture() {
    return isRepeatTexture;
  }

  public void setRepeatTexture(boolean repeat) {
    this.isRepeatTexture = repeat;
  }

  public Bitmap getTexture() {
    return texture;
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

  public boolean isSmoothSampling() {
    return smoothSampling;
  }

  public void setSmoothSampling(boolean smoothSampling) {
    this.smoothSampling = smoothSampling;
  }

  public void setImagePath(String npath) {
    this.imagePath = npath;
  }

  public String getImagePath() {
    return this.imagePath;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("TransparentPNGMaterial tpng {\n");
    sb.append("        imagePath = ").append(getImagePath()).append(";\n");
    sb.append("        uOffset = ").append(uOffset).append(";\n");
    sb.append("        vOffset = ").append(vOffset).append(";\n");
    sb.append("        uScale = ").append(uScale).append(";\n");
    sb.append("        vScale = ").append(vScale).append(";\n");
    sb.append("        isRepeatTexture = ").append(isRepeatTexture).append(";\n");
    sb.append("        billboardWidth = ").append(billboardWidth).append(";\n");
    sb.append("        billboardHeight = ").append(billboardHeight).append(";\n");
    sb.append("        smoothSampling = ").append(smoothSampling).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
