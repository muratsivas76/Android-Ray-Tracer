package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * MoonSurfaceMaterial - Procedural lunar surface with crater pattern. Zero-allocation using packed
 * ARGB integers.
 */
public class MoonSurfaceMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double craterScale = 1.0; // Crater frequency
  private double reliefStrength = 1.0; // Crater depth


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final int moonColorPacked;
  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int moonR, moonG, moonB;

  private final double ambientCoefficient = 0.3;
  private final double diffuseCoefficient = 0.9;
  private final double specularCoefficient = 0.05;
  private final double shininess = 10.0;
  private final double reflectivity = 0.02;
  private final double ior = 1.0;
  private final double transparency = 0.0;

  // Accumulators filled by craters(): height and its gradient in material space
  private double accH;
  private double accGx;
  private double accGy;
  private double accGz;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public MoonSurfaceMaterial() {
    this(0xFFA9A9A9);
  }

  public MoonSurfaceMaterial(int moonColor) {
    this.moonColorPacked = moonColor;
    this.moonR = (moonColor >> 16) & 0xFF;
    this.moonG = (moonColor >> 8) & 0xFF;
    this.moonB = moonColor & 0xFF;
    this.objectInverseTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    objectInverseTransform.transformPoint(worldPoint, tempPoint);
    double px = tempPoint.x * craterScale;
    double py = tempPoint.y * craterScale;
    double pz = tempPoint.z * craterScale;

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

    // One pass gives the crater height and its analytic gradient (no finite differences)
    accH = 0.0;
    accGx = 0.0;
    accGy = 0.0;
    accGz = 0.0;
    craters(px, py, pz, 1.7, 0.55, 0.55);
    craters(px, py, pz, 4.3, 0.60, 0.25);
    double h = accH;
    double k = 0.11 * reliefStrength;
    applyBump(tempNormal, accGx * k, accGy * k, accGz * k);

    // Dark maria, dusty grain and bright crater rims
    double maria = smoothstep(0.46, 0.62, fbm(px * 1.3, py * 1.3, pz * 1.3));
    double grain =
        hash((int) Math.floor(px * 45.0), (int) Math.floor(py * 45.0), (int) Math.floor(pz * 45.0));
    double tone = (1.08 - 0.42 * maria) * (0.86 + 0.28 * grain) + h * 0.35;
    double sr = moonR * tone;
    double sg = moonG * tone;
    double sb = moonB * tone * (1.0 + 0.06 * maria);

    if (isAmbient) {
      double a = ambientCoefficient * 0.6 * intensity;
      return pack(sr * a, sg * a, sb * a);
    }

    // Rough dust scatters flatter than a Lambert surface
    double nl = Math.max(0.0, tempNormal.dot(tempLightDir));
    double nv = Math.max(0.05, tempNormal.dot(tempViewDir));
    double lommel = nl / (nl + nv);
    double diffuse = diffuseCoefficient * (0.55 * nl + 0.65 * lommel) * intensity;
    diffuse += ambientCoefficient * 0.15 * intensity;

    return pack(sr * diffuse * lightR, sg * diffuse * lightG, sb * diffuse * lightB);
  }

  /**
   * Adds one crater layer to the accumulators: height and gradient. The layer is sampled at
   * (x,y,z) * scale and weighted by weight.
   */
  private void craters(
      double px, double py, double pz, double scale, double density, double weight) {
    double x = px * scale;
    double y = py * scale;
    double z = pz * scale;
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double gScale = weight * scale;
    for (int i = -1; i <= 1; i++) {
      int cx = ix + i;
      for (int j = -1; j <= 1; j++) {
        int cy = iy + j;
        for (int k = -1; k <= 1; k++) {
          int cz = iz + k;
          if (hash(cx, cy, cz) > density) {
            continue;
          }
          double dx = x - cx - hash(cy, cz, cx);
          double dy = y - cy - hash(cz, cx, cy);
          double dz = z - cz - hash(cx + 13, cy, cz);
          double radius = 0.25 + 0.55 * hash(cx, cy + 29, cz);
          double d2 = dx * dx + dy * dy + dz * dz;
          double reach = radius * 1.5;
          if (d2 >= reach * reach) {
            continue;
          }
          double dist = Math.sqrt(d2);
          double d = dist / radius;
          // Bowl inside, raised rim around it
          double bowl = d < 1.0 ? (d * d - 1.0) * 0.8 : 0.0;
          double dBowl = d < 1.0 ? 1.6 * d : 0.0;
          double u = Math.abs(d - 1.0) / 0.35;
          double rim = u < 1.0 ? 1.0 - u : 0.0;
          double dRim = u < 1.0 ? (d > 1.0 ? -2.0 * rim : 2.0 * rim) : 0.0;
          accH += (bowl + rim * rim * 0.35) * radius * weight;
          if (dist > 1.0e-9) {
            double f = (dBowl + dRim) / dist * gScale;
            accGx += f * dx;
            accGy += f * dy;
            accGz += f * dz;
          }
        }
      }
    }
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

  public void setCraterScale(double craterScale) {
    this.craterScale = craterScale;
  }

  public double getCraterScale() {
    return this.craterScale;
  }

  public void setReliefStrength(double reliefStrength) {
    this.reliefStrength = reliefStrength;
  }

  public double getReliefStrength() {
    return this.reliefStrength;
  }

  /** Tilts the world normal against an object space height gradient. */
  private void applyBump(Vector3 n, double gx, double gy, double gz) {
    Matrix4 m = objectInverseTransform;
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
    return noise(x, y, z) * 0.65 + noise(x * 2.03, y * 2.03, z * 2.03) * 0.35;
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
    sb.append("MoonSurfaceMaterial moon {\n");
    sb.append("        moonColor = ")
        .append(ColorUtil.toColorString(moonColorPacked))
        .append(";\n");
    sb.append("        craterScale = ").append(craterScale).append(";\n");
    sb.append("        reliefStrength = ").append(reliefStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
