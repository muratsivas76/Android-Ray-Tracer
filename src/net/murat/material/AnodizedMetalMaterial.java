package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * AnodizedMetalMaterial - Iridescent anodized metal effect with zero allocation. Features
 * angle-dependent color shifting and metallic reflections.
 */
public class AnodizedMetalMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double filmVariation = 1.0; // Unevenness of the oxide film
  private double brushStrength = 1.0; // Brushed metal grain
  private double mirrorStrength = 0.35; // Share of reflectivity used by the engine


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private int baseColor;
  private Matrix4 objectTransform;
  private int baseR, baseG, baseB;
  private final double ambientCoeff;
  private final double diffuseCoeff;
  private final double specularCoeff;
  private final double shininess;
  private final int specularColor;
  private final double reflectivity;
  private final double ior;
  private final double transparency;
  private final double iridescenceStrength;
  private final double iridescenceSpeed;

  // Pre-extracted specular color channels
  private final int specR, specG, specB;

  // Pre-allocated temp objects - GC friendly
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public AnodizedMetalMaterial() {
    this(0xFF3232C8, 0.4, 0.6, 1.2, 150.0, 0xFFFFFFFF, 0.7, 2.4, 0.0, 0.9, 3.0);
  }

  public AnodizedMetalMaterial(int baseColor) {
    this(baseColor, 0.4, 0.6, 1.2, 150.0, 0xFFFFFFFF, 0.7, 2.4, 0.0, 0.9, 3.0);
  }

  public AnodizedMetalMaterial(
      int baseColor,
      double ambientCoeff,
      double diffuseCoeff,
      double specularCoeff,
      double shininess,
      int specularColor,
      double reflectivity,
      double ior,
      double transparency,
      double iridescenceStrength,
      double iridescenceSpeed) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
    this.ambientCoeff = Math.max(0.0, Math.min(1.0, ambientCoeff));
    this.diffuseCoeff = Math.max(0.0, Math.min(2.0, diffuseCoeff));
    this.specularCoeff = Math.max(0.0, Math.min(3.0, specularCoeff));
    this.shininess = Math.max(10.0, shininess);
    this.specularColor = specularColor;
    this.reflectivity = Math.max(0.0, Math.min(1.0, reflectivity));
    this.ior = Math.max(1.0, ior);
    this.transparency = Math.max(0.0, Math.min(1.0, transparency));
    this.iridescenceStrength = Math.max(0.0, Math.min(1.0, iridescenceStrength));
    this.iridescenceSpeed = Math.max(0.0, iridescenceSpeed);
    this.objectTransform = new Matrix4();

    // Cache specular color channels
    this.specR = (specularColor >> 16) & 0xFF;
    this.specG = (specularColor >> 8) & 0xFF;
    this.specB = specularColor & 0xFF;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    objectTransform.transformPoint(point, tempPoint);
    double px = tempPoint.x * 1.0;
    double py = tempPoint.y * 1.0;
    double pz = tempPoint.z * 1.0;

    tempNormal.set(normal).normalize();
    tempViewDir.set(viewerPoint.x - point.x, viewerPoint.y - point.y, viewerPoint.z - point.z).normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    LightProperties.getLightProperties(light, point, tempProps);
    tempLightDir.set(tempProps.direction);
    boolean isAmbient = tempLightDir.lengthSquared() == 0.0;

    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;
    double intensity = tempProps.intensity;

    double nv = clamp01(tempNormal.dot(tempViewDir));

    // Oxide film thickness varies over the part, which bends the color bands
    double drift = fbm(px * 1.5, py * 1.5, pz * 1.5) - 0.5;
    double brush = noise(px * 4.0, py * 90.0, pz * 4.0) - 0.5;
    double phase =
        (1.0 - nv) * iridescenceSpeed * 2.4
            + drift * filmVariation * 5.0
            + brush * brushStrength * 0.35;

    // Thin film interference: three phase shifted waves
    double ir = 0.5 + 0.5 * Math.cos(phase + 4.2);
    double ig = 0.5 + 0.5 * Math.cos(phase * 1.18 + 2.3);
    double ib = 0.5 + 0.5 * Math.cos(phase * 1.36 + 0.3);
    double s = iridescenceStrength * clamp01(0.45 + (1.0 - nv) * 0.9 + Math.abs(drift));
    double grain = 1.0 + brush * brushStrength * 0.30;
    double sr = mix(baseR, 255.0 * ir, s) * grain;
    double sg = mix(baseG, 255.0 * ig, s) * grain;
    double sb = mix(baseB, 255.0 * ib, s) * grain;

    if (isAmbient) {
      double a = ambientCoeff * 0.6 * intensity;
      return pack(sr * a * lightR, sg * a * lightG, sb * a * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);
    double diffuse =
        (diffuseCoeff * clamp01((nl + 0.25) / 1.25) + ambientCoeff * 0.3) * intensity;

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = clamp01(tempNormal.dot(tempHalfVec) + brush * brushStrength * 0.04);
    double sharp = Math.pow(nh, shininess) * specularCoeff * intensity;
    double broad = Math.pow(nh, shininess * 0.1) * 0.45 * intensity;

    // Studio reflection, tinted by the film like a real metal
    double reflY = 2.0 * nv * tempNormal.y - tempViewDir.y;
    double band = smoothstep(0.35, 0.65, reflY) * (1.0 - smoothstep(0.75, 0.98, reflY));
    double env =
        (smoothstep(-0.3, 0.9, reflY) * 0.35 + band * 0.45) * Math.min(1.0, intensity);

    double metal = diffuse + broad + env;
    return pack(
        (sr * metal + specR * sharp) * lightR,
        (sg * metal + specG * sharp) * lightG,
        (sb * metal + specB * sharp) * lightB);
  }

  @Override
  public double getReflectivity() {
    // Scaled so that mirror rays do not drown the film colors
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

  public void setFilmVariation(double filmVariation) {
    this.filmVariation = filmVariation;
  }

  public double getFilmVariation() {
    return this.filmVariation;
  }

  public void setBrushStrength(double brushStrength) {
    this.brushStrength = brushStrength;
  }

  public double getBrushStrength() {
    return this.brushStrength;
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
    sb.append("AnodizedMetalMaterial anod {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        diffuseCoeff = ").append(diffuseCoeff).append(";\n");
    sb.append("        specularCoeff = ").append(specularCoeff).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColor))
        .append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        iridescenceStrength = ").append(iridescenceStrength).append(";\n");
    sb.append("        iridescenceSpeed = ").append(iridescenceSpeed).append(";\n");
    sb.append("        filmVariation = ").append(filmVariation).append(";\n");
    sb.append("        brushStrength = ").append(brushStrength).append(";\n");
    sb.append("        mirrorStrength = ").append(mirrorStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
