package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Physically based clear or tinted glass.
 *
 * <p>This material only computes the light source highlights on the surface. Fresnel reflection,
 * refraction, total internal reflection and Beer-Lambert absorption are handled by the ray tracer.
 * A dielectric has no diffuse or ambient term, so everything except the highlight is black here.
 *
 * <p>Colors are in 0xAARRGGBB format. glassColor is the color white light takes after travelling
 * absorptionDistance units inside the glass. The alpha of glassColor scales the tint strength, the
 * alpha of specularColor scales the highlight strength.
 */
public class PureDielectricMaterial implements Material {

  private int glassColor;
  private int specularColor;
  private double ior;
  private double transparency;
  private double absorptionDistance;
  private double shininess;
  private double specularStrength;
  private boolean upperHemisphereColor = false;

  /**
   * Brightness (0..1) of the stand-in color for light that is still trapped in the glass when the
   * recursion budget ends. 0 gives black like before.
   */
  private double trappedLightLevel = 0.45;
  
  // ===== GC-FRIENDLY TEMP OBJECTS =====
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Vector3 tempNormal = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  /** Creates clear crown glass with a very faint green tint. */
  public PureDielectricMaterial() {
    this(0xFFE8F6EF, 0xFFFFFFFF, 1.52, 1.0, 2.0, 600.0, 1.0);
  }

  public PureDielectricMaterial(
      int glassColor,
      int specularColor,
      double ior,
      double transparency,
      double absorptionDistance,
      double shininess,
      double specularStrength) {
    this.glassColor = glassColor;
    this.specularColor = specularColor;
    setIndexOfRefraction(ior);
    setTransparency(transparency);
    setAbsorptionDistance(absorptionDistance);
    this.shininess = shininess;
    this.specularStrength = specularStrength;
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    if (light instanceof MuratAmbientLight) {
      return 0xFF000000;
    }
    
    // The incoming normal is owned by the ray tracer and is reused afterwards for the reflection
    // and refraction rays. It must never be modified here, so the mirrored copy is local.
    Vector3 n = normal;
    if (upperHemisphereColor && normal.y < 0) {
      tempNormal.set(normal);
      tempNormal.y = -tempNormal.y;
      n = tempNormal;
    }

    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction).normalize();

    if (n.dot(tempLightDir) <= 0.0) {
      return 0xFF000000;
    }

    tempViewDir.set(viewerPoint).subtract(point).normalize();
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();

    double specAngle = Math.max(0.0, n.dot(tempHalfVec));
    double specular =
        Math.pow(specAngle, shininess)
            * specularStrength
            * tempLightProps.intensity
            * (((specularColor >>> 24) & 0xFF) / 255.0);

    int lightColor = tempLightProps.color;
    int r = highlight(specular, lightColor >> 16, specularColor >> 16);
    int g = highlight(specular, lightColor >> 8, specularColor >> 8);
    int b = highlight(specular, lightColor, specularColor);

    return 0xFF000000 | (r << 16) | (g << 8) | b;
  }

  private static int highlight(double specular, int lightChannel, int specChannel) {
    double value = specular * (lightChannel & 0xFF) * (specChannel & 0xFF) / 255.0;
    return (int) Math.min(255.0, Math.max(0.0, value));
  }

  /**
   * Returns the fraction of light that survives the given path length inside the glass.
   *
   * @param channelShift 16 for red, 8 for green, 0 for blue
   * @param distance path length inside the medium
   */
  public double getTransmittance(int channelShift, double distance) {
    // The alpha of glassColor is the tint strength: the color the glass takes is the mix of clear
    // (white) and glassColor by that strength. Alpha 0xFF keeps the full glassColor, so the old
    // fully opaque behaviour is unchanged, and a low alpha gives a lightly tinted glass instead
    // of the near black that a pure channel value of 0 would produce.
    double strength = ((glassColor >>> 24) & 0xFF) / 255.0;
    double channel = (glassColor >> channelShift) & 0xFF;
    double mixed = 255.0 * (1.0 - strength) + channel * strength;
    return Math.pow(Math.max(1.0, mixed) / 255.0, distance / absorptionDistance);
  }

  /**
   * Color (0xAARRGGBB) painted on the glass surface at a world point. Plain glass has none,
   * subclasses override this.
   */
  public int getOverlayColor(Point3 point, Vector3 normal) {
    return 0x00000000;
  }

  /** Share of the overlay color that does not depend on the lights. */
  public double getOverlayAmbient() {
    return 1.0;
  }

  @Override
  public double getTransparency() {
    return transparency;
  }

  /** Reflectance at normal incidence, derived from the index of refraction. */
  @Override
  public double getReflectivity() {
    double f = (ior - 1.0) / (ior + 1.0);
    return f * f;
  }

  @Override
  public double getIndexOfRefraction() {
    return ior;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    // The material is uniform and all shading is done in world space.
  }

  // ===== SETTERS/GETTERS =====

  public int getGlassColor() {
    return glassColor;
  }

  public void setGlassColor(int glassColor) {
    this.glassColor = glassColor;
  }

  public int getSpecularColor() {
    return specularColor;
  }

  public void setSpecularColor(int specularColor) {
    this.specularColor = specularColor;
  }

  public void setIndexOfRefraction(double ior) {
    this.ior = Math.max(1.0, ior);
  }

  public void setTransparency(double transparency) {
    this.transparency = Math.max(0.0, Math.min(1.0, transparency));
  }

  public double getAbsorptionDistance() {
    return absorptionDistance;
  }

  public void setAbsorptionDistance(double absorptionDistance) {
    this.absorptionDistance = Math.max(0.001, absorptionDistance);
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
  
  public boolean isUpperHemisphereColor() { 
	  return upperHemisphereColor;
  }
  
  public void setUpperHemisphereColor(boolean b) { 
	  this.upperHemisphereColor = b; 
  }

  public double getTrappedLightLevel() {
    return trappedLightLevel;
  }

  public void setTrappedLightLevel(double trappedLightLevel) {
    this.trappedLightLevel = Math.max(0.0, Math.min(1.0, trappedLightLevel));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("PureDielectricMaterial pdm {\n");
    sb.append("        glassColor = ").append(ColorUtil.toColorString(glassColor)).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColor))
        .append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        absorptionDistance = ").append(absorptionDistance).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("        upperHemisphereColor = ").append(upperHemisphereColor).append(";\n");
    sb.append("        trappedLightLevel = ").append(trappedLightLevel).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
