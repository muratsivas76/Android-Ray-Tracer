package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * VikingMetalMaterial - Weathered metal with rust pattern. Zero-allocation using packed ARGB
 * integers.
 */
public class VikingMetalMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Pattern frequency
  private double hammerScale = 1.0; // Size of the hammer dents
  private double bumpStrength = 1.0; // Surface relief
  private double polish = 1.0; // Metal shine

  private final int baseColorPacked;
  private final int rustColorPacked;
  private final double rustDensity;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int baseR, baseG, baseB;
  private final int rustR, rustG, rustB;

  private final double ambientCoeff = 0.4;
  private final double diffuseCoeff = 0.7;
  private final double specularCoeff = 0.15;
  private final double shininess = 15.0;
  private final double reflectivity = 0.08;
  private final double ior = 2.8;
  private final double transparency = 0.0;

  private static final int SPECULAR_COLOR = 0xFFD3D3D3;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public VikingMetalMaterial() {
    this(0xFF222222, 0xFFBB5522, 0.35);
  }

  public VikingMetalMaterial(int baseColor, int rustColor, double rustDensity) {
    this.baseColorPacked = baseColor;
    this.rustColorPacked = rustColor;
    this.rustDensity = Math.max(0, Math.min(1, rustDensity));

    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.rustR = (rustColor >> 16) & 0xFF;
    this.rustG = (rustColor >> 8) & 0xFF;
    this.rustB = rustColor & 0xFF;

    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
    this.inverseTransform = tm.inverse();
    // inverse() returns null for a singular matrix
    this.inverseTransposeTransform =
        this.inverseTransform == null
            ? new Matrix4()
            : this.inverseTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    objectTransform.transformPoint(worldPoint, tempLocalPoint);
    double px = tempLocalPoint.x * patternScale;
    double py = tempLocalPoint.y * patternScale;
    double pz = tempLocalPoint.z * patternScale;

    tempLocalNormal.set(worldNormal).normalize();
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint).subtract(worldPoint).normalize();
    if (tempLocalNormal.dot(tempViewDir) < 0.0) {
      tempLocalNormal.negate();
    }

    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    double lightR = ((lightColor >> 16) & 0xFF) / 255.0;
    double lightG = ((lightColor >> 8) & 0xFF) / 255.0;
    double lightB = (lightColor & 0xFF) / 255.0;
    double intensity = tempLightProps.intensity;

    // Rust patches with a ragged border
    double patch =
        fbm(px * 2.2, py * 2.2, pz * 2.2) * 0.75 + noise(px * 14.0, py * 14.0, pz * 14.0) * 0.25;
    double threshold = 0.22 + rustDensity * 0.6;
    double rust = 1.0 - smoothstep(threshold - 0.05, threshold + 0.05, patch);

    // Hammered dents on clean metal, grain on rust
    double e = 0.01;
    double f = 5.5 * hammerScale;
    double g = 34.0;
    double h0 = noise(px * f, py * f, pz * f);
    double gx = (noise((px + e) * f, py * f, pz * f) - h0) / e;
    double gy = (noise(px * f, (py + e) * f, pz * f) - h0) / e;
    double gz = (noise(px * f, py * f, (pz + e) * f) - h0) / e;
    double r0 = noise(px * g, py * g, pz * g);
    double rx = (noise((px + e) * g, py * g, pz * g) - r0) / e;
    double ry = (noise(px * g, (py + e) * g, pz * g) - r0) / e;
    double rz = (noise(px * g, py * g, (pz + e) * g) - r0) / e;
    double hk = 0.09 * bumpStrength * (1.0 - rust);
    double rk = 0.022 * bumpStrength * rust;
    applyBump(tempLocalNormal, gx * hk + rx * rk, gy * hk + ry * rk, gz * hk + rz * rk);

    // Thin scratches
    double scratch = noise(px * 3.0, py * 60.0 + px * 25.0, pz * 3.0);
    scratch = smoothstep(0.80, 0.92, scratch) * (1.0 - rust);

    // Surface color
    double grain = r0;
    double metal = 0.85 + 0.45 * h0 + scratch * 1.2;
    double tone = noise(px * 9.0, py * 9.0, pz * 9.0);
    double surfR = mix(baseR * metal + 14.0, rustR * (0.45 + 0.75 * tone) * (0.75 + 0.5 * grain), rust);
    double surfG = mix(baseG * metal + 14.0, rustG * (0.40 + 0.70 * tone) * (0.75 + 0.5 * grain), rust);
    double surfB = mix(baseB * metal + 17.0, rustB * (0.55 + 0.50 * tone) * (0.75 + 0.5 * grain), rust);

    if (light instanceof MuratAmbientLight) {
      return pack(
          surfR * ambientCoeff * lightR,
          surfG * ambientCoeff * lightG,
          surfB * ambientCoeff * lightB);
    }

    double nl = tempLocalNormal.dot(tempLightDir);
    double diffuse = diffuseCoeff * Math.max(0.0, nl) * intensity;

    tempReflectDir.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempLocalNormal.dot(tempReflectDir));
    double metalness = 1.0 - rust;
    double spec =
        (Math.pow(nh, shininess * 5.0) * 0.9 + Math.pow(nh, shininess) * 0.3)
                * polish
                * metalness
            + Math.pow(nh, 6.0) * specularCoeff * 0.3 * rust;
    spec *= intensity * (0.75 + 0.5 * grain);

    // Sky and ground reflection gives the metal its sheen
    double nv = Math.max(0.0, tempLocalNormal.dot(tempViewDir));
    double reflY = 2.0 * nv * tempLocalNormal.y - tempViewDir.y;
    double rim = (1.0 - nv) * (1.0 - nv);
    double env =
        (smoothstep(-0.25, 0.8, reflY) * 0.30 + rim * 0.30)
            * polish
            * metalness
            * Math.min(1.0, intensity);

    double sr = (SPECULAR_COLOR >> 16) & 0xFF;
    double sg = (SPECULAR_COLOR >> 8) & 0xFF;
    double sb = SPECULAR_COLOR & 0xFF;

    double r = surfR * (diffuse + ambientCoeff * 0.25) + sr * (spec + env * 0.85);
    double gg = surfG * (diffuse + ambientCoeff * 0.25) + sg * (spec + env * 0.90);
    double b = surfB * (diffuse + ambientCoeff * 0.25) + sb * (spec + env);

    return pack(r * lightR, gg * lightG, b * lightB);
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

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setHammerScale(double hammerScale) {
    this.hammerScale = hammerScale;
  }

  public double getHammerScale() {
    return this.hammerScale;
  }

  public void setBumpStrength(double bumpStrength) {
    this.bumpStrength = bumpStrength;
  }

  public double getBumpStrength() {
    return this.bumpStrength;
  }

  public void setPolish(double polish) {
    this.polish = polish;
  }

  public double getPolish() {
    return this.polish;
  }

  /** Tilts the world normal against an object space height gradient. */
  private void applyBump(Vector3 n, double gx, double gy, double gz) {
    Matrix4 m = objectTransform;
    double wx = m.get(0, 0) * gx + m.get(1, 0) * gy + m.get(2, 0) * gz;
    double wy = m.get(0, 1) * gx + m.get(1, 1) * gy + m.get(2, 1) * gz;
    double wz = m.get(0, 2) * gx + m.get(1, 2) * gy + m.get(2, 2) * gz;
    double along = wx * n.x + wy * n.y + wz * n.z;
    n.x -= wx - along * n.x;
    n.y -= wy - along * n.y;
    n.z -= wz - along * n.z;
    n.normalize();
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
    sb.append("VikingMetalMaterial vmetal {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        rustColor = ")
        .append(ColorUtil.toColorString(rustColorPacked))
        .append(";\n");
    sb.append("        rustDensity = ").append(rustDensity).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        hammerScale = ").append(hammerScale).append(";\n");
    sb.append("        bumpStrength = ").append(bumpStrength).append(";\n");
    sb.append("        polish = ").append(polish).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
