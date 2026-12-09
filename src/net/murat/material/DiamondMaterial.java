package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Diamond-like material with specular highlights, Fresnel rim, internal glow, and an
 * artistic dispersion / "fire" effect.
 *
 * <p>This class is allocation-free in the hot path: every temporary vector/point used by
 * {@link #getColorAt} is a pre-allocated field.
 */
public class DiamondMaterial implements Material {

  // ===== CONFIGURATION =====
  private int baseColor;
  private int specularColor;
  private double transparency;
  private double reflectivity;
  private double indexOfRefraction;
  private double dispersionStrength;
  private double fireEffect;

  private int fireColor1;
  private int fireColor2;
  private int fireColor3;

  // ===== TRANSFORM MATRICES =====
  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;
  private boolean hasTransform = false;

  // ===== CACHED COMPONENTS =====
  private int baseR, baseG, baseB;
  private int specR, specG, specB;

  private double shininess = 512.0;
  private double specularStrength = 6.0;

  // ===== GC-FRIENDLY TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Point3 tempPoint = new Point3();
  private final Point3 tempObjectPoint = new Point3();
  /** Separate scratch point so LightProperties never aliases the evaluated surface point. */
  private final Point3 tempLightPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  // ===== CONSTRUCTORS =====

  /** Full constructor including custom fire colors, specular color, shininess, and specularStrength. */
  public DiamondMaterial(
      int baseColorPacked,
      int specularColorPacked,
      double ior,
      double reflectivity,
      double transparency,
      double dispersionStrength,
      double fireEffect,
      int fireColor1,
      int fireColor2,
      int fireColor3,
      double shininess,
      double specularStrength) {
    this.baseColor = baseColorPacked;
    this.specularColor = specularColorPacked;
    this.baseR = (baseColorPacked >> 16) & 0xFF;
    this.baseG = (baseColorPacked >> 8) & 0xFF;
    this.baseB = baseColorPacked & 0xFF;
    this.specR = (specularColorPacked >> 16) & 0xFF;
    this.specG = (specularColorPacked >> 8) & 0xFF;
    this.specB = specularColorPacked & 0xFF;
    this.indexOfRefraction = ior;
    this.reflectivity = reflectivity;
    this.transparency = transparency;
    this.dispersionStrength = dispersionStrength;
    this.fireEffect = fireEffect;
    this.fireColor1 = fireColor1;
    this.fireColor2 = fireColor2;
    this.fireColor3 = fireColor3;
    this.shininess = Math.max(1.0, shininess);
    this.specularStrength = Math.max(0.0, specularStrength);
    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  /** Full constructor with custom fire colors AND specular color (preserved for compatibility). */
  public DiamondMaterial(
      int baseColorPacked,
      int specularColorPacked,
      double ior,
      double reflectivity,
      double transparency,
      double dispersionStrength,
      double fireEffect,
      int fireColor1,
      int fireColor2,
      int fireColor3) {
    this(
        baseColorPacked,
        specularColorPacked,
        ior,
        reflectivity,
        transparency,
        dispersionStrength,
        fireEffect,
        fireColor1,
        fireColor2,
        fireColor3,
        512.0,
        6.0);
  }

  /** Constructor with default fire colors and white specular. */
  public DiamondMaterial(
      int baseColorPacked,
      double ior,
      double reflectivity,
      double transparency,
      double dispersionStrength,
      double fireEffect) {
    this(
        baseColorPacked,
        0xFFFFFFFF,
        ior,
        reflectivity,
        transparency,
        dispersionStrength,
        fireEffect,
        0xFFFF4444,
        0xFF44FF44,
        0xFF4444FF);
  }

  public DiamondMaterial(int baseColorPacked, double ior) {
    this(baseColorPacked, ior, 0.2, 0.95, 0.3, 0.8);
  }

  public DiamondMaterial(double ior) {
    this(0xFFB9F2FF, ior);
  }

  public DiamondMaterial() {
    this(2.42);
  }

  /**
   * Fast rational approximation of base^exp for base in [0, 1] and exp >= 1. Avoids expensive
   * transcendental Math.pow calls in the per-pixel shading hot path.
   */
  private static double fastSpecularPow(double base, double exp) {
    if (base <= 0.0) return 0.0;
    if (base >= 1.0) return 1.0;
    return base / (exp - exp * base + base);
  }

  // ===== SHADING =====

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // Surface point and normal arrive in world space; keep lighting calculations in world space.
    Point3 worldPoint = tempPoint;
    Vector3 worldNormal = tempNormal;
    worldPoint.set(point);
    worldNormal.set(normal).normalize();

    // Light properties evaluated at a separate scratch point so worldPoint stays intact.
    tempLightPoint.set(worldPoint);
    LightProperties.getLightProperties(light, tempLightPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction).normalize();

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double lightIntensity = Math.max(0.0, tempLightProps.intensity);

    // View direction (world space, from surface toward viewer)
    tempViewDir.set(viewerPoint).subtract(worldPoint).normalize();

    double nDotL = Math.max(0.0, worldNormal.dot(tempLightDir));

    // ----- Specular (Blinn-Phong, gated by nDotL to avoid back-face artifacts) -----
    double specR_f = 0.0;
    double specG_f = 0.0;
    double specB_f = 0.0;
    if (nDotL > 0.0 && specularStrength > 0.0 && lightIntensity > 0.0) {
      tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
      double specAngle = Math.max(0.0, worldNormal.dot(tempHalfVec));
      double specular =
          fastSpecularPow(specAngle, Math.max(1.0, shininess))
              * specularStrength
              * lightIntensity;

      specR_f = specR * specular * lightR * (1.0 / 255.0);
      specG_f = specG * specular * lightG * (1.0 / 255.0);
      specB_f = specB * specular * lightB * (1.0 / 255.0);
    }

    // ----- Fresnel -----
    double nv = Math.max(0.0, Math.min(1.0, worldNormal.dot(tempViewDir)));
    double fresnel = calculateFresnel(tempViewDir, worldNormal);
    double invNv = 1.0 - nv;
    double rim = (invNv * invNv * invNv) * 0.7;
    double internalGlow = (nv * nv) * 0.4;

    // ----- Dispersion / fire effect (evaluated in object space so facets move with object) -----
    int dispR = 0, dispG = 0, dispB = 0;
    if (dispersionStrength > 0.0 && fireEffect > 0.0 && lightIntensity > 0.0) {
      Point3 facetPoint = worldPoint;
      if (hasTransform) {
        objectTransform.transformPoint(worldPoint, tempObjectPoint);
        facetPoint = tempObjectPoint;
      }

      double fakeFacetPattern =
          Math.sin(facetPoint.getX() * 5.0)
              * Math.cos(facetPoint.getY() * 5.0)
              * Math.sin(facetPoint.getZ() * 5.0);

      double directionalFactor = 0.35 + 0.65 * nDotL;
      double rainbowBase =
          (fakeFacetPattern * 0.5 + 0.5)
              * dispersionStrength
              * fireEffect
              * lightIntensity
              * directionalFactor;

      int fR1 = (fireColor1 >> 16) & 0xFF;
      int fG1 = (fireColor1 >> 8) & 0xFF;
      int fB1 = fireColor1 & 0xFF;

      int fR2 = (fireColor2 >> 16) & 0xFF;
      int fG2 = (fireColor2 >> 8) & 0xFF;
      int fB2 = fireColor2 & 0xFF;

      int fR3 = (fireColor3 >> 16) & 0xFF;
      int fG3 = (fireColor3 >> 8) & 0xFF;
      int fB3 = fireColor3 & 0xFF;

      double wave1 = Math.abs(Math.sin(nv * 8.0));
      double wave2 = Math.abs(Math.sin(nv * 8.0 + 2.09));
      double wave3 = Math.abs(Math.sin(nv * 8.0 + 4.18));

      dispR = (int) (rainbowBase * (fR1 * wave1 + fR2 * wave2 + fR3 * wave3));
      dispG = (int) (rainbowBase * (fG1 * wave1 + fG2 * wave2 + fG3 * wave3));
      dispB = (int) (rainbowBase * (fB1 * wave1 + fB2 * wave2 + fB3 * wave3));
    }

    // ----- Base color composition -----
    double ambient = 0.25;
    double totalLight =
        ambient
            + (transparency * internalGlow)
            + (rim * reflectivity)
            + (fresnel * 0.2);
    if (totalLight < 0.0) totalLight = 0.0;

    int r = (int) (baseR * totalLight * lightR * (1.0 / 255.0) + specR_f + dispR);
    int g = (int) (baseG * totalLight * lightG * (1.0 / 255.0) + specG_f + dispG);
    int b = (int) (baseB * totalLight * lightB * (1.0 / 255.0) + specB_f + dispB);

    r = Math.min(255, Math.max(0, r));
    g = Math.min(255, Math.max(0, g));
    b = Math.min(255, Math.max(0, b));

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  /**
   * Schlick approximation. Selects n1/n2 based on whether the view ray is on the outside
   * (air -> material) or inside (material -> air) so the Fresnel term stays continuous
   * across the surface.
   */
  private double calculateFresnel(Vector3 viewDir, Vector3 normal) {
    double dot = viewDir.dot(normal);
    double cosTheta = Math.max(0.0, Math.min(1.0, Math.abs(dot)));

    double n1;
    double n2;
    // viewDir points surface -> viewer. If it points along the normal, we are outside.
    if (dot >= 0.0) {
      n1 = 1.0;
      n2 = indexOfRefraction;
    } else {
      n1 = indexOfRefraction;
      n2 = 1.0;
    }
    if (n1 <= 0.0) n1 = 1.0;
    if (n2 <= 0.0) n2 = 1.0;

    double ratio = (n1 - n2) / (n1 + n2);
    double r0 = ratio * ratio;
    double u = 1.0 - cosTheta;
    double u2 = u * u;
    return r0 + (1.0 - r0) * (u2 * u2 * u);
  }

  // ===== MATERIAL INTERFACE =====

  @Override
  public double getTransparency() {
    return transparency;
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
      this.hasTransform = false;
    } else {
      this.objectTransform = tm;
      this.hasTransform = true;
    }
    this.inverseObjectTransform = this.objectTransform.inverse();
    this.inverseTransposeTransform = this.inverseObjectTransform.inverseTransposeForNormal();
  }

  // ===== SETTERS / GETTERS =====

  public void setTransparency(double transparency) {
    this.transparency = Math.min(1.0, Math.max(0.0, transparency));
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = Math.min(1.0, Math.max(0.0, reflectivity));
  }

  public void setIndexOfRefraction(double indexOfRefraction) {
    this.indexOfRefraction = Math.max(1.0, indexOfRefraction);
  }

  public int getBaseColor() {
    return baseColor;
  }

  public void setBaseColor(int baseColor) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
  }

  public int getSpecularColor() {
    return specularColor;
  }

  public void setSpecularColor(int specularColor) {
    this.specularColor = specularColor;
    this.specR = (specularColor >> 16) & 0xFF;
    this.specG = (specularColor >> 8) & 0xFF;
    this.specB = specularColor & 0xFF;
  }

  public double getDispersionStrength() {
    return dispersionStrength;
  }

  public void setDispersionStrength(double dispersionStrength) {
    this.dispersionStrength = dispersionStrength;
  }

  public double getFireEffect() {
    return fireEffect;
  }

  public void setFireEffect(double fireEffect) {
    this.fireEffect = fireEffect;
  }

  public int getFireColor1() {
    return fireColor1;
  }

  public void setFireColor1(int fireColor1) {
    this.fireColor1 = fireColor1;
  }

  public int getFireColor2() {
    return fireColor2;
  }

  public void setFireColor2(int fireColor2) {
    this.fireColor2 = fireColor2;
  }

  public int getFireColor3() {
    return fireColor3;
  }

  public void setFireColor3(int fireColor3) {
    this.fireColor3 = fireColor3;
  }

  public void setShininess(double shininess) {
    this.shininess = shininess;
  }

  public double getShininess() {
    return shininess;
  }

  public void setSpecularStrength(double specularStrength) {
    this.specularStrength = specularStrength;
  }

  public double getSpecularStrength() {
    return specularStrength;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("DiamondMaterial diamondmaterial {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColor))
        .append(";\n");
    sb.append("        ior = ").append(indexOfRefraction).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        dispersionStrength = ").append(dispersionStrength).append(";\n");
    sb.append("        fireEffect = ").append(fireEffect).append(";\n");
    sb.append("        fireColor1 = ").append(ColorUtil.toColorString(fireColor1)).append(";\n");
    sb.append("        fireColor2 = ").append(ColorUtil.toColorString(fireColor2)).append(";\n");
    sb.append("        fireColor3 = ").append(ColorUtil.toColorString(fireColor3)).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
  
}
