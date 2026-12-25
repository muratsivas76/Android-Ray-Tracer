package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * MarbleMaterial - polished natural marble. A warped main vein system, a finer secondary vein
 * system, soft cloudy mottling of the stone, tiny crystal grain and a polished highlight. The
 * pattern lives in object space, so it follows translate / rotate / scale of the shape. Zero
 * allocation while shading.
 *
 * <p>The setObjectTransform matrix is the inverse (world to object) transform, like for the other
 * materials.
 */
public class MarbleMaterial implements Material {

  // ===== PROPERTIES =====
  private int baseColorPacked;
  private int veinColorPacked;
  private int specularColorPacked;
  private double scale;
  private double veinDensity;
  private double turbulence;

  private double ambientCoefficient;
  private double diffuseCoefficient;
  private double specularCoefficient;
  private double shininess;
  private double reflectivity;
  private double ior;
  private double transparency;

  // New properties
  private double fineVeins = 0.35;
  private double cloudiness = 0.35;
  private double grain = 0.15;

  // ===== CACHED COMPONENTS =====
  private int baseR, baseG, baseB;
  private int veinR, veinG, veinB;
  private int specR, specG, specB;

  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  // ===== PERMUTATION TABLE FOR GRADIENT NOISE =====
  private static final int[] PERM = new int[512];

  static {
    int[] p = new int[256];
    for (int i = 0; i < 256; i++) {
      p[i] = i;
    }
    long state = 0x2545F4914F6CDD1DL;
    for (int i = 255; i > 0; i--) {
      state ^= state << 13;
      state ^= state >>> 7;
      state ^= state << 17;
      int j = (int) ((state >>> 11) % (i + 1));
      int tmp = p[i];
      p[i] = p[j];
      p[j] = tmp;
    }
    for (int i = 0; i < 512; i++) {
      PERM[i] = p[i & 255];
    }
  }

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  public MarbleMaterial(
      int baseColor,
      int veinColor,
      double scale,
      double veinDensity,
      double turbulence,
      double ambientCoefficient,
      double diffuseCoefficient,
      double specularCoefficient,
      double shininess,
      double reflectivity,
      double ior,
      double transparency,
      Matrix4 objectInverseTransform) {

    this.baseColorPacked = baseColor;
    this.veinColorPacked = veinColor;
    this.specularColorPacked = 0xFFF0F0FF;
    this.scale = scale;
    this.veinDensity = Math.max(0, Math.min(1, veinDensity));
    this.turbulence = Math.max(0, Math.min(1, turbulence));
    this.objectInverseTransform =
        objectInverseTransform != null ? objectInverseTransform : new Matrix4();
    this.inverseTransposeTransform = this.objectInverseTransform.inverseTransposeForNormal();

    this.ambientCoefficient = ambientCoefficient;
    this.diffuseCoefficient = diffuseCoefficient;
    this.specularCoefficient = specularCoefficient;
    this.shininess = shininess;
    this.reflectivity = reflectivity;
    this.ior = ior;
    this.transparency = transparency;
    updateComponents();
  }

  public MarbleMaterial(
      int baseColor,
      int veinColor,
      double scale,
      double veinDensity,
      double turbulence,
      Matrix4 objectInverseTransform) {
    this(
        baseColor,
        veinColor,
        scale,
        veinDensity,
        turbulence,
        0.1,
        0.7,
        0.2,
        50.0,
        0.15,
        1.5,
        0.05,
        objectInverseTransform);
  }

  private void updateComponents() {
    baseR = (baseColorPacked >> 16) & 0xFF;
    baseG = (baseColorPacked >> 8) & 0xFF;
    baseB = baseColorPacked & 0xFF;
    veinR = (veinColorPacked >> 16) & 0xFF;
    veinG = (veinColorPacked >> 8) & 0xFF;
    veinB = veinColorPacked & 0xFF;
    specR = (specularColorPacked >> 16) & 0xFF;
    specG = (specularColorPacked >> 8) & 0xFF;
    specB = specularColorPacked & 0xFF;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  // =========================================================================
  // NOISE
  // =========================================================================

  private static double fade(double t) {
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
  }

  private static double lerp(double t, double a, double b) {
    return a + t * (b - a);
  }

  private static double grad(int hash, double x, double y, double z) {
    int h = hash & 15;
    double u = h < 8 ? x : y;
    double v = h < 4 ? y : (h == 12 || h == 14 ? x : z);
    return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
  }

  /** Classic 3D gradient noise, result roughly in [-1, 1]. */
  private static double noise(double x, double y, double z) {
    double fx = Math.floor(x);
    double fy = Math.floor(y);
    double fz = Math.floor(z);
    int xi = (int) fx & 255;
    int yi = (int) fy & 255;
    int zi = (int) fz & 255;
    x -= fx;
    y -= fy;
    z -= fz;
    double u = fade(x);
    double v = fade(y);
    double w = fade(z);

    int a = PERM[xi] + yi;
    int aa = PERM[a] + zi;
    int ab = PERM[a + 1] + zi;
    int b = PERM[xi + 1] + yi;
    int ba = PERM[b] + zi;
    int bb = PERM[b + 1] + zi;

    return lerp(
        w,
        lerp(
            v,
            lerp(u, grad(PERM[aa], x, y, z), grad(PERM[ba], x - 1, y, z)),
            lerp(u, grad(PERM[ab], x, y - 1, z), grad(PERM[bb], x - 1, y - 1, z))),
        lerp(
            v,
            lerp(u, grad(PERM[aa + 1], x, y, z - 1), grad(PERM[ba + 1], x - 1, y, z - 1)),
            lerp(
                u, grad(PERM[ab + 1], x, y - 1, z - 1), grad(PERM[bb + 1], x - 1, y - 1, z - 1))));
  }

  /** Sum of absolute noise values (turbulence), roughly in [0, 0.9]. */
  private static double turb(double x, double y, double z) {
    return Math.abs(noise(x, y, z)) * 0.5
        + Math.abs(noise(x * 2.0, y * 2.0, z * 2.0)) * 0.25
        + Math.abs(noise(x * 4.0, y * 4.0, z * 4.0)) * 0.125;
  }

  private static int hashCell(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1274126177;
    return h ^ (h >>> 16);
  }

  // =========================================================================
  // MARBLE PATTERN
  // =========================================================================

  private int getMarbleColor(Point3 lp) {
    double x = lp.x * scale;
    double y = lp.y * scale;
    double z = lp.z * scale;

    // Main vein system: sine lines along a diagonal, warped by turbulence
    double warp = turb(x * 0.7, y * 0.7, z * 0.7) * (turbulence * 6.0 + 0.3) * 2.0;
    double s = x + 0.45 * y + 0.25 * z;
    double line = 1.0 - Math.abs(Math.sin(s * 1.1 + warp));
    double sharp = 2.0 + veinDensity * 10.0;
    double main = Math.pow(line, sharp);

    // Secondary fine veins crossing the main ones
    double warp2 = noise(x * 1.7 + 5.2, y * 1.7, z * 1.7 - 3.1) * 2.2;
    double s2 = -0.35 * x + y + 0.5 * z;
    double line2 = 1.0 - Math.abs(Math.sin(s2 * 3.4 + warp2 + warp * 0.5));
    double fine = Math.pow(line2, 14.0) * fineVeins;

    double vein = main * 0.95 + fine * 0.55;
    if (vein > 1.0) vein = 1.0;

    // Cloudy mottling of the base stone
    double cloud = noise(x * 0.45 + 11.7, y * 0.45, z * 0.45 + 4.3) * cloudiness * 0.16;

    // Crystal grain, cheap cell hash
    double g =
        ((hashCell((int) Math.floor(x * 40.0), (int) Math.floor(y * 40.0), (int) Math.floor(z * 40.0))
                    & 255)
                / 255.0
            - 0.5)
            * grain
            * 0.10;

    double mod = 1.0 + cloud + g;
    double r = (baseR + (veinR - baseR) * vein) * mod;
    double gg = (baseG + (veinG - baseG) * vein) * mod;
    double b = (baseB + (veinB - baseB) * vein) * mod;

    int ri = r > 255 ? 255 : (r < 0 ? 0 : (int) r);
    int gi = gg > 255 ? 255 : (gg < 0 ? 0 : (int) gg);
    int bi = b > 255 ? 255 : (b < 0 ? 0 : (int) b);
    return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
  }

  // =========================================================================
  // SHADING
  // =========================================================================

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    if (objectInverseTransform == null) {
      return 0xFF000000;
    }

    // Pattern lookup in object space
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);
    int marbleColor = getMarbleColor(tempLocalPoint);
    int marbleR = (marbleColor >> 16) & 0xFF;
    int marbleG = (marbleColor >> 8) & 0xFF;
    int marbleB = marbleColor & 0xFF;

    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    int lightColor = tempLightProps.color;
    double intensity = tempLightProps.intensity;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;

    // Ambient
    double ambR = marbleR * ambientCoefficient * lightR / 255.0;
    double ambG = marbleG * ambientCoefficient * lightG / 255.0;
    double ambB = marbleB * ambientCoefficient * lightB / 255.0;

    if (light instanceof MuratAmbientLight) {
      return pack(ambR, ambG, ambB);
    }

    // World space lighting vectors
    double nx = worldNormal.x;
    double ny = worldNormal.y;
    double nz = worldNormal.z;
    double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
    if (nLen > 0.0) {
      nx /= nLen;
      ny /= nLen;
      nz /= nLen;
    }
    double lx = tempLightProps.direction.x;
    double ly = tempLightProps.direction.y;
    double lz = tempLightProps.direction.z;

    double vx = viewerPos.x - worldPoint.x;
    double vy = viewerPos.y - worldPoint.y;
    double vz = viewerPos.z - worldPoint.z;
    double vLen = Math.sqrt(vx * vx + vy * vy + vz * vz);
    if (vLen > 0.0) {
      vx /= vLen;
      vy /= vLen;
      vz /= vLen;
    }

    // Diffuse with a small wrap: marble lets some light through its surface
    double nl = nx * lx + ny * ly + nz * lz;
    double wrapped = (nl + 0.15) / 1.15;
    if (wrapped < 0.0) wrapped = 0.0;
    double diffFactor = diffuseCoefficient * wrapped * intensity;
    double diffR = marbleR * diffFactor * lightR / 255.0;
    double diffG = marbleG * diffFactor * lightG / 255.0;
    double diffB = marbleB * diffFactor * lightB / 255.0;

    // Polished Blinn-Phong highlight
    double hx = lx + vx;
    double hy = ly + vy;
    double hz = lz + vz;
    double hLen = Math.sqrt(hx * hx + hy * hy + hz * hz);
    double specFactor = 0.0;
    if (hLen > 1.0e-9 && nl > 0.0) {
      double nh = (nx * hx + ny * hy + nz * hz) / hLen;
      if (nh > 0.0) {
        specFactor = Math.pow(nh, shininess * 2.0) * specularCoefficient * intensity;
      }
    }
    double sR = specR * specFactor * lightR / 255.0;
    double sG = specG * specFactor * lightG / 255.0;
    double sB = specB * specFactor * lightB / 255.0;

    return pack(ambR + diffR + sR, ambG + diffG + sG, ambB + diffB + sB);
  }

  private static int pack(double r, double g, double b) {
    int ri = r >= 255.0 ? 255 : (r <= 0.0 ? 0 : (int) r);
    int gi = g >= 255.0 ? 255 : (g <= 0.0 ? 0 : (int) g);
    int bi = b >= 255.0 ? 255 : (b <= 0.0 ? 0 : (int) b);
    return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
  }

  // =========================================================================
  // MATERIAL PROPERTIES
  // =========================================================================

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

  // =========================================================================
  // GETTERS / SETTERS
  // =========================================================================

  public int getBaseColor() {
    return baseColorPacked;
  }

  public void setBaseColor(int baseColor) {
    this.baseColorPacked = baseColor;
    updateComponents();
  }

  public int getVeinColor() {
    return veinColorPacked;
  }

  public void setVeinColor(int veinColor) {
    this.veinColorPacked = veinColor;
    updateComponents();
  }

  public double getScale() {
    return scale;
  }

  public void setScale(double scale) {
    this.scale = scale;
  }

  public double getVeinDensity() {
    return veinDensity;
  }

  public void setVeinDensity(double veinDensity) {
    this.veinDensity = Math.max(0, Math.min(1, veinDensity));
  }

  public double getTurbulence() {
    return turbulence;
  }

  public void setTurbulence(double turbulence) {
    this.turbulence = Math.max(0, Math.min(1, turbulence));
  }

  public double getAmbientCoefficient() {
    return ambientCoefficient;
  }

  public void setAmbientCoefficient(double v) {
    this.ambientCoefficient = v;
  }

  public double getDiffuseCoefficient() {
    return diffuseCoefficient;
  }

  public void setDiffuseCoefficient(double v) {
    this.diffuseCoefficient = v;
  }

  public double getSpecularCoefficient() {
    return specularCoefficient;
  }

  public void setSpecularCoefficient(double v) {
    this.specularCoefficient = v;
  }

  public double getShininess() {
    return shininess;
  }

  public void setShininess(double v) {
    this.shininess = Math.max(1.0, v);
  }

  public void setReflectivity(double v) {
    this.reflectivity = v;
  }

  public void setIor(double v) {
    this.ior = v;
  }

  public void setTransparency(double v) {
    this.transparency = v;
  }

  /** Strength of the thin secondary veins, 0.0 - 1.0. */
  public double getFineVeins() {
    return fineVeins;
  }

  public void setFineVeins(double fineVeins) {
    this.fineVeins = Math.max(0.0, Math.min(1.0, fineVeins));
  }

  /** Strength of the soft cloudy mottling of the stone, 0.0 - 1.0. */
  public double getCloudiness() {
    return cloudiness;
  }

  public void setCloudiness(double cloudiness) {
    this.cloudiness = Math.max(0.0, Math.min(1.0, cloudiness));
  }

  /** Strength of the tiny crystal grain, 0.0 - 1.0. */
  public double getGrain() {
    return grain;
  }

  public void setGrain(double grain) {
    this.grain = Math.max(0.0, Math.min(1.0, grain));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("MarbleMaterial marble {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        veinColor = ")
        .append(ColorUtil.toColorString(veinColorPacked))
        .append(";\n");
    sb.append("        scale = ").append(scale).append(";\n");
    sb.append("        veinDensity = ").append(veinDensity).append(";\n");
    sb.append("        turbulence = ").append(turbulence).append(";\n");
    sb.append("        ambient = ").append(ambientCoefficient).append(";\n");
    sb.append("        diffuse = ").append(diffuseCoefficient).append(";\n");
    sb.append("        specular = ").append(specularCoefficient).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        fineVeins = ").append(fineVeins).append(";\n");
    sb.append("        cloudiness = ").append(cloudiness).append(";\n");
    sb.append("        grain = ").append(grain).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
