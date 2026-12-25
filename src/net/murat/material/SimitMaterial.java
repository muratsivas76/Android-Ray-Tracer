package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class SimitMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Pattern frequency
  private double seedSize = 1.0; // Sesame seed size
  private double bumpStrength = 1.0; // Surface relief


  private final int crustColor;
  private final int sesameColor;
  private final int softColor;
  private final double crispiness;
  private final double sesameDensity;

  private final int crustR, crustG, crustB;
  private final int sesameR, sesameG, sesameB;
  private final int softR, softG, softB;

  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Point3 tempPatternPoint = new Point3();

  public static final int CRUST_GOLDEN = 0xFFD2B48C;
  public static final int SESAME_SEED = 0xFFF5DEB3;
  public static final int SOFT_INTERIOR = 0xFFFFF8DC;

  public SimitMaterial() {
    this(CRUST_GOLDEN, SESAME_SEED, SOFT_INTERIOR, 0.8, 0.7);
  }

  public SimitMaterial(
      int crustColor, int sesameColor, int softColor, double crispiness, double sesameDensity) {
    this.crustColor = crustColor;
    this.sesameColor = sesameColor;
    this.softColor = softColor;
    this.crispiness = Math.max(0.0, Math.min(1.0, crispiness));
    this.sesameDensity = Math.max(0.0, Math.min(1.0, sesameDensity));

    this.crustR = (this.crustColor >> 16) & 0xFF;
    this.crustG = (this.crustColor >> 8) & 0xFF;
    this.crustB = this.crustColor & 0xFF;

    this.sesameR = (this.sesameColor >> 16) & 0xFF;
    this.sesameG = (this.sesameColor >> 8) & 0xFF;
    this.sesameB = this.sesameColor & 0xFF;

    this.softR = (this.softColor >> 16) & 0xFF;
    this.softG = (this.softColor >> 8) & 0xFF;
    this.softB = this.softColor & 0xFF;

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
    // inverse() returns null for a singular matrix
    this.inverseTransposeTransform =
        this.inverseObjectTransform == null
            ? new Matrix4()
            : this.inverseObjectTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    tempNormal.set(normal).normalize();

    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);
    boolean isAmbient = tempLightDir.lengthSquared() == 0.0;

    int lightColor = tempLightProps.color;
    double lightR = ((lightColor >> 16) & 0xFF) / 255.0;
    double lightG = ((lightColor >> 8) & 0xFF) / 255.0;
    double lightB = (lightColor & 0xFF) / 255.0;
    double intensity = tempLightProps.intensity;

    tempViewDir.set(viewerPoint).subtract(point).normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    // Object space, so seeds and crust turn with the shape
    objectTransform.transformPoint(point, tempPatternPoint);
    double px = tempPatternPoint.x * patternScale;
    double py = tempPatternPoint.y * patternScale;
    double pz = tempPatternPoint.z * patternScale;

    // Baked crust: pale dough, golden crust and dark molasses patches
    double bake = fbm(px * 3.0, py * 3.0, pz * 3.0);
    double blister = noise(px * 13.0, py * 13.0, pz * 13.0);
    double golden = smoothstep(0.18, 0.55, bake + crispiness * 0.20);
    double dark = smoothstep(0.50, 0.78, bake + (blister - 0.5) * 0.3) * crispiness;

    double cr = mix(softR * 0.96, crustR * 0.92, golden);
    double cg = mix(softG * 0.86, crustG * 0.70, golden);
    double cb = mix(softB * 0.66, crustB * 0.42, golden);
    cr = mix(cr, crustR * 0.55, dark);
    cg = mix(cg, crustG * 0.32, dark);
    cb = mix(cb, crustB * 0.18, dark);

    // Sesame seeds
    double seed = sesame(px, py, pz);
    double e = 0.006;
    double gx, gy, gz;
    double gloss;

    if (seed > 0.0) {
      // Rounded seed, lighter on top
      double top = 0.78 + 0.30 * seed;
      double toast = 1.0 - 0.18 * crispiness * blister;
      cr = sesameR * top * toast;
      cg = sesameG * top * toast;
      cb = sesameB * top * toast * 0.95;
      gx = (sesame(px + e, py, pz) - seed) / e * 0.030;
      gy = (sesame(px, py + e, pz) - seed) / e * 0.030;
      gz = (sesame(px, py, pz + e) - seed) / e * 0.030;
      gloss = 0.45;
    } else {
      double h0 = noise(px * 16.0, py * 16.0, pz * 16.0);
      gx = (noise((px + e) * 16.0, py * 16.0, pz * 16.0) - h0) / e * 0.022;
      gy = (noise(px * 16.0, (py + e) * 16.0, pz * 16.0) - h0) / e * 0.022;
      gz = (noise(px * 16.0, py * 16.0, (pz + e) * 16.0) - h0) / e * 0.022;
      gloss = 0.25 + 0.75 * dark;
    }
    applyBump(tempNormal, gx * bumpStrength, gy * bumpStrength, gz * bumpStrength);

    if (isAmbient) {
      double a = 0.3;
      return pack(cr * a * lightR, cg * a * lightG, cb * a * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);
    double wrap = clamp01((nl + 0.3) / 1.3);
    double diffuse = (0.90 * wrap + 0.05) * intensity;

    double rim = 1.0 - Math.max(0.0, tempNormal.dot(tempViewDir));
    rim = rim * rim * 0.22 * clamp01(intensity) * wrap;

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double specAngle = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double shininess = 60.0 * (1.0 - crispiness * 0.5);
    double specular = Math.pow(specAngle, shininess) * gloss * 0.45 * intensity;

    double r = cr * (diffuse + rim) + 255.0 * specular;
    double g = cg * (diffuse + rim) + 235.0 * specular;
    double b = cb * (diffuse + rim) + 190.0 * specular;

    return pack(r * lightR, g * lightG, b * lightB);
  }

  /**
   * Height of the sesame seed covering the point, 0 where there is none. Each grid cell may hold
   * one flattened, randomly oriented seed.
   */
  private double sesame(double px, double py, double pz) {
    double f = 9.0 / Math.max(0.2, seedSize);
    double x = px * f, y = py * f, z = pz * f;
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double best = 0.0;

    for (int i = -1; i <= 1; i++) {
      for (int j = -1; j <= 1; j++) {
        for (int k = -1; k <= 1; k++) {
          int cx = ix + i, cy = iy + j, cz = iz + k;
          if (hash(cx, cy, cz) > 0.25 + 0.7 * sesameDensity) {
            continue;
          }
          double dx = x - (cx + 0.2 + 0.6 * hash(cy, cz, cx));
          double dy = y - (cy + 0.2 + 0.6 * hash(cz, cx, cy));
          double dz = z - (cz + 0.2 + 0.6 * hash(cx + 17, cy, cz));

          // Random long axis of the seed
          double ax = hash(cx, cy + 31, cz) - 0.5;
          double ay = hash(cx, cy, cz + 47) - 0.5;
          double az = hash(cx + 59, cy, cz) - 0.5;
          double len = Math.sqrt(ax * ax + ay * ay + az * az) + 1.0e-9;
          double along = (dx * ax + dy * ay + dz * az) / len;

          double d2 = dx * dx + dy * dy + dz * dz;
          double q = (d2 - along * along) / (0.27 * 0.27) + along * along / (0.55 * 0.55);
          if (q < 1.0) {
            best = Math.max(best, Math.sqrt(1.0 - q));
          }
        }
      }
    }
    return best;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  @Override
  public double getReflectivity() {
    return 0.05;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.2;
  }

  public int getCrustColor() {
    return crustColor;
  }

  public int getSesameColor() {
    return sesameColor;
  }

  public int getSoftColor() {
    return softColor;
  }

  public double getCrispiness() {
    return crispiness;
  }

  public double getSesameDensity() {
    return sesameDensity;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setSeedSize(double seedSize) {
    this.seedSize = seedSize;
  }

  public double getSeedSize() {
    return this.seedSize;
  }

  public void setBumpStrength(double bumpStrength) {
    this.bumpStrength = bumpStrength;
  }

  public double getBumpStrength() {
    return this.bumpStrength;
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
    sb.append("SimitMaterial simit {\n");
    sb.append("        crustColor = ").append(ColorUtil.toColorString(crustColor)).append(";\n");
    sb.append("        sesameColor = ").append(ColorUtil.toColorString(sesameColor)).append(";\n");
    sb.append("        softColor = ").append(ColorUtil.toColorString(softColor)).append(";\n");
    sb.append("        crispiness = ").append(crispiness).append(";\n");
    sb.append("        sesameDensity = ").append(sesameDensity).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        seedSize = ").append(seedSize).append(";\n");
    sb.append("        bumpStrength = ").append(bumpStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
