package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * XRayMaterial - High performance volumetric X-Ray depth rendering. Zero-allocation using packed
 * ARGB integers.
 */
public class XRayMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double edgeStrength = 1.0; // Brightness of the silhouette
  private double structureStrength = 1.0; // Visibility of inner structure


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempHalfVec = new Vector3();
  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  private int baseColorPacked;
  private double transparency;
  private double reflectivity;
  private final double ior = 1.1;

  // Pre-cached color components
  private int baseR, baseG, baseB;
  private float baseRF, baseGF, baseBF;
  private float baseAF;

  private static final float INV_255F = 0.003921569f;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public XRayMaterial() {
    this(0xFF2666FF, 0.92, 0.05);
  }

  public XRayMaterial(int baseColor, double transparency, double reflectivity) {
    this.baseColorPacked = baseColor;
    this.transparency = transparency;
    this.reflectivity = reflectivity;

    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.baseRF = this.baseR * INV_255F;
    this.baseGF = this.baseG * INV_255F;
    this.baseBF = this.baseB * INV_255F;
    this.baseAF = 0.6f;

    this.objectTransform = Matrix4.identity();
    this.inverseObjectTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
    this.inverseObjectTransform = tm.inverse();
    this.inverseTransposeTransform = this.inverseObjectTransform.inverseTransposeForNormal();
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

    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;

    double nv = clamp01(tempNormal.dot(tempViewDir));
    double rim = 1.0 - nv;

    // March into the object along the view ray to reveal inner structure
    tempObjectNormal.set(tempViewDir).negate();
    objectTransform.transformDirection(tempObjectNormal, tempObjectNormal);
    tempObjectNormal.normalize();

    double bone = 0.0;
    double tissue = 0.0;
    for (int i = 1; i <= 8; i++) {
      double t = i * 0.19 * nv;
      double x = px + tempObjectNormal.x * t;
      double y = py + tempObjectNormal.y * t;
      double z = pz + tempObjectNormal.z * t;
      double ridge = 1.0 - Math.abs(noise(x * 3.2, y * 3.2, z * 3.2) * 2.0 - 1.0);
      ridge *= ridge;
      ridge *= ridge;
      ridge *= ridge;
      bone += ridge * ridge;
      tissue += noise(x * 6.0 + 9.0, y * 6.0, z * 6.0);
    }
    bone = clamp01(bone * 0.55) * structureStrength;
    tissue /= 8.0;

    // Dense edges, clear center
    double edge = Math.pow(rim, 2.2) * edgeStrength;
    double shell = 0.05 + tissue * 0.12;
    double density = clamp01(shell + edge * 0.9 + bone * 0.8);
    double white = clamp01(edge * 0.45 + bone * 0.55);

    double sr = mix(baseR * (0.10 + 0.60 * density), 190.0, white);
    double sg = mix(baseG * (0.10 + 0.60 * density), 232.0, white);
    double sb = mix(baseB * (0.10 + 0.60 * density), 255.0, white);

    // Thin spots let the background through
    int alpha = (int) (clamp01(0.22 + density * 0.75) * 254.0);
    int color = pack(sr * lightR, sg * lightG, sb * lightB);

    return (alpha << 24) | (color & 0x00FFFFFF);
  }

  private int clamp(int value) {
    return Math.max(0, Math.min(255, value));
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  @Override
  public double getReflectivity() {
    return reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return ior;
  }

  public void setEdgeStrength(double edgeStrength) {
    this.edgeStrength = edgeStrength;
  }

  public double getEdgeStrength() {
    return this.edgeStrength;
  }

  public void setStructureStrength(double structureStrength) {
    this.structureStrength = structureStrength;
  }

  public double getStructureStrength() {
    return this.structureStrength;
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
    sb.append("XRayMaterial xray {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        edgeStrength = ").append(edgeStrength).append(";\n");
    sb.append("        structureStrength = ").append(structureStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
