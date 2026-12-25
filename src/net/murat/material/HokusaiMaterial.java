package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/** HokusaiMaterial - Procedural wave rendering with zero allocation. Using packed ARGB integers. */
public class HokusaiMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Wave frequency
  private double mirrorStrength = 0.35; // Share of reflectivity used by the engine

  public static final int PLANE_MODE = 0;
  public static final int SPHERE_MODE = 1;

  private final int waterColorPacked;
  private final int foamColorPacked;
  private final double scale;
  private final int mode;
  private final double radius;
  private final double reflectivity;
  private final double ambientCoefficient;

  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  private final double diffuseCoefficient = 0.8;
  private final double specularCoefficient = 0.9;
  private final double shininess = 300.0;
  private final double ior = 1.33;
  private double transparency = 0.0;

  // Pre-cached color components
  private final int waterR, waterG, waterB;
  private final int foamR, foamG, foamB;

  // Fast performance constants
  private static final double INV_TWO_PI = 1.0 / (2.0 * Math.PI);
  private static final double INV_PI = 1.0 / Math.PI;

  // ===== GC-FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public HokusaiMaterial() {
    this(0xFF1A3380, 0xFFFFFFFF, 4.0, PLANE_MODE, 1.0, 0.6, 0.2, new Matrix4());
  }

  public HokusaiMaterial(
      int waterColor,
      int foamColor,
      double scale,
      int mode,
      double radius,
      Matrix4 objectInverseTransform) {
    this(waterColor, foamColor, scale, mode, radius, 0.6, 0.2, objectInverseTransform);
  }

  public HokusaiMaterial(
      int waterColor,
      int foamColor,
      double scale,
      int mode,
      double radius,
      double reflectivity,
      double ambientCoefficient,
      Matrix4 objectInverseTransform) {
    this.waterColorPacked = waterColor;
    this.foamColorPacked = foamColor;
    this.scale = Math.max(0.1, scale);
    this.mode = (mode == SPHERE_MODE) ? SPHERE_MODE : PLANE_MODE;
    this.radius = Math.max(0.1, radius);
    this.reflectivity = Math.max(0.0, Math.min(1.0, reflectivity));
    this.ambientCoefficient = Math.max(0.0, Math.min(1.0, ambientCoefficient));
    this.objectInverseTransform =
        objectInverseTransform != null ? objectInverseTransform : new Matrix4();
    this.inverseTransposeTransform = this.objectInverseTransform.inverseTransposeForNormal();

    this.waterR = (waterColor >> 16) & 0xFF;
    this.waterG = (waterColor >> 8) & 0xFF;
    this.waterB = waterColor & 0xFF;

    this.foamR = (foamColor >> 16) & 0xFF;
    this.foamG = (foamColor >> 8) & 0xFF;
    this.foamB = foamColor & 0xFF;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    if (objectInverseTransform == null) {
      return 0xFF000000;
    }

    // 1. Pattern coordinates in object space, lighting stays in world space
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);
    tempLocalNormal.set(worldNormal).normalize();

    double vx = viewerPos.x - worldPoint.x;
    double vy = viewerPos.y - worldPoint.y;
    double vz = viewerPos.z - worldPoint.z;
    tempViewDir.set(vx, vy, vz).normalize();
    if (tempLocalNormal.dot(tempViewDir) < 0.0) {
      tempLocalNormal.negate();
    }

    double freq = scale * patternScale * 0.5;
    double u = tempLocalPoint.x * freq;
    double v =
        (mode == SPHERE_MODE ? tempLocalPoint.y : -tempLocalPoint.z) * freq;

    // Generate wave pattern
    int waveColor = createHokusaiWave(u, v);
    double wr = (waveColor >> 16) & 0xFF;
    double wg = (waveColor >> 8) & 0xFF;
    double wb = waveColor & 0xFF;

    // LIGHTING
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);
    double intensity = tempLightProps.intensity;

    // Ambient light
    if (light instanceof MuratAmbientLight) {
      double a = (ambientCoefficient + 0.15) * intensity;
      return pack(wr * a, wg * a, wb * a);
    }

    double lightR = ((tempLightProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempLightProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempLightProps.color & 0xFF) / 255.0;

    double nl = tempLocalNormal.dot(tempLightDir);
    double wrap = clamp01((nl + 0.35) / 1.35);
    double diffuse = (diffuseCoefficient * wrap + ambientCoefficient) * intensity;

    tempReflectDir.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempLocalNormal.dot(tempReflectDir));
    double spec =
        (Math.pow(nh, shininess) + Math.pow(nh, shininess * 0.12) * 0.18)
            * specularCoefficient
            * intensity;
    double rim = 1.0 - Math.max(0.0, tempLocalNormal.dot(tempViewDir));
    double sheen = rim * rim * rim * 0.35 * Math.min(1.0, intensity);

    double r = wr * diffuse + 255.0 * spec + 150.0 * sheen;
    double g = wg * diffuse + 255.0 * spec + 200.0 * sheen;
    double b = wb * diffuse + 255.0 * spec + 255.0 * sheen;

    return pack(r * lightR, g * lightG, b * lightB);
  }

  private int createHokusaiWave(double u, double v) {
    // Rows of curling waves, drawn from back to front like a woodblock print
    double rows = v * 2.0;
    int base = (int) Math.floor(rows);

    double r = waterR * 0.45;
    double g = waterG * 0.45;
    double b = waterB * 0.55;

    for (int k = base + 1; k >= base - 1; k--) {
      double shift = hash(k, 3, 5);
      double s = u + shift;
      int cell = (int) Math.floor(s);
      double x = s - cell;
      double amp = 0.75 + 0.45 * hash(cell, k, 11);

      // Skewed crest: slow rise, steep front
      double skew = x + 0.11 * Math.sin(2.0 * Math.PI * x);
      double hump = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * skew);
      double crest = k + 0.35 + amp * hump * hump;
      double depth = crest - rows;

      // Foam fingers hanging from the crest
      double finger = Math.abs(Math.sin(s * 2.0 * Math.PI * 9.0));
      double claw = smoothstep(0.45, 0.95, hump) * amp;
      double foamDepth = 0.04 + claw * (0.06 + 0.22 * finger * finger);

      // Spray dots above the crest
      double dx = s * 14.0 - Math.floor(s * 14.0) - 0.5;
      double dy = rows * 7.0 - Math.floor(rows * 7.0) - 0.5;
      boolean spray =
          depth < 0.0
              && depth > -0.30 * claw
              && dx * dx + dy * dy < 0.07
              && hash((int) Math.floor(s * 14.0), (int) Math.floor(rows * 7.0), k) > 0.55;

      if (depth >= 0.0) {
        // Stripes follow the crest shape
        double stripe = 0.5 + 0.5 * Math.sin(depth * 30.0);
        double fade = Math.max(0.30, 1.0 - depth * 0.75);
        double light = smoothstep(0.62, 0.72, stripe) * fade;
        r = mix(waterR * fade, mix(waterR, foamR, 0.45), light);
        g = mix(waterG * fade, mix(waterG, foamG, 0.55), light);
        b = mix(waterB * (0.35 + 0.65 * fade), mix(waterB, foamB, 0.45), light);

        double foam = 1.0 - smoothstep(foamDepth - 0.012, foamDepth + 0.012, depth);
        double shade = 0.86 + 0.14 * smoothstep(0.0, 0.08, foamDepth - depth);
        r = mix(r, foamR * shade, foam);
        g = mix(g, foamG * shade, foam);
        b = mix(b, foamB, foam);
      } else if (spray) {
        r = foamR;
        g = foamG;
        b = foamB;
      }
    }

    return pack(r, g, b);
  }

  @Override
  public double getReflectivity() {
    // Scaled so that mirror rays do not wash out the print
    return reflectivity * clamp01(mirrorStrength);
  }

  @Override
  public double getIndexOfRefraction() {
    return ior;
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  public void setTransparency(double transparency) {
    this.transparency = transparency;
  }

  public int getWaterColorPacked() {
    return waterColorPacked;
  }

  public int getFoamColorPacked() {
    return foamColorPacked;
  }

  public double getScale() {
    return scale;
  }

  public int getMode() {
    return mode;
  }

  public double getRadius() {
    return radius;
  }

  public double getAmbientCoefficient() {
    return ambientCoefficient;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setMirrorStrength(double mirrorStrength) {
    this.mirrorStrength = mirrorStrength;
  }

  public double getMirrorStrength() {
    return this.mirrorStrength;
  }

  // ===== ZERO-ALLOCATION VALUE NOISE =====
  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1103515245;
    h ^= h >>> 16;
    return (h & 0x7fffffff) / 2147483647.0;
  }

  private static double noise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double fx = x - ix, fy = y - iy, fz = z - iz;
    fx = fx * fx * (3.0 - 2.0 * fx);
    fy = fy * fy * (3.0 - 2.0 * fy);
    fz = fz * fz * (3.0 - 2.0 * fz);
    double a = mix(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
    double b = mix(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
    double c = mix(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
    double d = mix(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);
    return mix(mix(a, b, fy), mix(c, d, fy), fz);
  }

  private static double fbm(double x, double y, double z) {
    return noise(x, y, z) * 0.55
        + noise(x * 2.03, y * 2.03, z * 2.03) * 0.30
        + noise(x * 4.11, y * 4.11, z * 4.11) * 0.15;
  }

  private static double mix(double a, double b, double t) {
    return a + (b - a) * t;
  }

  private static double clamp01(double v) {
    return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
  }

  private static double smoothstep(double e0, double e1, double v) {
    double t = clamp01((v - e0) / (e1 - e0));
    return t * t * (3.0 - 2.0 * t);
  }

  private static int pack(double r, double g, double b) {
    int ir = r <= 0.0 ? 0 : (r >= 255.0 ? 255 : (int) r);
    int ig = g <= 0.0 ? 0 : (g >= 255.0 ? 255 : (int) g);
    int ib = b <= 0.0 ? 0 : (b >= 255.0 ? 255 : (int) b);
    return 0xFF000000 | (ir << 16) | (ig << 8) | ib;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("HokusaiMaterial hokusai {\n");
    sb.append("        waterColor = ")
        .append(ColorUtil.toColorString(waterColorPacked))
        .append(";\n");
    sb.append("        foamColor = ")
        .append(ColorUtil.toColorString(foamColorPacked))
        .append(";\n");
    sb.append("        scale = ").append(scale).append(";\n");
    sb.append("        mode = ").append(mode).append("; // 0 planes and 1 spheres\n");
    sb.append("        radius = ").append(radius).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ambientCoefficient = ").append(ambientCoefficient).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        mirrorStrength = ").append(mirrorStrength).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
