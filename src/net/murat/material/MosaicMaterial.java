package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * MosaicMaterial - Procedural mosaic tile with grout pattern. Zero-allocation using packed ARGB
 * integers.
 */
public class MosaicMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double colorVariety = 0.25; // Shade difference between stones
  private double bumpStrength = 1.0; // Surface relief


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private Matrix4 objectTransform = new Matrix4();
  private int baseColorPacked;
  private int tileColorPacked;
  private double tileSize;
  private double groutWidth;
  private double randomness;
  private double transparency;

  // Pre-cached color components
  private int baseR, baseG, baseB;
  private int tileR, tileG, tileB;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempLightDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public MosaicMaterial(
      int baseColor, int tileColor, double tileSize, double groutWidth, double randomness) {
    this.baseColorPacked = baseColor;
    this.tileColorPacked = tileColor;
    this.tileSize = tileSize;
    this.groutWidth = groutWidth;
    this.randomness = randomness;
    this.transparency = 0.0;

    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.tileR = (tileColor >> 16) & 0xFF;
    this.tileG = (tileColor >> 8) & 0xFF;
    this.tileB = tileColor & 0xFF;
  }

  public MosaicMaterial(int baseColor, int tileColor) {
    this(baseColor, tileColor, 0.3, 0.05, 0.2);
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  @Override
  public double getReflectivity() {
    return 0.1;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.3;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.objectTransform = tm == null ? new Matrix4() : tm;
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

    tempObjectNormal.set(tempNormal);
    objectTransform.transformDirection(tempObjectNormal, tempObjectNormal);
    tempObjectNormal.normalize();

    double inv = 1.0 / Math.max(0.02, tileSize);
    // Slightly wavy joints look hand laid
    double wobble = randomness * 0.35;
    double x = px * inv + (noise(py * inv, pz * inv, 0.5) - 0.5) * wobble;
    double y = py * inv + (noise(pz * inv, px * inv, 7.5) - 0.5) * wobble;
    double z = pz * inv + (noise(px * inv, py * inv, 3.5) - 0.5) * wobble;

    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);

    // Surface distance to the nearest joint, a plane parallel to the surface is ignored
    double dx = jointDistance(x - ix, tempObjectNormal.x);
    double dy = jointDistance(y - iy, tempObjectNormal.y);
    double dz = jointDistance(z - iz, tempObjectNormal.z);
    double edge = Math.min(dx, Math.min(dy, dz));
    double tile = smoothstep(groutWidth * 0.8, groutWidth * 1.15 + 0.005, edge);

    // Every stone has its own shade and tilt
    double h1 = hash(ix, iy, iz);
    double h2 = hash(iy + 5, iz, ix);
    double h3 = hash(iz, ix + 11, iy);
    double shade = 1.0 + (h1 - 0.5) * 2.4 * colorVariety;
    double warm = (h2 - 0.5) * colorVariety;
    double speck = 0.92 + 0.16 * noise(px * 40.0, py * 40.0, pz * 40.0);
    double sr = mix(baseR * speck, tileR * shade * (1.0 + warm) + 8.0, tile);
    double sg = mix(baseG * speck, tileG * shade + 8.0, tile);
    double sb = mix(baseB * speck, tileB * shade * (1.0 - warm) + 8.0, tile);

    // Bevel toward the joints plus a random tilt per stone
    double bevel = 1.0 - smoothstep(groutWidth, groutWidth + 0.14, edge);
    double gx = 0.0, gy = 0.0, gz = 0.0;
    if (edge == dx) {
      gx = x - ix < 0.5 ? 1.0 : -1.0;
    } else if (edge == dy) {
      gy = y - iy < 0.5 ? 1.0 : -1.0;
    } else {
      gz = z - iz < 0.5 ? 1.0 : -1.0;
    }
    double k = bevel * 0.7 * tile * bumpStrength;
    double t = 0.22 * tile * bumpStrength;
    applyBump(
        tempNormal,
        gx * k + (h1 - 0.5) * t,
        gy * k + (h2 - 0.5) * t,
        gz * k + (h3 - 0.5) * t);

    if (isAmbient) {
      return pack(sr * intensity * lightR, sg * intensity * lightG, sb * intensity * lightB);
    }

    double diffuse = Math.max(0.0, tempNormal.dot(tempLightDir)) * intensity;
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double spec = Math.pow(nh, 90.0) * 190.0 * tile * intensity;

    return pack(
        (sr * diffuse + spec) * lightR,
        (sg * diffuse + spec) * lightG,
        (sb * diffuse + spec) * lightB);
  }

  private static double jointDistance(double frac, double n) {
    double d = Math.min(frac, 1.0 - frac);
    return d / Math.sqrt(Math.max(0.04, 1.0 - n * n));
  }

  private int clamp(int value) {
    return Math.max(0, Math.min(255, value));
  }

  public int getBaseColorPacked() {
    return baseColorPacked;
  }

  public void setBaseColorPacked(int baseColor) {
    this.baseColorPacked = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
    this.transparency = 0.0;
  }

  public int getTileColorPacked() {
    return tileColorPacked;
  }

  public void setTileColorPacked(int tileColor) {
    this.tileColorPacked = tileColor;
    this.tileR = (tileColor >> 16) & 0xFF;
    this.tileG = (tileColor >> 8) & 0xFF;
    this.tileB = tileColor & 0xFF;
  }

  public double getTileSize() {
    return tileSize;
  }

  public void setTileSize(double tileSize) {
    this.tileSize = tileSize;
  }

  public double getGroutWidth() {
    return groutWidth;
  }

  public void setGroutWidth(double groutWidth) {
    this.groutWidth = groutWidth;
  }

  public double getRandomness() {
    return randomness;
  }

  public void setRandomness(double randomness) {
    this.randomness = randomness;
  }

  public void setColorVariety(double colorVariety) {
    this.colorVariety = colorVariety;
  }

  public double getColorVariety() {
    return this.colorVariety;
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
    sb.append("MosaicMaterial mosaic {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        tileColor = ")
        .append(ColorUtil.toColorString(tileColorPacked))
        .append(";\n");
    sb.append("        tileSize = ").append(tileSize).append(";\n");
    sb.append("        groutWidth = ").append(groutWidth).append(";\n");
    sb.append("        randomness = ").append(randomness).append(";\n");
    sb.append("        colorVariety = ").append(colorVariety).append(";\n");
    sb.append("        bumpStrength = ").append(bumpStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
