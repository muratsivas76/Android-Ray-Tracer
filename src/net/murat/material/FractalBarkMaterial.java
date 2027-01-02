package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * FractalBarkMaterial - Tree bark with fractal noise pattern. Zero-allocation using packed ARGB
 * integers.
 *
 * <p>Strengthening notes: 1. The pattern is real fractal (fBm) value noise now, stretched along
 * the local y axis so the furrows run along the trunk. 2. The surface normal is perturbed by the
 * noise gradient (bump), so the furrows catch the light. 3. Diffuse lighting uses the WORLD normal
 * (it used the local normal with a world light direction, which was wrong for rotated objects). 4.
 * Colors are parameters (darkColor in the crevices, lightColor on the ridges). 5. roughness has a
 * setter and is written by toString() together with the new parameters.
 */
public class FractalBarkMaterial implements Material {
  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  /** Transpose of the world-to-local matrix: takes a local gradient to world space. */
  private Matrix4 transposeOfInverse;

  private double roughness;
  private double reflectivity;

  /** Number of noise cells per local unit (x and z). */
  private double noiseScale = 12.0;

  /** How much longer the furrows are than they are wide (along local y). */
  private double furrowStretch = 4.0;

  /** Noise octaves, 1..6. More = finer detail, slower. */
  private int octaves = 4;

  /** Bump strength, 0 = flat (no extra noise samples), multiplied by roughness. */
  private double bumpStrength = 0.6;

  /** Color in the crevices. */
  private int darkColor = 0xFF644628;

  /** Color on the ridges. */
  private int lightColor = 0xFFC8783C;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempWorldNormal = new Vector3();
  private final Vector3 tempLocalGrad = new Vector3();
  private final Vector3 tempWorldGrad = new Vector3();
  private final Vector3 tempBumped = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public FractalBarkMaterial(Matrix4 objectInverseTransform) {
    this(objectInverseTransform, 0.7);
  }

  public FractalBarkMaterial(Matrix4 objectInverseTransform, double roughness) {
    applyTransform(objectInverseTransform != null ? objectInverseTransform : new Matrix4());
    this.roughness = clamp(roughness, 0.0, 1.0);
    this.reflectivity = clamp(0.1 * this.roughness, 0.0, 1.0);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    applyTransform(tm);
  }

  private void applyTransform(Matrix4 tm) {
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
    this.transposeOfInverse = tm.transpose();
  }

  // ===== NOISE (integer hash, no allocation) =====

  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= (h >>> 16);
    return (h & 0x7FFFFFFF) / 2147483647.0;
  }

  private static double valueNoise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double tx = x - ix;
    double ty = y - iy;
    double tz = z - iz;
    tx = tx * tx * (3.0 - 2.0 * tx);
    ty = ty * ty * (3.0 - 2.0 * ty);
    tz = tz * tz * (3.0 - 2.0 * tz);

    double c00 = hash(ix, iy, iz) + (hash(ix + 1, iy, iz) - hash(ix, iy, iz)) * tx;
    double c10 = hash(ix, iy + 1, iz) + (hash(ix + 1, iy + 1, iz) - hash(ix, iy + 1, iz)) * tx;
    double c01 = hash(ix, iy, iz + 1) + (hash(ix + 1, iy, iz + 1) - hash(ix, iy, iz + 1)) * tx;
    double c11 =
        hash(ix, iy + 1, iz + 1)
            + (hash(ix + 1, iy + 1, iz + 1) - hash(ix, iy + 1, iz + 1)) * tx;
    double c0 = c00 + (c10 - c00) * ty;
    double c1 = c01 + (c11 - c01) * ty;
    return c0 + (c1 - c0) * tz;
  }

  /** Bark pattern between 0.0 (crevice) and 1.0 (ridge) at a local point. */
  private double barkValue(double x, double y, double z) {
    double fx = x * noiseScale;
    double fy = y * noiseScale / furrowStretch;
    double fz = z * noiseScale;
    double sum = 0.0;
    double amp = 1.0;
    double norm = 0.0;
    for (int i = 0; i < octaves; i++) {
      sum += amp * valueNoise(fx, fy, fz);
      norm += amp;
      amp *= 0.5;
      fx *= 2.03;
      fy *= 2.03;
      fz *= 2.03;
    }
    double v = sum / norm;
    // More contrast, then a smooth step so ridges and crevices separate.
    v = clamp((v - 0.5) * 1.9 + 0.5, 0.0, 1.0);
    return v * v * (3.0 - 2.0 * v);
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    // 1. Transform to local space - ZERO ALLOCATION
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);
    double px = tempLocalPoint.x;
    double py = tempLocalPoint.y;
    double pz = tempLocalPoint.z;

    // 2. Fractal pattern
    double n = barkValue(px, py, pz);

    // 3. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);
    double intensity = tempLightProps.intensity;
    int lightColorPacked = tempLightProps.color;

    // 4. Base color between crevice and ridge color
    int dr = (darkColor >> 16) & 0xFF;
    int dg = (darkColor >> 8) & 0xFF;
    int db = darkColor & 0xFF;
    int lr = (lightColor >> 16) & 0xFF;
    int lg = (lightColor >> 8) & 0xFF;
    int lb = lightColor & 0xFF;
    int baseR = clamp((int) (dr + (lr - dr) * n), 0, 255);
    int baseG = clamp((int) (dg + (lg - dg) * n), 0, 255);
    int baseB = clamp((int) (db + (lb - db) * n), 0, 255);

    // 5. Ambient check
    if (light instanceof MuratAmbientLight) {
      int r = clamp((int) (baseR * 0.5 * intensity), 0, 255);
      int g = clamp((int) (baseG * 0.5 * intensity), 0, 255);
      int b = clamp((int) (baseB * 0.5 * intensity), 0, 255);
      return (0xFF000000 | (r << 16) | (g << 8) | b);
    }

    // 6. Extract light channels
    int lightR = (lightColorPacked >> 16) & 0xFF;
    int lightG = (lightColorPacked >> 8) & 0xFF;
    int lightB = lightColorPacked & 0xFF;

    // 7. World normal, perturbed by the noise gradient
    tempWorldNormal.set(worldNormal).normalize();
    double bump = bumpStrength * roughness;
    double ndotl;
    if (bump > 0.0) {
      double h = 0.3 / noiseScale; // step in local units, about a third of a cell
      double hy = h * furrowStretch;
      tempLocalGrad.x = (barkValue(px + h, py, pz) - n) / h;
      tempLocalGrad.y = (barkValue(px, py + hy, pz) - n) / hy;
      tempLocalGrad.z = (barkValue(px, py, pz + h) - n) / h;
      transposeOfInverse.transformDirection(tempLocalGrad, tempWorldGrad);

      double gdn =
          tempWorldGrad.x * tempWorldNormal.x
              + tempWorldGrad.y * tempWorldNormal.y
              + tempWorldGrad.z * tempWorldNormal.z;
      double s = bump / noiseScale;
      tempBumped.x = tempWorldNormal.x - s * (tempWorldGrad.x - gdn * tempWorldNormal.x);
      tempBumped.y = tempWorldNormal.y - s * (tempWorldGrad.y - gdn * tempWorldNormal.y);
      tempBumped.z = tempWorldNormal.z - s * (tempWorldGrad.z - gdn * tempWorldNormal.z);
      tempBumped.normalize();
      ndotl = tempBumped.dot(tempLightDir);
    } else {
      ndotl = tempWorldNormal.dot(tempLightDir);
    }

    // 8. Diffuse lighting: N . L
    double NdotL = clamp(ndotl, 0.1, 1.0);
    double lightingFactor = NdotL * intensity;

    // 9. Apply lighting with light color
    int finalR = clamp((int) (baseR * lightingFactor * lightR / 255.0), 0, 255);
    int finalG = clamp((int) (baseG * lightingFactor * lightG / 255.0), 0, 255);
    int finalB = clamp((int) (baseB * lightingFactor * lightB / 255.0), 0, 255);

    return (0xFF000000 | (finalR << 16) | (finalG << 8) | finalB);
  }

  // Helper clamp methods
  private static double clamp(double value, double min, double max) {
    return value > max ? max : (value < min ? min : value);
  }

  private static int clamp(int value, int min, int max) {
    return value > max ? max : (value < min ? min : value);
  }

  // ===== SETTERS/GETTERS =====

  public double getRoughness() {
    return roughness;
  }

  public void setRoughness(double roughness) {
    this.roughness = clamp(roughness, 0.0, 1.0);
    this.reflectivity = clamp(0.1 * this.roughness, 0.0, 1.0);
  }

  public double getNoiseScale() {
    return noiseScale;
  }

  public void setNoiseScale(double noiseScale) {
    this.noiseScale = clamp(noiseScale, 1.0, 200.0);
  }

  public double getFurrowStretch() {
    return furrowStretch;
  }

  public void setFurrowStretch(double furrowStretch) {
    this.furrowStretch = clamp(furrowStretch, 0.25, 20.0);
  }

  public int getOctaves() {
    return octaves;
  }

  public void setOctaves(int octaves) {
    this.octaves = clamp(octaves, 1, 6);
  }

  public double getBumpStrength() {
    return bumpStrength;
  }

  public void setBumpStrength(double bumpStrength) {
    this.bumpStrength = clamp(bumpStrength, 0.0, 3.0);
  }

  public int getDarkColor() {
    return darkColor;
  }

  public void setDarkColor(int darkColor) {
    this.darkColor = darkColor;
  }

  public int getLightColor() {
    return lightColor;
  }

  public void setLightColor(int lightColor) {
    this.lightColor = lightColor;
  }

  @Override
  public double getReflectivity() {
    return reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.2;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("FractalBarkMaterial fbark {\n");
    sb.append("        roughness = ").append(roughness).append(";\n");
    sb.append("        noiseScale = ").append(noiseScale).append(";\n");
    sb.append("        furrowStretch = ").append(furrowStretch).append(";\n");
    sb.append("        octaves = ").append(octaves).append(";\n");
    sb.append("        bumpStrength = ").append(bumpStrength).append(";\n");
    sb.append("        darkColor = ").append(ColorUtil.toColorString(darkColor)).append(";\n");
    sb.append("        lightColor = ").append(ColorUtil.toColorString(lightColor)).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
