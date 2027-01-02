package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * PhongMaterial implements the Blinn-Phong reflection model with ambient, diffuse, and specular
 * components. Uses Blinn-Phong specular for sharper, more realistic highlights.
 *
 * <p>New optional properties (all default to 0.0, which gives exactly the classic look):
 *
 * <ul>
 *   <li>wrap - soft wrap lighting, light bends around the terminator (skin, wax, plastic)
 *   <li>fresnelSpecular - weights the highlight with a Schlick Fresnel term, so the highlight
 *       grows at grazing angles like on real glossy paint
 *   <li>rimStrength / rimPower - a colored rim light on the silhouette
 * </ul>
 *
 * <p>This material is fully GC-friendly with pre-allocated temp objects and uses double precision
 * color math matching Elena quality.
 */
public class PhongMaterial implements Material {

  // Packed ARGB colors (A-R-G-B)
  private int diffuseColorPacked;
  private int specularColorPacked;

  // Phong parameters
  private double shininess;
  private double ambientCoefficient;
  private double diffuseCoefficient;
  private double specularCoefficient;

  // Material properties for ray tracing
  private double reflectivity;
  private double ior;
  private double transparency;

  // New optional properties
  private double wrap = 0.0;
  private double fresnelSpecular = 0.0;
  private double rimStrength = 0.0;
  private double rimPower = 3.0;

  // Decomposed ARGB components [0-255]
  private int diffA, diffR, diffG, diffB;
  private int specA, specR, specG, specB;

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  /**
   * Full constructor for PhongMaterial.
   *
   * @param diffuseColor Packed ARGB diffuse color (0xAARRGGBB)
   * @param specularColor Packed ARGB specular color (0xAARRGGBB)
   * @param shininess Shininess exponent for specular (higher = smaller highlight)
   * @param ambientCoefficient Ambient coefficient (0.0–1.0)
   * @param diffuseCoefficient Diffuse coefficient (0.0–1.0)
   * @param specularCoefficient Specular coefficient (0.0–1.0)
   * @param reflectivity Reflectivity (0.0–1.0)
   * @param ior Index of refraction (>= 1.0)
   * @param transparency Transparency (0.0–1.0)
   */
  public PhongMaterial(
      int diffuseColor,
      int specularColor,
      double shininess,
      double ambientCoefficient,
      double diffuseCoefficient,
      double specularCoefficient,
      double reflectivity,
      double ior,
      double transparency) {
    this.diffuseColorPacked = diffuseColor;
    this.specularColorPacked = specularColor;
    this.shininess = shininess;

    this.ambientCoefficient = clamp01(ambientCoefficient);
    this.diffuseCoefficient = clamp01(diffuseCoefficient);
    this.specularCoefficient = clamp01(specularCoefficient);
    this.reflectivity = clamp01(reflectivity);
    this.ior = Math.max(1.0, ior);
    this.transparency = clamp01(transparency);
    updateComponents();
  }

  /**
   * Simplified constructor with default parameters. White specular, shininess=32, default
   * coefficients. reflectivity=0.0, IOR=1.0, transparency=0.0
   *
   * @param diffuseColor Packed ARGB diffuse color (0xAARRGGBB)
   */
  public PhongMaterial(int diffuseColor) {
    this(diffuseColor, 0xFFFFFFFF, 32.0, 0.1, 0.7, 0.7, 0.0, 1.0, 0.0);
  }

  private void updateComponents() {
    diffA = (diffuseColorPacked >> 24) & 0xFF;
    diffR = (diffuseColorPacked >> 16) & 0xFF;
    diffG = (diffuseColorPacked >> 8) & 0xFF;
    diffB = diffuseColorPacked & 0xFF;
    specA = (specularColorPacked >> 24) & 0xFF;
    specR = (specularColorPacked >> 16) & 0xFF;
    specG = (specularColorPacked >> 8) & 0xFF;
    specB = specularColorPacked & 0xFF;
  }

  // ===== GETTERS =====

  public int getDiffuseColorPacked() {
    return diffuseColorPacked;
  }

  public int getSpecularColorPacked() {
    return specularColorPacked;
  }

  public double getShininess() {
    return shininess;
  }

  public double getAmbientCoefficient() {
    return ambientCoefficient;
  }

  public double getDiffuseCoefficient() {
    return diffuseCoefficient;
  }

  public double getSpecularCoefficient() {
    return specularCoefficient;
  }

  public double getWrap() {
    return wrap;
  }

  public double getFresnelSpecular() {
    return fresnelSpecular;
  }

  public double getRimStrength() {
    return rimStrength;
  }

  public double getRimPower() {
    return rimPower;
  }

  // ===== SETTERS =====

  public void setDiffuseColor(int color) {
    this.diffuseColorPacked = color;
    updateComponents();
  }

  public void setSpecularColor(int color) {
    this.specularColorPacked = color;
    updateComponents();
  }

  public void setShininess(double shininess) {
    this.shininess = Math.max(1.0, shininess);
  }

  public void setAmbientCoefficient(double v) {
    this.ambientCoefficient = clamp01(v);
  }

  public void setDiffuseCoefficient(double v) {
    this.diffuseCoefficient = clamp01(v);
  }

  public void setSpecularCoefficient(double v) {
    this.specularCoefficient = clamp01(v);
  }

  public void setReflectivity(double v) {
    this.reflectivity = clamp01(v);
  }

  public void setIor(double v) {
    this.ior = Math.max(1.0, v);
  }

  public void setTransparency(double v) {
    this.transparency = clamp01(v);
  }

  /** Wrap lighting amount, 0.0 (classic Lambert) - 1.0 (light reaches the whole sphere). */
  public void setWrap(double wrap) {
    this.wrap = clamp01(wrap);
  }

  /** Amount of Schlick Fresnel weighting on the highlight, 0.0 - 1.0. */
  public void setFresnelSpecular(double fresnelSpecular) {
    this.fresnelSpecular = clamp01(fresnelSpecular);
  }

  /** Strength of the rim light, 0.0 = off. */
  public void setRimStrength(double rimStrength) {
    this.rimStrength = Math.max(0.0, rimStrength);
  }

  /** Sharpness of the rim light, higher values give a thinner rim. */
  public void setRimPower(double rimPower) {
    this.rimPower = Math.max(0.5, rimPower);
  }

  // ===== MATERIAL INTERFACE =====

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    // Get light properties (GC-free)
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    double intensity = tempLightProps.intensity;

    // Normalize light color to [0, 1]
    double lightR = ((lightColor >> 16) & 0xFF) / 255.0;
    double lightG = ((lightColor >> 8) & 0xFF) / 255.0;
    double lightB = (lightColor & 0xFF) / 255.0;

    // ===== AMBIENT LIGHT =====
    if (light instanceof net.murat.light.MuratAmbientLight) {
      double a = diffA / 255.0; // Kullanıcının diffuse alpha'sı
      double r = (diffR / 255.0) * ambientCoefficient * lightR * intensity;
      double g = (diffG / 255.0) * ambientCoefficient * lightG * intensity;
      double b = (diffB / 255.0) * ambientCoefficient * lightB * intensity;
      return ColorUtil.packDouble(a, r, g, b);
    }

    tempNormal.set(normal).normalize();

    // ===== VIEW DIRECTION =====
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(point);
    tempViewDir.normalize();

    double NdotV = Math.max(0.0, tempNormal.dot(tempViewDir));

    // ===== DIFFUSE COMPONENT (optional wrap lighting) =====
    double rawNdotL = tempNormal.dot(tempLightDir);
    double NdotL;
    if (wrap > 0.0) {
      NdotL = Math.max(0.0, (rawNdotL + wrap) / (1.0 + wrap));
    } else {
      NdotL = Math.max(0.0, rawNdotL);
    }
    double diffFactor = diffuseCoefficient * NdotL * intensity;

    double diffR_f = (diffR / 255.0) * diffFactor * lightR;
    double diffG_f = (diffG / 255.0) * diffFactor * lightG;
    double diffB_f = (diffB / 255.0) * diffFactor * lightB;

    // ===== BLINN-PHONG SPECULAR (like AmberMaterial) =====
    tempHalfVec.set(tempLightDir);
    tempHalfVec.add(tempViewDir);
    tempHalfVec.normalize();

    double specAngle = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double specFactor = Math.pow(specAngle, shininess) * specularCoefficient * intensity;

    // Schlick Fresnel weighting of the highlight
    if (fresnelSpecular > 0.0) {
      double vh = Math.max(0.0, tempViewDir.dot(tempHalfVec));
      double om = 1.0 - vh;
      double om2 = om * om;
      double schlick = 0.04 + 0.96 * om2 * om2 * om;
      specFactor *= (1.0 - fresnelSpecular) + fresnelSpecular * Math.min(1.0, schlick * 8.0);
    }

    double specR_f = (specR / 255.0) * specFactor * lightR;
    double specG_f = (specG / 255.0) * specFactor * lightG;
    double specB_f = (specB / 255.0) * specFactor * lightB;

    // ===== AMBIENT COMPONENT =====
    double ambR_f = (diffR / 255.0) * ambientCoefficient * lightR * intensity;
    double ambG_f = (diffG / 255.0) * ambientCoefficient * lightG * intensity;
    double ambB_f = (diffB / 255.0) * ambientCoefficient * lightB * intensity;

    // ===== RIM LIGHT =====
    double rimR_f = 0.0;
    double rimG_f = 0.0;
    double rimB_f = 0.0;
    if (rimStrength > 0.0) {
      double rim = Math.pow(1.0 - NdotV, rimPower) * rimStrength * intensity * Math.max(0.0, rawNdotL * 0.5 + 0.5);
      rimR_f = (specR / 255.0) * rim * lightR;
      rimG_f = (specG / 255.0) * rim * lightG;
      rimB_f = (specB / 255.0) * rim * lightB;
    }

    // ===== COMBINE ALL COMPONENTS =====
    double r = ambR_f + diffR_f + specR_f + rimR_f;
    double g = ambG_f + diffG_f + specG_f + rimG_f;
    double b = ambB_f + diffB_f + specB_f + rimB_f;

    // Kullanıcının diffuse alpha'sını koru
    double a = diffA / 255.0;

    return ColorUtil.packDouble(a, r, g, b);
  }

  // ===== MATERIAL PROPERTIES =====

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
  public void setObjectTransform(Matrix4 tm) {
    // No transform needed; works in world space
  }

  // ===== HELPER =====

  private double clamp01(double val) {
    return Math.min(1.0, Math.max(0.0, val));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("PhongMaterial phong {\n");
    sb.append("        diffuseColor = ")
        .append(ColorUtil.toColorString(diffuseColorPacked))
        .append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColorPacked))
        .append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        ambientCoefficient = ").append(ambientCoefficient).append(";\n");
    sb.append("        diffuseCoefficient = ").append(diffuseCoefficient).append(";\n");
    sb.append("        specularCoefficient = ").append(specularCoefficient).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        wrap = ").append(wrap).append(";\n");
    sb.append("        fresnelSpecular = ").append(fresnelSpecular).append(";\n");
    sb.append("        rimStrength = ").append(rimStrength).append(";\n");
    sb.append("        rimPower = ").append(rimPower).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
