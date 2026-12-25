package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * WoodGrainMaterial - Procedural wood grain texture. Zero-allocation using packed ARGB integers.
 */
public class WoodGrainMaterial implements Material {
  private final int woodColorPacked;
  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pattern tuning: the trunk runs along the local X axis
  private static final double RING_FREQUENCY = 7.0; // growth rings per object unit
  private static final double TRUNK_Y = -1.35; // trunk center, placed below the object
  private static final double TRUNK_Z = 0.15;
  private static final double KNOT_SCALE = 1.3; // knot cells per object unit
  private static final double KNOT_DENSITY = 0.22; // chance of a knot in a cell

  // Pre-cached color components
  private final int woodR, woodG, woodB;

  private final double ambientCoefficient = 0.4;
  private final double diffuseCoefficient = 0.8;
  private final double specularCoefficient = 0.1;
  private final double shininess = 20.0;
  private final double reflectivity = 0.05;
  private final double ior = 1.0;
  private final double transparency = 0.0;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public WoodGrainMaterial() {
    this.woodColorPacked = 0xFF8B4513;
    this.woodR = 139;
    this.woodG = 69;
    this.woodB = 19;
    this.objectInverseTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  public WoodGrainMaterial(int woodColor) {
    this.woodColorPacked = woodColor;
    this.woodR = (woodColor >> 16) & 0xFF;
    this.woodG = (woodColor >> 8) & 0xFF;
    this.woodB = woodColor & 0xFF;
    this.objectInverseTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm.inverse();
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    if (objectInverseTransform == null) {
      return 0xFF000000;
    }

    // 1. Transform to local space
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // 2. World space normal (lighting is done in world space)
    tempTransformedNormal.set(worldNormal);
    tempTransformedNormal.normalize();
    tempLocalNormal.set(tempTransformedNormal);

    // 3. Wood grain pattern
    double x = tempLocalPoint.x;
    double y = tempLocalPoint.y;
    double z = tempLocalPoint.z;

    // A real trunk is never straight: the center and the rings wander
    double wander = noise(x * 0.9, y * 1.1, z * 1.1) - 0.5;
    double ripple = noise(x * 2.6, y * 5.0, z * 5.0) - 0.5;
    double dy = y - TRUNK_Y + 0.22 * Math.sin(x * 1.3) + 0.16 * x;
    double dz = z - TRUNK_Z + 0.20 * Math.sin(x * 0.8 + 2.0) + 0.14 * x;
    double radius = Math.sqrt(dy * dy + dz * dz) + 0.30 * wander + 0.045 * ripple;

    // Knots bend the rings around them
    double knot = knotStrength(x, y, z);
    radius += 0.22 * knot * knot;

    // Each growth ring darkens slowly (latewood) and then ends sharply
    double rings = radius * RING_FREQUENCY;
    double ringIndex = Math.floor(rings);
    double t = rings - ringIndex;
    double late = smoothStep(0.45, 0.88, t) * (1.0 - smoothStep(0.90, 1.0, t));
    double yearTone = noise(ringIndex * 7.31 + 0.5, 0.5, 0.5); // wide and narrow years differ

    // Long fibers and tiny pores stretched along the trunk
    double fiber = noise(x * 2.0, y * 38.0, z * 38.0);
    double pore = smoothStep(0.66, 0.86, noise(x * 11.0, y * 75.0, z * 75.0));

    double woodDarkness =
        1.18
            + 0.16 * (yearTone - 0.5)
            + 0.26 * (fiber - 0.5)
            - 0.62 * late
            - 0.20 * pore * (0.4 + late);

    // Dark heart of a knot with its own small rings
    if (knot > 0.0) {
      double core = smoothStep(0.28, 0.6, knot);
      double knotRing = 0.5 + 0.5 * Math.sin(knot * 26.0);
      woodDarkness = woodDarkness * (1.0 - core) + (0.34 + 0.22 * knotRing) * core;
    }

    // Latewood is a little redder, earlywood a little more golden
    double warm = 1.0 - late;
    int surfR = (int) (woodR * woodDarkness + 14.0 * warm);
    int surfG = (int) (woodG * woodDarkness + 9.0 * warm);
    int surfB = (int) (woodB * woodDarkness);
    surfR = clamp(surfR);
    surfG = clamp(surfG);
    surfB = clamp(surfB);
    int surfaceColor = (0xFF000000 | (surfR << 16) | (surfG << 8) | surfB);

    // 4. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // 5. Ambient check
    if (light instanceof MuratAmbientLight) {
      int r = (int) (surfR * ambientCoefficient * lightR / 255.0 * intensity);
      int g = (int) (surfG * ambientCoefficient * lightG / 255.0 * intensity);
      int b = (int) (surfB * ambientCoefficient * lightB / 255.0 * intensity);
      r = clamp(r);
      g = clamp(g);
      b = clamp(b);
      return (0xFF000000 | (r << 16) | (g << 8) | b);
    }

    // 6. Diffuse
    double NdotL = Math.max(0.0, tempLocalNormal.dot(tempLightDir));
    double diffFactor = diffuseCoefficient * NdotL * intensity;
    int diffR = (int) (surfR * diffFactor * lightR / 255.0);
    int diffG = (int) (surfG * diffFactor * lightG / 255.0);
    int diffB = (int) (surfB * diffFactor * lightB / 255.0);

    // 7. Ambient
    int ambR = (int) (surfR * ambientCoefficient * lightR / 255.0 * intensity);
    int ambG = (int) (surfG * ambientCoefficient * lightG / 255.0 * intensity);
    int ambB = (int) (surfB * ambientCoefficient * lightB / 255.0 * intensity);

    // 8. Combine
    int r = ambR + diffR;
    int g = ambG + diffG;
    int b = ambB + diffB;

    // 9. Soft varnish highlight, weaker on the dark latewood
    if (NdotL > 0.0) {
      double vx = viewerPos.x - worldPoint.x;
      double vy = viewerPos.y - worldPoint.y;
      double vz = viewerPos.z - worldPoint.z;
      double invV = 1.0 / Math.max(1.0e-12, Math.sqrt(vx * vx + vy * vy + vz * vz));
      double hx = tempLightDir.x + vx * invV;
      double hy = tempLightDir.y + vy * invV;
      double hz = tempLightDir.z + vz * invV;
      double invH = 1.0 / Math.max(1.0e-12, Math.sqrt(hx * hx + hy * hy + hz * hz));
      double NdotH =
          Math.max(
              0.0,
              (tempLocalNormal.x * hx + tempLocalNormal.y * hy + tempLocalNormal.z * hz) * invH);
      double specular =
          specularCoefficient * Math.pow(NdotH, shininess) * intensity * (1.0 - 0.5 * late);

      r += (int) (specular * lightR);
      g += (int) (specular * lightG);
      b += (int) (specular * lightB);
    }

    r = clamp(r);
    g = clamp(g);
    b = clamp(b);

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  /** Returns 0 away from knots and rises to 1 at a knot center. Knots are elongated along X. */
  private static double knotStrength(double x, double y, double z) {
    // Half cell offset, so that the common planes (coordinate 0) cross the cell centers
    double sx = x * KNOT_SCALE * 0.6 + 0.5;
    double sy = y * KNOT_SCALE + 0.5;
    double sz = z * KNOT_SCALE + 0.5;
    int ix = (int) Math.floor(sx);
    int iy = (int) Math.floor(sy);
    int iz = (int) Math.floor(sz);

    if (hash(ix + 31, iy, iz) >= KNOT_DENSITY) {
      return 0.0;
    }

    // Slightly jittered center, small enough to keep the knot inside its cell
    double dx = sx - ix - 0.5 - 0.2 * (hash(ix, iy + 17, iz) - 0.5);
    double dy = sy - iy - 0.5 - 0.2 * (hash(ix, iy, iz + 23) - 0.5);
    double dz = sz - iz - 0.5 - 0.2 * (hash(ix + 5, iy + 7, iz) - 0.5);
    return Math.max(0.0, 1.0 - Math.sqrt(dx * dx + dy * dy + dz * dz) / 0.40);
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

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("WoodGrainMaterial wood {\n");
    sb.append("        woodColor = ")
        .append(ColorUtil.toColorString(woodColorPacked))
        .append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
