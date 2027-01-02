package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class BrunostCheeseMaterial implements Material {
  private final int cheeseColorPacked;
  private final int caramelColorPacked;
  private final double caramelAmount;
  private Matrix4 objectTransform;

  // Pre-computed inverse matrix to eliminate dynamic CPU overhead inside tight loops
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-allocated static immutable constants to prevent dynamic garbage array/object polling
  private static final int SPECULAR_TINT = 0xFFFFEC8B;
  private static final int CONST_WHITE = 0xFFFFFFFF;

  private final double ambientCoeff = 0.5;
  private final double diffuseCoeff = 0.9;
  private final double specularCoeff = 0.25;
  private final double shininess = 30.0;
  private final double reflectivity = 0.15;
  private final double ior = 1.55;
  private final double transparency = 0.0;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public BrunostCheeseMaterial() {
    this(0xFFD2691E, 0xFF8B4513, 0.4);
  }

  public BrunostCheeseMaterial(int cheeseColor, int caramelColor, double caramelAmount) {
    this.cheeseColorPacked = cheeseColor;
    this.caramelColorPacked = caramelColor;
    this.caramelAmount = Math.max(0.0, Math.min(1.0, caramelAmount));
    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    // The engine already passes the INVERSE object transform (world space -> object space),
    // so it must not be inverted again, otherwise the pattern moves against the shape.
    if (tm == null) tm = new Matrix4();
    Matrix4 forward = tm.inverse();
    this.objectTransform = (forward != null) ? forward : new Matrix4();
    this.inverseTransform = tm;
    // World space -> object space for normals
    Matrix4 normalMatrix = tm.inverseTransposeForNormal();
    this.inverseTransposeTransform = (normalMatrix != null) ? normalMatrix : new Matrix4();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    // 1. Transform to local space - ZERO ALLOCATION
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // 2. Transform normal - ZERO ALLOCATION (FIXED!)
    inverseTransposeTransform.transformDirection(worldNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    // 3. Calculate cheese texture using tempLocalPoint
    int surfaceColor = calculateCheeseTexture(tempLocalPoint);

    // Lighting is calculated in world space, so switch back to the world space normal
    tempLocalNormal.set(worldNormal);
    tempLocalNormal.normalize();

    // 4. Get light properties - ZERO ALLOCATION (FIXED!)
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);

    // 5. Ambient
    int ambient = ColorUtil.multiplyColors(surfaceColor, tempLightProps.color, ambientCoeff);

    if (light instanceof MuratAmbientLight) {
      return ambient;
    }

    // 6. Light direction - ZERO ALLOCATION
    tempLightDir.set(tempLightProps.direction);

    // 7. Diffuse
    double NdotL = Math.max(0.0, tempLocalNormal.dot(tempLightDir));
    int diffuse =
        ColorUtil.multiplyColors(
            surfaceColor, tempLightProps.color, diffuseCoeff * NdotL * tempLightProps.intensity);

    // 8. View direction - ZERO ALLOCATION
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 9. Reflection direction - ZERO ALLOCATION
    tempReflectDir.set(tempLightDir);
    tempReflectDir.negate();
    tempReflectDir.reflect(tempLocalNormal, tempReflectDir);

    // 10. Specular
    double RdotV = Math.max(0.0, tempReflectDir.dot(tempViewDir));
    double specFactor = Math.pow(RdotV, shininess) * tempLightProps.intensity;

    int specular =
        ColorUtil.multiplyColors(SPECULAR_TINT, tempLightProps.color, specularCoeff * specFactor);

    return ColorUtil.combineColors(ambient, diffuse, specular);
  }

  /**
   * Solid (3D) brown cheese texture, so it wraps any shape without seams: creamy body, domain
   * warped caramel marbling, thin caramel ribbons, slicer streaks, pinholes and sugar crystals.
   */
  private int calculateCheeseTexture(Point3 point) {
    double x = point.x;
    double y = point.y;
    double z = point.z;

    // Domain warping: bend the coordinates with noise to get flowing, poured caramel shapes
    double wx = fbm(x * 1.3 + 11.3, y * 1.3 + 2.9, z * 1.3 + 7.1, 2) - 0.5;
    double wy = fbm(x * 1.3 + 41.7, y * 1.3 + 17.5, z * 1.3 + 3.3, 2) - 0.5;
    double wz = fbm(x * 1.3 + 5.9, y * 1.3 + 31.1, z * 1.3 + 23.7, 2) - 0.5;
    double sx = x * 1.8 + wx * 2.4;
    double sy = y * 1.8 + wy * 2.4;
    double sz = z * 1.8 + wz * 2.4;

    // 1. Creamy body with soft tonal clouds
    double cloud = fbm(x * 3.5 + 19.1, y * 3.5 + 47.3, z * 3.5 + 13.9, 3);
    double bodyTone = 0.88 + 0.26 * cloud;
    double r = ((cheeseColorPacked >> 16) & 0xFF) * bodyTone;
    double g = ((cheeseColorPacked >> 8) & 0xFF) * bodyTone;
    double b = (cheeseColorPacked & 0xFF) * bodyTone;

    int caramelR = (caramelColorPacked >> 16) & 0xFF;
    int caramelG = (caramelColorPacked >> 8) & 0xFF;
    int caramelB = caramelColorPacked & 0xFF;

    // 2. Caramel marbling: caramelAmount controls how much of the surface is covered
    double presence = Math.min(1.0, caramelAmount * 10.0);
    double marble = fbm(sx, sy, sz, 3);
    double threshold = 0.5 + (caramelAmount - 0.5) * 0.55;
    double cover = (1.0 - smoothstep(threshold - 0.10, threshold + 0.10, marble)) * presence;
    // The thicker the caramel, the darker it gets
    double depth = 1.0 - 0.30 * (1.0 - smoothstep(threshold - 0.22, threshold, marble));
    r = lerp(r, caramelR * depth, cover);
    g = lerp(g, caramelG * depth, cover);
    b = lerp(b, caramelB * depth, cover);

    // 3. Thin ribbons: ridged noise gives narrow winding lines
    double ridgeNoise = fbm(sx * 1.1 + 8.2, sy * 1.1 + 27.4, sz * 1.1 + 55.6, 2);
    double ridge = 1.0 - Math.abs(2.0 * ridgeNoise - 1.0);
    double ribbon = smoothstep(0.88, 1.0, ridge) * 0.40 * presence;
    r = lerp(r, caramelR * 0.62, ribbon);
    g = lerp(g, caramelG * 0.62, ribbon);
    b = lerp(b, caramelB * 0.62, ribbon);

    // 4. Cheese slicer streaks: noise stretched along one direction
    double streak = valueNoise(x * 1.5 + 3.7, (y + 0.35 * x) * 22.0, z * 6.0 + 9.4);
    double streakTone = 0.95 + 0.10 * streak;
    r *= streakTone;
    g *= streakTone;
    b *= streakTone;

    // 5. Pinholes: dark center with a thin bright lip
    double hole = speckle(x * 9.0, y * 9.0, z * 9.0, 101, 0.35, 0.14, 0.28);
    if (hole < 1.35) {
      double inside = 1.0 - smoothstep(0.65, 1.0, hole);
      double lip = smoothstep(0.8, 1.05, hole) * (1.0 - smoothstep(1.05, 1.35, hole));
      double holeTone = 1.0 - 0.38 * inside + 0.14 * lip;
      r *= holeTone;
      g *= holeTone;
      b *= holeTone;
    }

    // 6. Sugar crystals: tiny warm sparkles
    double crystal = speckle(x * 24.0, y * 24.0, z * 24.0, 577, 0.10, 0.14, 0.26);
    if (crystal < 1.0) {
      double glint = (1.0 - smoothstep(0.3, 1.0, crystal)) * 0.45;
      r = lerp(r, (CONST_WHITE >> 16) & 0xFF, glint);
      g = lerp(g, ((CONST_WHITE >> 8) & 0xFF) * 0.92, glint);
      b = lerp(b, (CONST_WHITE & 0xFF) * 0.70, glint);
    }

    return 0xFF000000 | (toChannel(r) << 16) | (toChannel(g) << 8) | toChannel(b);
  }

  /**
   * At most one spherical speckle per integer cell. Returns the distance to its center divided by
   * its radius, or 2.0 when the cell is empty. The speckle stays inside its own cell, so no
   * neighbor search is needed.
   */
  private static double speckle(
      double x, double y, double z, int seed, double probability, double minR, double maxR) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    if (hash(ix + seed, iy, iz) >= probability) {
      return 2.0;
    }
    double dx = x - ix - (0.35 + 0.30 * hash(ix, iy + seed, iz));
    double dy = y - iy - (0.35 + 0.30 * hash(ix, iy, iz + seed));
    double dz = z - iz - (0.35 + 0.30 * hash(ix + seed, iy + seed, iz));
    double radius = minR + (maxR - minR) * hash(ix, iy + seed, iz + seed);
    return Math.sqrt(dx * dx + dy * dy + dz * dz) / radius;
  }

  /** Fractal sum of value noise, normalized to [0, 1]. */
  private static double fbm(double x, double y, double z, int octaves) {
    double sum = 0.0;
    double amplitude = 0.5;
    double total = 0.0;
    for (int i = 0; i < octaves; i++) {
      sum += amplitude * valueNoise(x, y, z);
      total += amplitude;
      amplitude *= 0.5;
      x = x * 2.03 + 1.7;
      y = y * 2.03 + 9.2;
      z = z * 2.03 + 5.4;
    }
    return sum / total;
  }

  /** Trilinear value noise with quintic fade, in [0, 1]. */
  private static double valueNoise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double fx = fade(x - ix);
    double fy = fade(y - iy);
    double fz = fade(z - iz);

    double x00 = lerp(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
    double x10 = lerp(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
    double x01 = lerp(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
    double x11 = lerp(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);

    return lerp(lerp(x00, x10, fy), lerp(x01, x11, fy), fz);
  }

  /** Pseudo random value in [0, 1] for an integer cell. */
  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1442695041;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= h >>> 16;
    return (h & 0xFFFF) / 65535.0;
  }

  private static double fade(double t) {
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
  }

  private static double lerp(double a, double b, double t) {
    return a + (b - a) * t;
  }

  private static double smoothstep(double low, double high, double value) {
    double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
    return t * t * (3.0 - 2.0 * t);
  }

  private static int toChannel(double value) {
    return value <= 0.0 ? 0 : (value >= 255.0 ? 255 : (int) (value + 0.5));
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
    sb.append("BrunostCheeseMaterial brunost {\n");
    sb.append("        cheeseColor = ")
        .append(ColorUtil.toColorString(cheeseColorPacked))
        .append(";\n");
    sb.append("        caramelColor = ")
        .append(ColorUtil.toColorString(caramelColorPacked))
        .append(";\n");
    sb.append("        caramelAmount = ").append(caramelAmount).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
