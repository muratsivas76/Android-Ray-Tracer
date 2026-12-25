package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * AuroraCeramicMaterial - Ceramic material with aurora-like flowing patterns. Fully garbage-free
 * using 32-bit packed ARGB integers. Compatible with Java 6-8 without lambdas.
 */
public class AuroraCeramicMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Pattern frequency
  private double glowStrength = 1.0; // Self glow of the curtains


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempHalfVec = new Vector3();
  private int baseColor;
  private int auroraColor;
  private double auroraIntensity;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Cached primitive color components
  private int baseR, baseG, baseB;
  private int auroraR, auroraG, auroraB;

  private final double ambientCoeff = 0.5;
  private final double diffuseCoeff = 0.7;
  private final double specularCoeff = 0.35;
  private final double shininess = 55.0;
  private final double reflectivity = 0.22;
  private final double ior = 1.7;
  private final double transparency = 0.0;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempNormal = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public AuroraCeramicMaterial() {
    this(0xFFF5F5DC, 0xFF00FF7F, 0.45);
  }

  public AuroraCeramicMaterial(int baseColor, int auroraColor, double auroraIntensity) {
    this.baseColor = baseColor;
    this.auroraColor = auroraColor;
    this.auroraIntensity = Math.max(0.0, Math.min(1.0, auroraIntensity));

    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.auroraR = (auroraColor >> 16) & 0xFF;
    this.auroraG = (auroraColor >> 8) & 0xFF;
    this.auroraB = auroraColor & 0xFF;

    this.objectTransform = new Matrix4();
    this.inverseTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) {
      tm = new Matrix4();
    }
    this.objectTransform = tm;
    this.inverseTransform = tm.inverse();
    this.inverseTransposeTransform = this.inverseTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    objectTransform.transformPoint(worldPoint, tempPoint);
    double px = tempPoint.x * patternScale;
    double py = tempPoint.y * patternScale;
    double pz = tempPoint.z * patternScale;

    tempNormal.set(worldNormal).normalize();
    tempViewDir.set(viewerPos.x - worldPoint.x, viewerPos.y - worldPoint.y, viewerPos.z - worldPoint.z).normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    LightProperties.getLightProperties(light, worldPoint, tempProps);
    tempLightDir.set(tempProps.direction);
    boolean isAmbient = tempLightDir.lengthSquared() == 0.0;

    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;
    double intensity = tempProps.intensity;

    // Sky curtains: warped bands with fine vertical rays
    double warp = fbm(px * 1.4, py * 1.4, pz * 1.4);
    double wide = fbm(px * 2.0 + 7.0, py * 2.0, pz * 2.0);
    double wave = py * 2.6 + warp * 4.5 + Math.sin(px * 2.0 + wide * 4.0) * 0.6;
    double cycle = wave - Math.floor(wave);
    // Sharp lower hem and a long soft tail upward
    double curtain = smoothstep(0.0, 0.10, cycle) * Math.pow(1.0 - cycle, 1.6) * 1.7;
    double streak = noise(px * 19.0 + warp * 5.0, py * 1.5, pz * 19.0);
    double rays = 0.45 + 1.15 * streak * streak;
    double glow = clamp01(curtain * rays * auroraIntensity * 2.2);

    // Color runs from the aurora color to violet toward the tail
    double tail = smoothstep(0.15, 0.75, cycle);
    double ar = mix(auroraR, 170.0, tail);
    double ag = mix(auroraG, 70.0, tail);
    double ab = mix(auroraB, 235.0, tail);

    // Glaze crackle and speckles
    double c = Math.abs(noise(px * 9.0, py * 9.0, pz * 9.0) - 0.5);
    double crackle = 1.0 - 0.14 * (1.0 - smoothstep(0.0, 0.025, c));
    double speck = noise(px * 55.0, py * 55.0, pz * 55.0) > 0.80 ? 0.82 : 1.0;
    double body = crackle * speck * (0.93 + 0.14 * wide);

    // A soft dusk halo around each curtain lets the light stand out on a pale glaze
    double dusk = smoothstep(0.02, 0.45, curtain) * (1.0 - glow) * 0.55;
    double sr = mix(mix(baseR * body, 30.0, dusk), ar, glow);
    double sg = mix(mix(baseG * body, 45.0, dusk), ag, glow);
    double sb = mix(mix(baseB * body, 95.0, dusk), ab, glow);
    double emit = glow * glowStrength;

    if (isAmbient) {
      double a = ambientCoeff * 0.6;
      return pack(
          (sr * a + ar * emit * 0.25) * lightR,
          (sg * a + ag * emit * 0.25) * lightG,
          (sb * a + ab * emit * 0.25) * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);
    double diffuse = (diffuseCoeff * clamp01((nl + 0.3) / 1.3) + 0.06) * intensity;
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double spec =
        (Math.pow(nh, shininess * 5.0) * 1.8 + Math.pow(nh, shininess * 0.6) * 0.3)
            * specularCoeff
            * intensity
            * 255.0;
    double rim = 1.0 - clamp01(tempNormal.dot(tempViewDir));
    double sheen = rim * rim * rim * Math.min(1.0, intensity) * 0.45;

    return pack(
        (sr * diffuse + ar * (emit * 0.12 + sheen * 0.6) + spec) * lightR,
        (sg * diffuse + ag * (emit * 0.12 + sheen * 0.6) + spec) * lightG,
        (sb * diffuse + ab * (emit * 0.12 + sheen * 0.6) + spec) * lightB);
  }

  @Override
  public double getReflectivity() {
    return reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return ior;
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  public int getBaseColor() {
    return baseColor;
  }

  public int getAuroraColor() {
    return auroraColor;
  }

  public double getAuroraIntensity() {
    return auroraIntensity;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setGlowStrength(double glowStrength) {
    this.glowStrength = glowStrength;
  }

  public double getGlowStrength() {
    return this.glowStrength;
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
    sb.append("AuroraCeramicMaterial aurora {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        auroraColor = ").append(ColorUtil.toColorString(auroraColor)).append(";\n");
    sb.append("        auroraIntensity = ").append(auroraIntensity).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        glowStrength = ").append(glowStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
