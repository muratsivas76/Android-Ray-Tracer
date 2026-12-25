package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * AmberMaterial - a uniform, resin/glass-like translucent material.
 *
 * <p>All lighting math is done in world space, exactly as the ray tracer provides it (see the fix
 * notes of the previous revision: mixing a local-space normal with a world-space light direction
 * is meaningless once the transform contains rotation or non-uniform scale).
 *
 * <p>Strengthening notes: 1. Depth color: the resin becomes deeper (deepColor) towards the edges
 * where the view path inside the material is longer, like real amber. 2. Wrapped diffuse (wrap):
 * light scatters inside the resin, so the shadow terminator is soft instead of hard. 3. Back glow
 * (glow): light source behind the object shines through it in the deep color. 4. The specular
 * highlight is now white (it was tinted by the base color). 5. shininess and specularStrength are
 * written by toString() now, so the scene round trip keeps them.
 */
public class AmberMaterial implements Material {
  private int baseColor;
  private double transparency;
  private double reflectivity;
  private double indexOfRefraction;
  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  private int baseR;
  private int baseG;
  private int baseB;

  /** Specular shininess exponent - higher = smaller, sharper highlight. */
  private double shininess = 64.0;

  /** Specular intensity multiplier. */
  private double specularStrength = 0.5;

  /** Color of the thick parts (edges) of the resin. */
  private int deepColor = 0xFFA83A00;

  private int deepR = 0xA8;
  private int deepG = 0x3A;
  private int deepB = 0x00;

  /** How far the edge color moves from baseColor to deepColor, 0..1. */
  private double depthStrength = 0.6;

  /** Soft terminator amount (wrapped diffuse), 0..1. 0 = hard Lambert. */
  private double wrap = 0.3;

  /** Strength of the light shining through from behind, 0..2. 0 = off. */
  private double glow = 0.35;

  /** Constant ambient term added by every light call. */
  private double ambient = 0.1;

  // ===== GC-FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Point3 tempLocalPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public AmberMaterial() {
    this.baseColor = 0xFFFFB038;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = (baseColor) & 0xFF;

    this.transparency = 0.5;
    this.reflectivity = 0.25;
    this.indexOfRefraction = 1.52;
    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  public AmberMaterial(
      int baseColor, double indexOfRefraction, double reflectivity, double transparency) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;

    this.transparency = transparency;
    this.reflectivity = reflectivity;
    this.indexOfRefraction = indexOfRefraction;
    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // point, normal and viewerPoint are already in world space, as supplied
    // by the ray tracer - no local-space transform is needed here.
    tempNormal.set(normal).normalize();

    // 1. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // 2. View direction - world point to world viewer, correct subtraction.
    tempViewDir.set(viewerPoint).subtract(point).normalize();

    // 3. Edge factor: 0 when looking straight at the surface, 1 at the silhouette.
    double rt = 1.0 - Math.max(0.0, tempNormal.dot(tempViewDir));
    double rim = rt * rt * (3.0 - 2.0 * rt);

    // 4. Resin color: deeper towards the edges.
    double depth = depthStrength * rt * rt;
    double colR = baseR + (deepR - baseR) * depth;
    double colG = baseG + (deepG - baseG) * depth;
    double colB = baseB + (deepB - baseB) * depth;

    // 5. Ambient light: no direction, only the soft edge glow.
    if (light instanceof MuratAmbientLight) {
      double total = ambient + intensity * 0.3 * rim;
      return pack(
          colR * total * lightR / 255.0, colG * total * lightG / 255.0, colB * total * lightB / 255.0);
    }

    // 6. Wrapped diffuse: light scatters inside the resin.
    double nl = tempNormal.dot(tempLightDir);
    double diffuse = Math.max(0.0, (nl + wrap) / (1.0 + wrap));

    // 7. Back glow: the light source is behind the object as seen from the viewer.
    double back = 0.0;
    if (glow > 0.0) {
      double vl = -tempViewDir.dot(tempLightDir);
      if (vl > 0.0) {
        double v2 = vl * vl;
        back = glow * v2 * v2;
      }
    }

    // 8. Specular term (Blinn-Phong half-vector), white, only on the lit side.
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double specAngle = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double specular = Math.pow(specAngle, shininess) * Math.min(1.0, Math.max(0.0, nl) * 10.0);

    double bodyLight = ambient + intensity * (0.7 * diffuse + 0.3 * rim);
    double specLight = intensity * specularStrength * specular * 255.0;
    double backLight = intensity * back;

    double r = (colR * bodyLight + deepR * backLight + specLight) * lightR / 255.0;
    double g = (colG * bodyLight + deepG * backLight + specLight) * lightG / 255.0;
    double b = (colB * bodyLight + deepB * backLight + specLight) * lightB / 255.0;

    return pack(r, g, b);
  }

  private static int pack(double r, double g, double b) {
    int ri = (int) r;
    int gi = (int) g;
    int bi = (int) b;
    ri = ri > 255 ? 255 : (ri < 0 ? 0 : ri);
    gi = gi > 255 ? 255 : (gi < 0 ? 0 : gi);
    bi = bi > 255 ? 255 : (bi < 0 ? 0 : bi);
    return (0xFF000000 | (ri << 16) | (gi << 8) | bi);
  }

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
    } else {
      this.objectTransform = tm;
    }
    this.inverseObjectTransform = this.objectTransform.inverse();
    this.inverseTransposeTransform = this.inverseObjectTransform.transpose();
  }

  public void setTransparency(double transparency) {
    this.transparency = transparency;
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = reflectivity;
  }

  public void setIndexOfRefraction(double indexOfRefraction) {
    this.indexOfRefraction = indexOfRefraction;
  }

  public void setBaseColor(int baseColor) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
  }

  public int getBaseColor() {
    return this.baseColor;
  }

  public void setShininess(double shininess) {
    this.shininess = shininess;
  }

  public double getShininess() {
    return this.shininess;
  }

  public void setSpecularStrength(double specularStrength) {
    this.specularStrength = specularStrength;
  }

  public double getSpecularStrength() {
    return this.specularStrength;
  }

  public void setDeepColor(int deepColor) {
    this.deepColor = deepColor;
    this.deepR = (deepColor >> 16) & 0xFF;
    this.deepG = (deepColor >> 8) & 0xFF;
    this.deepB = deepColor & 0xFF;
  }

  public int getDeepColor() {
    return this.deepColor;
  }

  public void setDepthStrength(double depthStrength) {
    this.depthStrength = Math.max(0.0, Math.min(1.0, depthStrength));
  }

  public double getDepthStrength() {
    return this.depthStrength;
  }

  public void setWrap(double wrap) {
    this.wrap = Math.max(0.0, Math.min(1.0, wrap));
  }

  public double getWrap() {
    return this.wrap;
  }

  public void setGlow(double glow) {
    this.glow = Math.max(0.0, Math.min(2.0, glow));
  }

  public double getGlow() {
    return this.glow;
  }

  public void setAmbient(double ambient) {
    this.ambient = Math.max(0.0, Math.min(1.0, ambient));
  }

  public double getAmbient() {
    return this.ambient;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("AmberMaterial amber {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        ior = ").append(indexOfRefraction).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("        deepColor = ").append(ColorUtil.toColorString(deepColor)).append(";\n");
    sb.append("        depthStrength = ").append(depthStrength).append(";\n");
    sb.append("        wrap = ").append(wrap).append(";\n");
    sb.append("        glow = ").append(glow).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
