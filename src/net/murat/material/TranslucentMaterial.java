package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * TranslucentMaterial - a frosted glass / translucent material with subsurface-like scattering.
 *
 * <p>This material simulates translucent surfaces where light enters the surface, scatters
 * internally, and exits at a different point. Unlike pure transparency (which preserves direction),
 * translucent materials blur and diffuse transmitted light.
 *
 * <p>This implementation is 100% garbage-free during render() execution. All temporary objects are
 * pre-allocated as instance fields and reused.
 *
 * @author Murat
 * @version 2.0
 */
public class TranslucentMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double clarity = 0.4; // See-through amount used by the engine
  private double glowStrength = 0.9; // Subsurface glow
  private double grainStrength = 1.0; // Frost grain


  // =========================================================================
  // MATERIAL PROPERTIES
  // =========================================================================

  private int baseColor;
  private int attenuation;
  private double opacity;
  private double roughness;
  private double indexOfRefraction;
  private double reflectivity;
  private double transparency;
  private double shininess = 32.0;
  private double specularStrength = 0.5;

  // =========================================================================
  // TRANSFORM CACHE
  // =========================================================================

  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  // =========================================================================
  // COLOR COMPONENTS
  // =========================================================================

  private int baseR;
  private int baseG;
  private int baseB;
  private int attenR;
  private int attenG;
  private int attenB;

  // =========================================================================
  // GC-FRIENDLY SCRATCH POOL
  // =========================================================================

  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Point3 tempPatternPoint = new Point3();

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  public TranslucentMaterial() {
    this(0xFFFFB038, 0xFFFFFF00, 0.3, 0.2, 1.52);
  }

  public TranslucentMaterial(
      int baseColor, int attenuation, double opacity, double roughness, double indexOfRefraction) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.attenuation = attenuation;
    this.attenR = (attenuation >> 16) & 0xFF;
    this.attenG = (attenuation >> 8) & 0xFF;
    this.attenB = attenuation & 0xFF;

    this.opacity = opacity;
    this.roughness = roughness;
    this.indexOfRefraction = indexOfRefraction;
    this.reflectivity = 0.2;
    this.transparency = 1.0 - opacity;

    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  public TranslucentMaterial(
      int baseColor,
      int attenuation,
      double opacity,
      double roughness,
      double indexOfRefraction,
      double reflectivity,
      double shininess,
      double specularStrength) {
    this(baseColor, attenuation, opacity, roughness, indexOfRefraction);
    this.reflectivity = reflectivity;
    this.shininess = shininess;
    this.specularStrength = specularStrength;
  }

  // =========================================================================
  // MATERIAL INTERFACE METHODS
  // =========================================================================

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    tempNormal.set(normal).normalize();

    // Get light properties - ZERO ALLOCATION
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

    // Pattern coordinates in object space, so the frost turns with the shape
    objectTransform.transformPoint(point, tempPatternPoint);
    double px = tempPatternPoint.x, py = tempPatternPoint.y, pz = tempPatternPoint.z;

    double cloud = fbm(px * 2.6, py * 2.6, pz * 2.6);
    double grain = noise(px * 38.0, py * 38.0, pz * 38.0) - 0.5;
    double frost = grain * roughness * grainStrength;

    double nv = clamp01(tempNormal.dot(tempViewDir));
    double rim = 1.0 - nv;
    rim = rim * rim * (3.0 - 2.0 * rim);

    // Thickness: the center of the body absorbs more, thin edges glow
    double transmission = 1.0 - clamp01(opacity);
    double thick = clamp01(nv * (0.55 + 0.9 * cloud));
    double tintMix = clamp01(thick * (0.35 + 0.65 * transmission));
    double cr = mix(baseR, baseR * attenR / 255.0, tintMix);
    double cg = mix(baseG, baseG * attenG / 255.0, tintMix);
    double cb = mix(baseB, baseB * attenB / 255.0, tintMix);
    double texture = 0.86 + 0.28 * cloud + frost * 0.45;
    cr *= texture;
    cg *= texture;
    cb *= texture;

    if (isAmbient) {
      double a = 0.14 + 0.28 * clamp01(intensity) + 0.10 * rim;
      return pack(cr * a * lightR, cg * a * lightG, cb * a * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);

    // Soft wrapped diffuse, smoother for rough surfaces
    double wrap = clamp01((nl + 0.5) / 1.5);
    double diffuse = wrap * wrap * 0.85;

    // Subsurface light: seen against the light and bleeding through thin edges
    double against = clamp01(-tempViewDir.dot(tempLightDir));
    double sss =
        glowStrength
            * (against * (0.35 + 0.65 * rim) + clamp01(0.35 - nl) * rim * 0.9 + rim * 0.25)
            * (0.4 + 0.6 * transmission)
            * (1.15 - 0.6 * thick);

    double body = (diffuse + 0.06) * intensity;
    double glow = sss * intensity;

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double specAngle = clamp01(tempNormal.dot(tempHalfVec) + frost * 0.06);
    double specular =
        (Math.pow(specAngle, shininess * 3.0) * 1.2 + Math.pow(specAngle, shininess * 0.4) * 0.35)
            * specularStrength
            * intensity;
    double edge = rim * reflectivity * 0.8 * clamp01(intensity);

    // Transmitted light takes the attenuation color and lifts toward white
    double r = cr * body + (baseR * 0.4 + attenR * 0.6) * glow + 255.0 * (specular + edge * 0.6);
    double g = cg * body + (baseG * 0.4 + attenG * 0.6) * glow + 255.0 * (specular + edge * 0.6);
    double b = cb * body + (baseB * 0.4 + attenB * 0.6) * glow + 255.0 * (specular + edge * 0.6);

    return pack(r * lightR, g * lightG, b * lightB);
  }

  @Override
  public double getTransparency() {
    // The engine dims surface shading by transparency, clarity controls that amount
    return transparency * clamp01(clarity);
  }

  @Override
  public double getReflectivity() {
    return reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return indexOfRefraction;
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

  // =========================================================================
  // GETTERS AND SETTERS
  // =========================================================================

  public int getBaseColor() {
    return baseColor;
  }

  public void setBaseColor(int baseColor) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
  }

  public int getAttenuation() {
    return attenuation;
  }

  public void setAttenuation(int attenuation) {
    this.attenuation = attenuation;
    this.attenR = (attenuation >> 16) & 0xFF;
    this.attenG = (attenuation >> 8) & 0xFF;
    this.attenB = attenuation & 0xFF;
  }

  public double getOpacity() {
    return opacity;
  }

  public void setOpacity(double opacity) {
    this.opacity = opacity;
    this.transparency = 1.0 - opacity;
  }

  public double getRoughness() {
    return roughness;
  }

  public void setRoughness(double roughness) {
    this.roughness = roughness;
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = reflectivity;
  }

  public double getShininess() {
    return shininess;
  }

  public void setShininess(double shininess) {
    this.shininess = shininess;
  }

  public double getSpecularStrength() {
    return specularStrength;
  }

  public void setSpecularStrength(double specularStrength) {
    this.specularStrength = specularStrength;
  }

  // =========================================================================
  // TO STRING
  // =========================================================================

  public void setClarity(double clarity) {
    this.clarity = clarity;
  }

  public double getClarity() {
    return this.clarity;
  }

  public void setGlowStrength(double glowStrength) {
    this.glowStrength = glowStrength;
  }

  public double getGlowStrength() {
    return this.glowStrength;
  }

  public void setGrainStrength(double grainStrength) {
    this.grainStrength = grainStrength;
  }

  public double getGrainStrength() {
    return this.grainStrength;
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
    sb.append("TranslucentMaterial lucent {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        attenuation = ").append(ColorUtil.toColorString(attenuation)).append(";\n");
    sb.append("        opacity = ").append(opacity).append(";\n");
    sb.append("        roughness = ").append(roughness).append(";\n");
    sb.append("        ior = ").append(indexOfRefraction).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("        clarity = ").append(clarity).append(";\n");
    sb.append("        glowStrength = ").append(glowStrength).append(";\n");
    sb.append("        grainStrength = ").append(grainStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
