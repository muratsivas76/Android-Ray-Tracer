package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * TelemarkPatternMaterial - Traditional Telemark geometric patterns. Zero-allocation using packed
 * ARGB integers.
 */
public class TelemarkPatternMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double reliefStrength = 1.0; // Depth of the knitted stitches


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempHalfVec = new Vector3();
  private double patternU;
  private double patternV;
  private final int baseColorPacked;
  private final int patternColorPacked;
  private final int accentColorPacked;
  private final double patternScale;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int baseR, baseG, baseB;
  private final int patternR, patternG, patternB;
  private final int accentR, accentG, accentB;

  private final double ambientCoeff = 0.45;
  private final double diffuseCoeff = 0.8;
  private final double specularCoeff = 0.12;
  private final double shininess = 18.0;
  private final double reflectivity = 0.07;
  private final double ior = 1.6;
  private final double transparency = 0.0;
  private final int specularColorPacked = 0xFFFFFFFF;
  private static final int STITCHES = 28;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public TelemarkPatternMaterial() {
    this(0xFF8B0000, 0xFFFFD700, 0xFF006400, 5.0);
  }

  public TelemarkPatternMaterial(
      int baseColor, int patternColor, int accentColor, double patternScale) {
    this.baseColorPacked = baseColor;
    this.patternColorPacked = patternColor;
    this.accentColorPacked = accentColor;
    this.patternScale = patternScale;

    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.patternR = (patternColor >> 16) & 0xFF;
    this.patternG = (patternColor >> 8) & 0xFF;
    this.patternB = patternColor & 0xFF;

    this.accentR = (accentColor >> 16) & 0xFF;
    this.accentG = (accentColor >> 8) & 0xFF;
    this.accentB = accentColor & 0xFF;

    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
    this.inverseTransform = tm.inverse();
    this.inverseTransposeTransform = this.inverseTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    objectTransform.transformPoint(worldPoint, tempPoint);
    double px = tempPoint.x * 1.0;
    double py = tempPoint.y * 1.0;
    double pz = tempPoint.z * 1.0;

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

    computeUv(px, py, pz, patternScale * 0.3);

    // Every motif tile is a grid of knitted stitches
    double gu = patternU * STITCHES;
    double gv = patternV * STITCHES;
    double row = Math.floor(gv);
    double col = Math.floor(gu);
    int surface = calculateTelemarkPattern((int) col, (int) row);

    // Each stitch is a V made of two slanted yarn strands
    double fu = gu - col - 0.5;
    double fv = gv - row - 0.5;
    double across = Math.abs(fu) - 0.25 + fv * 0.22;
    double strand = clamp01(1.0 - square(across / 0.27) - square(fv / 0.62) * 0.6);
    double fiber = noise(gu * 7.0, gv * 7.0 + Math.abs(fu) * 9.0, 0.5);
    double wool = (0.55 + 0.55 * Math.sqrt(strand)) * (0.86 + 0.28 * fiber);
    double relief = 1.0 + (wool - 1.0) * reliefStrength;

    double sr = ((surface >> 16) & 0xFF) * relief;
    double sg = ((surface >> 8) & 0xFF) * relief;
    double sb = (surface & 0xFF) * relief;

    if (isAmbient) {
      double a = ambientCoeff * intensity;
      return pack(sr * a * lightR, sg * a * lightG, sb * a * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);
    double diffuse = (diffuseCoeff * clamp01((nl + 0.3) / 1.3) + 0.12) * intensity;
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double spec = Math.pow(nh, shininess) * specularCoeff * intensity * strand * 255.0;
    // Loose fibers catch light along the silhouette
    double rim = 1.0 - clamp01(tempNormal.dot(tempViewDir));
    double fuzz = rim * rim * 0.55 * Math.min(1.0, intensity) * fiber;

    return pack(
        (sr * (diffuse + fuzz) + spec) * lightR,
        (sg * (diffuse + fuzz) + spec) * lightG,
        (sb * (diffuse + fuzz) + spec) * lightB);
  }

  /** Selbu style knitting chart: eight petal star, lattice and border rows. */
  private int calculateTelemarkPattern(int col, int row) {
    int x = ((col % STITCHES) + STITCHES) % STITCHES - STITCHES / 2;
    int y = ((row % STITCHES) + STITCHES) % STITCHES - STITCHES / 2;
    int ax = Math.abs(x);
    int ay = Math.abs(y);
    int major = Math.max(ax, ay);
    int minor = Math.min(ax, ay);

    // Border band between motif rows
    if (ay >= 12) {
      if (ay == 12) {
        return patternColorPacked;
      }
      return ((col + (ay & 1) * 2) & 3) < 2 ? accentColorPacked : baseColorPacked;
    }

    // Star: four pairs of diamond shaped petals
    boolean petal =
        major >= 2 && major <= 10 && minor >= 1 && minor <= major - 1 && minor <= 11 - major;
    if (petal) {
      return patternColorPacked;
    }
    if (major <= 1) {
      return accentColorPacked;
    }

    // Small diamonds between neighbouring stars
    int cornerDistance = (STITCHES / 2 - ax) + (11 - ay);
    if (cornerDistance <= 3) {
      return cornerDistance <= 1 ? patternColorPacked : accentColorPacked;
    }
    return baseColorPacked;
  }

  private static double square(double v) {
    return v * v;
  }

  private int clamp(int value) {
    return Math.max(0, Math.min(255, value));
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

  public void setReliefStrength(double reliefStrength) {
    this.reliefStrength = reliefStrength;
  }

  public double getReliefStrength() {
    return this.reliefStrength;
  }

  /** Projects object space to 2D: planar on flat faces, cylindrical on curved surfaces. */
  private void computeUv(double px, double py, double pz, double tiles) {
    tempObjectNormal.set(tempNormal);
    objectTransform.transformDirection(tempObjectNormal, tempObjectNormal);
    tempObjectNormal.normalize();
    if (Math.abs(tempObjectNormal.y) > 0.999) {
      patternU = px * tiles;
      patternV = pz * tiles;
    } else if (Math.abs(tempObjectNormal.x) > 0.999) {
      patternU = pz * tiles;
      patternV = py * tiles;
    } else if (Math.abs(tempObjectNormal.z) > 0.999) {
      patternU = px * tiles;
      patternV = py * tiles;
    } else {
      // A whole number of tiles around keeps the wrap seamless
      patternU = Math.atan2(px, pz) / (2.0 * Math.PI) * Math.max(1.0, Math.rint(tiles * 6.0));
      patternV = py * tiles;
    }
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
    sb.append("TelemarkPatternMaterial telemark {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        patternColor = ")
        .append(ColorUtil.toColorString(patternColorPacked))
        .append(";\n");
    sb.append("        accentColor = ")
        .append(ColorUtil.toColorString(accentColorPacked))
        .append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        reliefStrength = ").append(reliefStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
