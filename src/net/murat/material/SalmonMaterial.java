package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class SalmonMaterial implements Material {

  // Pattern tuning
  private static final double BAND_FREQUENCY = 4.2; // fat lines per object unit
  private static final double CHEVRON_DEPTH = 1.5; // how sharply the fat lines bend
  private static final double FAT_WIDTH = 0.085; // half width of a fat line, in band units

  // Flesh color as given by the caller, written by toString so that saving does not re-saturate
  private final int sourceFleshColor;

  private int fleshColor;
  private int skinColor;
  private int fatColor;
  private double freshness;
  private double oiliness;

  private int fleshR, fleshG, fleshB;
  private int skinR, skinG, skinB;
  private int fatR, fatG, fatB;

  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Point3 tempObjectPoint = new Point3();

  public static final int SALMON_PINK = 0xFFFF91A4;
  public static final int SALMON_SKIN = 0xFFC86450;
  public static final int SALMON_FAT = 0xFFFFDCB4;
  public static final int SMOKED_SALMON = 0xFFFFA07A;

  public SalmonMaterial() {
    this(SALMON_PINK, SALMON_SKIN, SALMON_FAT, 0.9, 0.7);
  }

  public SalmonMaterial(
      int fleshColor, int skinColor, int fatColor, double freshness, double oiliness) {
    this.sourceFleshColor = fleshColor;
    this.fleshColor = ColorUtil.adjustSaturation(fleshColor, 1.1f);
    this.skinColor = skinColor;
    this.fatColor = fatColor;
    this.freshness = Math.max(0.0, Math.min(1.0, freshness));
    this.oiliness = Math.max(0.0, Math.min(1.0, oiliness));

    this.fleshR = (this.fleshColor >> 16) & 0xFF;
    this.fleshG = (this.fleshColor >> 8) & 0xFF;
    this.fleshB = this.fleshColor & 0xFF;

    this.skinR = (this.skinColor >> 16) & 0xFF;
    this.skinG = (this.skinColor >> 8) & 0xFF;
    this.skinB = this.skinColor & 0xFF;

    this.fatR = (this.fatColor >> 16) & 0xFF;
    this.fatG = (this.fatColor >> 8) & 0xFF;
    this.fatB = this.fatColor & 0xFF;

    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) {
      this.objectTransform = new Matrix4();
    } else {
      this.objectTransform = tm;
    }
    this.inverseObjectTransform = this.objectTransform.inverse();
    this.inverseTransposeTransform = this.inverseObjectTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    tempNormal.set(normal).normalize();

    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;

    // Pattern is evaluated in object space, so it moves together with the object
    inverseObjectTransform.transformPoint(point, tempObjectPoint);
    double px = tempObjectPoint.x;
    double py = tempObjectPoint.y;
    double pz = tempObjectPoint.z;

    // Muscle flakes: parallel bands folded into soft chevrons, with a little irregularity
    double wobble = noise(px * 3.1, py * 3.1, pz * 3.1) - 0.5;
    double fold = Math.sin(py * 2.7 + pz * 1.3);
    double chevron = Math.sqrt(fold * fold + 0.02); // rounded tip
    double band = (px + 0.45 * pz) * BAND_FREQUENCY + CHEVRON_DEPTH * chevron + 0.55 * wobble;

    double cell = Math.floor(band);
    double inBand = band - cell; // 0..1 across one flake
    double toFat = Math.min(inBand, 1.0 - inBand); // distance to the nearest fat line

    // Fine muscle fibers running across each flake
    double fiber = noise(px * 9.0, py * 55.0, pz * 55.0);

    // Flesh: each flake has its own tone and gets deeper in color next to the fat
    double flake = noise(cell * 1.73 + 0.5, py * 1.5, pz * 1.5);
    double tone = 0.88 + 0.20 * flake + 0.14 * (fiber - 0.5);
    double deep = 1.0 - smoothStep(FAT_WIDTH, 0.42, toFat);
    double colorR = lerp(fleshR, skinR, 0.55 * deep) * tone;
    double colorG = lerp(fleshG, skinG, 0.75 * deep) * tone;
    double colorB = lerp(fleshB, skinB, 0.75 * deep) * tone;

    // Fat lines: thickness varies along the line, edges are feathered by the fibers
    double width =
        FAT_WIDTH * (0.55 + 0.9 * noise(px * 5.0, py * 5.0, pz * 5.0)) + 0.035 * (fiber - 0.5);
    double fat = 1.0 - smoothStep(width * 0.45, width * 1.5, toFat);
    colorR = lerp(colorR, fatR, fat);
    colorG = lerp(colorG, fatG, fat);
    colorB = lerp(colorB, fatB, fat);

    // Thin, faint fat threads inside the flakes
    double thread = 1.0 - smoothStep(0.0, 0.05, Math.abs(inBand - 0.5 + 0.22 * wobble));
    double threadAmount = 0.35 * thread * noise(px * 7.0, py * 7.0, pz * 7.0);
    colorR = lerp(colorR, fatR, threadAmount);
    colorG = lerp(colorG, fatG, threadAmount);
    colorB = lerp(colorB, fatB, threadAmount);

    // Older fish looks duller
    double dull = 0.45 * (1.0 - freshness);
    double gray = 0.3 * colorR + 0.59 * colorG + 0.11 * colorB;
    int baseR = (int) Math.min(255.0, lerp(colorR, gray, dull));
    int baseG = (int) Math.min(255.0, lerp(colorG, gray, dull));
    int baseB = (int) Math.min(255.0, lerp(colorB, gray, dull));

    double diffuse = Math.max(0.0, tempNormal.dot(tempLightDir));

    tempViewDir.set(viewerPoint).subtract(point).normalize();

    double rim = Math.pow(1.0 - Math.max(0.0, tempNormal.dot(tempViewDir)), 2.0);

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double specAngle = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double shininess = 20.0 + 60.0 * oiliness;
    // Wet surface: the oil film breaks the highlight into small glints
    double glint = noise(px * 38.0, py * 38.0, pz * 38.0);
    double specular = Math.pow(specAngle, shininess) * oiliness * (0.35 + 1.3 * glint * glint);

    double ambient = 0.2;
    double intensity = tempLightProps.intensity;

    double totalLight =
        ambient + intensity * (0.85 * diffuse + 0.2 * rim) + intensity * 0.6 * specular;

    int r = (int) ((baseR * totalLight) * lightR / 255.0);
    int g = (int) ((baseG * totalLight) * lightG / 255.0);
    int b = (int) ((baseB * totalLight) * lightB / 255.0);

    // Freshness effect
    if (freshness > 0.7) {
      r = Math.min(255, r + 5);
      g = Math.min(255, g + 3);
    }

    r = r > 255 ? 255 : (r < 0 ? 0 : r);
    g = g > 255 ? 255 : (g < 0 ? 0 : g);
    b = b > 255 ? 255 : (b < 0 ? 0 : b);

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  /** Smooth value noise in [0, 1], allocation free. */
  private static double noise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double fx = x - ix;
    double fy = y - iy;
    double fz = z - iz;
    fx = fx * fx * (3.0 - 2.0 * fx);
    fy = fy * fy * (3.0 - 2.0 * fy);
    fz = fz * fz * (3.0 - 2.0 * fz);

    double a = lerp(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
    double b = lerp(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
    double c = lerp(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
    double d = lerp(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);

    return lerp(lerp(a, b, fy), lerp(c, d, fy), fz);
  }

  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1103515245;
    h ^= h >>> 16;
    return (h & 0xFFFF) / 65535.0;
  }

  private static double lerp(double a, double b, double t) {
    return a + (b - a) * t;
  }

  private static double smoothStep(double edge0, double edge1, double v) {
    double t = Math.max(0.0, Math.min(1.0, (v - edge0) / (edge1 - edge0)));
    return t * t * (3.0 - 2.0 * t);
  }

  @Override
  public double getTransparency() {
    return 0.05 * (1.0 - freshness);
  }

  @Override
  public double getReflectivity() {
    return oiliness * 0.4;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.33;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("SalmonMaterial salmon {\n");
    sb.append("        fleshColor = ").append(ColorUtil.toColorString(sourceFleshColor)).append(";\n");
    sb.append("        skinColor = ").append(ColorUtil.toColorString(skinColor)).append(";\n");
    sb.append("        fatColor = ").append(ColorUtil.toColorString(fatColor)).append(";\n");
    sb.append("        freshness = ").append(freshness).append(";\n");
    sb.append("        oiliness = ").append(oiliness).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
