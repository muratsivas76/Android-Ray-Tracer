package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;

/**
 * Soap bubble: a water film so thin that light does not bend, with rainbow colors coming from thin
 * film interference. The colors depend on the film thickness and the viewing angle.
 *
 * <p>thickness, variation and gravity are in nanometers. variation is the strength of the swirls,
 * swirlScale their frequency in object space, gravity makes the film thinner towards the top and
 * seed gives every bubble a different pattern. intensity boosts the physically faint reflection and
 * glow adds rainbow color even where there is nothing bright to reflect.
 */
public class SoapBubbleMaterial implements Material {

  private static final double F0 = 0.02;

  private double thickness = 420.0;
  private double variation = 220.0;
  private double swirlScale = 2.2;
  private double gravity = 160.0;
  private double seed = 0.0;
  private double ior = 1.33;
  private double intensity = 2.6;
  private double glow = 0.28;
  private double shininess = 500.0;
  private double specularStrength = 1.0;

  private Matrix4 inverseTransform = new Matrix4();

  // ===== GC-FRIENDLY TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public SoapBubbleMaterial() {}

  public SoapBubbleMaterial(
      double thickness, double variation, double swirlScale, double gravity, double seed) {
    setThickness(thickness);
    this.variation = variation;
    this.swirlScale = swirlScale;
    this.gravity = gravity;
    this.seed = seed;
  }

  /** Film thickness in nanometers at a world point. */
  public double getFilmThickness(Point3 point) {
    inverseTransform.transformPoint(point, tempLocalPoint);
    double x = tempLocalPoint.x * swirlScale + seed;
    double y = tempLocalPoint.y * swirlScale + seed * 1.7;
    double z = tempLocalPoint.z * swirlScale + seed * 2.3;

    // Warped sine waves give flowing bands without any noise table
    double wx = x + 1.3 * Math.sin(1.7 * y + 0.9 * z);
    double wy = y + 1.3 * Math.sin(1.5 * z + 1.1 * x);
    double wz = z + 1.3 * Math.sin(1.9 * x + 0.7 * y);
    double swirl = (Math.sin(wx) + Math.sin(wy * 1.3) + Math.sin(wz * 0.8)) / 3.0;

    double value = thickness + variation * swirl - gravity * tempLocalPoint.y;
    return Math.max(30.0, value);
  }

  /**
   * Fraction of light reflected by the film for one color channel.
   *
   * @param filmThickness thickness in nanometers
   * @param cosI cosine of the incidence angle
   * @param channelShift 16 for red, 8 for green, 0 for blue
   */
  public double getFilmReflectance(double filmThickness, double cosI, int channelShift) {
    double wavelength = channelShift == 16 ? 650.0 : (channelShift == 8 ? 532.0 : 450.0);
    double cos = Math.max(0.0, Math.min(1.0, cosI));
    double cosT = Math.sqrt(1.0 - (1.0 - cos * cos) / (ior * ior));
    double s = Math.sin(2.0 * Math.PI * ior * filmThickness * cosT / wavelength);
    double m = 1.0 - cos;
    double f = F0 + (1.0 - F0) * m * m * m * m * m;
    double k = 4.0 * f * s * s;
    double reflectance = k / ((1.0 - f) * (1.0 - f) + k);
    return Math.min(1.0, reflectance * intensity);
  }

  /** Only the light source highlights, the film colors are added by the ray tracer. */
  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    if (light instanceof MuratAmbientLight) {
      return 0xFF000000;
    }
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction).normalize();
    tempViewDir.set(viewerPoint).subtract(point).normalize();
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();

    double specular =
        Math.pow(Math.max(0.0, normal.dot(tempHalfVec)), shininess)
            * specularStrength
            * tempLightProps.intensity;
    int value = (int) Math.max(0.0, Math.min(255.0, specular * 255.0));
    return 0xFF000000 | (value << 16) | (value << 8) | value;
  }

  @Override
  public double getTransparency() {
    return 1.0;
  }

  @Override
  public double getReflectivity() {
    return F0;
  }

  /** A film this thin does not bend light. */
  @Override
  public double getIndexOfRefraction() {
    return 1.0;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = tm != null ? tm : new Matrix4();
  }

  // ===== SETTERS/GETTERS =====

  public double getThickness() {
    return thickness;
  }

  public void setThickness(double thickness) {
    this.thickness = Math.max(30.0, thickness);
  }

  public double getVariation() {
    return variation;
  }

  public void setVariation(double variation) {
    this.variation = variation;
  }

  public double getSwirlScale() {
    return swirlScale;
  }

  public void setSwirlScale(double swirlScale) {
    this.swirlScale = swirlScale;
  }

  public double getGravity() {
    return gravity;
  }

  public void setGravity(double gravity) {
    this.gravity = gravity;
  }

  public double getSeed() {
    return seed;
  }

  public void setSeed(double seed) {
    this.seed = seed;
  }

  /** Index of refraction of the soap water, it only changes the colors. */
  public double getFilmIndex() {
    return ior;
  }

  public void setFilmIndex(double filmIndex) {
    this.ior = Math.max(1.0, filmIndex);
  }

  public double getIntensity() {
    return intensity;
  }

  public void setIntensity(double intensity) {
    this.intensity = Math.max(0.0, intensity);
  }

  public double getGlow() {
    return glow;
  }

  public void setGlow(double glow) {
    this.glow = Math.max(0.0, glow);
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

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("SoapBubbleMaterial soapbubble {\n");
    line(sb, "thickness", thickness);
    line(sb, "variation", variation);
    line(sb, "swirlScale", swirlScale);
    line(sb, "gravity", gravity);
    line(sb, "seed", seed);
    line(sb, "filmIndex", ior);
    line(sb, "intensity", intensity);
    line(sb, "glow", glow);
    line(sb, "shininess", shininess);
    line(sb, "specularStrength", specularStrength);
    sb.append("    }");
    return sb.toString();
  }

  private static void line(StringBuilder sb, String name, double value) {
    sb.append("        ").append(name).append(" = ").append(value).append(";\n");
  }
}
