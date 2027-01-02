package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * ColoredGlassMaterial.java
 *
 * <p>A high-performance, production-ready dielectric material that provides rich glass/crystal
 * shading with integrated lens distortion and chromatic fringing simulation. Fully compatible with
 * Java 6/8 and optimized for zero-allocation rendering loops.
 *
 * <p>Fixed: Removed ring artifacts by smoothing fresnel and rim transitions.
 *
 * <p>Shading layers: depth tinted body, wrapped diffuse, light focused through the glass, studio
 * environment reflection, two-lobe specular and chromatic edge fringe. All lighting is evaluated in
 * world space; the object transform only drives the fringe pattern, so it turns with the shape.
 *
 * <p>Optional see-through mode (tintedTransparency): returns a partial alpha so the engine blends
 * whatever is behind the shape with the glass color.
 */
public class ColoredGlassMaterial implements Material {

  private int baseColor;
  private int specularColor;
  private double transparency;
  private double reflectivity;
  private double indexOfRefraction;

  // ===== TRANSFORM MATRICES =====
  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;
  private boolean hasTransform = false;

  private int baseR, baseG, baseB;
  private int specR, specG, specB;

  private double shininess = 512.0;
  private double specularStrength = 6.0;

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double colorDepth = 1.6; // Color saturation toward the edges
  private double glowStrength = 0.55; // Light focused through the glass
  private double envStrength = 0.8; // Studio environment reflection
  private double fringeStrength = 1.0; // Chromatic edge fringe
  private boolean tintedTransparency = false; // Colored see-through mode

  // ===== GC-FRIENDLY ZERO-ALLOCATION TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempIncidentDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Point3 tempPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Vector3 tempRefractDir = new Vector3();
  private final Vector3 tempPatternDir = new Vector3();

  /** Default constructor creating a premium clear crown-glass material. */
  public ColoredGlassMaterial() {
    this(0xFFFFFFFF, 0xFFFFFFFF, 0.0, 0.4, 1.52, 512.0, 6.0);
  }

  /** Complete full-parameter constructor. */
  public ColoredGlassMaterial(
      int baseColorPacked,
      int specularColorPacked,
      double transparency,
      double reflectivity,
      double indexOfRefraction,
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
    this.indexOfRefraction = indexOfRefraction;
    this.reflectivity = reflectivity;
    this.transparency = transparency;
    this.shininess = shininess;
    this.specularStrength = specularStrength;

    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  /** Simplified convenience constructor. */
  public ColoredGlassMaterial(
      int baseColorPacked, double transparency, double reflectivity, double indexOfRefraction) {
    this(baseColorPacked, 0xFFFFFFFF, transparency, reflectivity, indexOfRefraction, 512.0, 6.0);
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // The engine already passes world space data. Lighting must stay in world space.
    Point3 worldPoint = tempPoint;
    Vector3 worldNormal = tempNormal;
    worldPoint.set(point);
    worldNormal.set(normal).normalize();

    // Light properties in world space
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction).normalize();

    // Ambient lights have no direction, so they must not produce highlights
    boolean isAmbient =
        light instanceof MuratAmbientLight || tempLightDir.lengthSquared() == 0.0;

    int lightColor = tempLightProps.color;
    double lightR = ((lightColor >> 16) & 0xFF) / 255.0;
    double lightG = ((lightColor >> 8) & 0xFF) / 255.0;
    double lightB = (lightColor & 0xFF) / 255.0;
    double intensity = clamp01(tempLightProps.intensity);

    // View direction and incident ray in world space
    tempViewDir.set(viewerPoint).subtract(worldPoint).normalize();
    tempIncidentDir.set(tempViewDir).negate();

    // Back faces (seen from inside) use the flipped normal
    if (worldNormal.dot(tempViewDir) < 0.0) {
      worldNormal.negate();
    }

    double nv = clamp01(worldNormal.dot(tempViewDir));
    double rim = 1.0 - nv;

    // ===== SMOOTH FRESNEL (SCHLICK) =====
    double r0 = (1.0 - indexOfRefraction) / (1.0 + indexOfRefraction);
    r0 = r0 * r0;
    double rim2 = rim * rim;
    double fresnel = r0 + (1.0 - r0) * rim2 * rim2 * rim;

    // SMOOTH RIM - smoothstep: 3t^2 - 2t^3
    double smoothRim = rim2 * (3.0 - 2.0 * rim);

    // ===== DEPTH TINT: hue gets richer where the light travels longer =====
    double path = 1.0 + Math.max(0.0, colorDepth) * smoothRim;
    double tintR = Math.pow(baseR / 255.0, path);
    double tintG = Math.pow(baseG / 255.0, path);
    double tintB = Math.pow(baseB / 255.0, path);

    // ===== STUDIO ENVIRONMENT REFLECTION =====
    double twoNv = 2.0 * worldNormal.dot(tempViewDir);
    double reflY = twoNv * worldNormal.y - tempViewDir.y;
    double reflX = twoNv * worldNormal.x - tempViewDir.x;

    double sky = smoothstep(-0.35, 0.9, reflY);
    // Two soft boxes: one above, one on the upper left
    double topBox =
        smoothstep(0.50, 0.75, reflY) * (1.0 - smoothstep(0.25, 0.55, Math.abs(reflX)));
    double sideBox =
        smoothstep(0.55, 0.75, -reflX)
            * (1.0 - smoothstep(0.90, 0.98, -reflX))
            * smoothstep(-0.2, 0.25, reflY);

    double mirror = 0.10 + 0.90 * fresnel + reflectivity * 0.25;
    double env = envStrength * (sky * mirror + (topBox * 0.55 + sideBox * 0.40) * (0.35 + mirror));

    // ===== CHROMATIC LENSING =====
    // Both calls mutate tempRefractDir in place
    tempRefractDir.set(tempIncidentDir);
    if (!tempRefractDir.refract(worldNormal, 1.0, indexOfRefraction)) {
      tempRefractDir.reflect(worldNormal);
    }

    // The fringe pattern follows the object (matrix is the inverse object transform)
    tempPatternDir.set(tempRefractDir);
    if (hasTransform) {
      objectTransform.transformDirection(tempPatternDir, tempPatternDir);
      tempPatternDir.normalize();
    }
    double waveOffset = (tempPatternDir.x + tempPatternDir.z) * 2.0;

    double fringe = smoothRim * fringeStrength * 0.22;
    double fringeR = fringe * Math.abs(Math.sin(nv * 6.0 + waveOffset)) * 150.0;
    double fringeG = fringe * Math.abs(Math.sin(nv * 6.0 + waveOffset + 2.09)) * 180.0;
    double fringeB = fringe * Math.abs(Math.sin(nv * 6.0 + waveOffset + 4.18)) * 200.0;

    // ===== SEE-THROUGH MODE =====
    // The engine asks for alpha with an ambient probe light and blends the background itself
    if (isAmbient && tintedTransparency && transparency > 0.1) {
      return seeThroughColor(tintR, tintG, tintB, nv, smoothRim, env, fringeR, fringeG, fringeB);
    }

    double bodyLight;
    double glow = 0.0;
    double specular = 0.0;

    if (isAmbient) {
      bodyLight = 0.10 + 0.25 * intensity;
      env *= 0.35 * intensity;
    } else {
      double nl = worldNormal.dot(tempLightDir);

      // Wrapped diffuse gives volume without a hard terminator
      double wrap = clamp01((nl + 0.4) / 1.4);
      bodyLight = 0.08 + (0.62 * wrap * wrap + nv * nv * transparency * 0.3) * intensity;

      // Light entering on the lit side gathers on the opposite side
      double back = clamp01(-nl * 0.8 + 0.35) * clamp01(-tempViewDir.dot(tempLightDir) + 0.75);
      glow = glowStrength * back * back * (0.35 + 0.65 * nv) * intensity;

      // Sharp core plus a soft halo
      tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
      double specAngle = Math.max(0.0, worldNormal.dot(tempHalfVec));
      double sharp = Math.pow(specAngle, shininess) * specularStrength;
      double halo = Math.pow(specAngle, Math.max(1.0, shininess * 0.08)) * 0.22;
      specular = (sharp + halo) * tempLightProps.intensity;

      env *= 0.35 + 0.65 * intensity;
    }

    double fresnelEdge = smoothRim * reflectivity * 0.25;

    // Glow is brighter than the body color, so lift it slightly toward white
    double r =
        255.0 * (tintR * (bodyLight + glow) + glow * glow * 0.25 + env * (0.55 + 0.45 * tintR)
            + fresnelEdge * tintR);
    double g =
        255.0 * (tintG * (bodyLight + glow) + glow * glow * 0.25 + env * (0.55 + 0.45 * tintG)
            + fresnelEdge * tintG);
    double b =
        255.0 * (tintB * (bodyLight + glow) + glow * glow * 0.25 + env * (0.55 + 0.45 * tintB)
            + fresnelEdge * tintB);

    r = (r + fringeR) * lightR + specR * specular * lightR;
    g = (g + fringeG) * lightG + specG * specular * lightG;
    b = (b + fringeB) * lightB + specB * specular * lightB;

    return (0xFF000000 | (toChannel(r) << 16) | (toChannel(g) << 8) | toChannel(b));
  }

  /** Glass color and coverage used by the engine's straight-through alpha blending. */
  private int seeThroughColor(
      double tintR,
      double tintG,
      double tintB,
      double nv,
      double smoothRim,
      double env,
      double fringeR,
      double fringeG,
      double fringeB) {
    // Fixed studio key light, because this path receives no scene light
    tempHalfVec.set(-0.5, 0.7, 0.5).normalize().add(tempViewDir).normalize();
    double specAngle = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double gloss =
        Math.pow(specAngle, shininess * 0.5) + Math.pow(specAngle, shininess * 0.05) * 0.15;
    gloss *= Math.min(1.0, specularStrength * 0.25);

    double body = 0.45 + 0.45 * nv;
    double r = 255.0 * (tintR * body + env * 0.6) + fringeR + specR * gloss;
    double g = 255.0 * (tintG * body + env * 0.6) + fringeG + specG * gloss;
    double b = 255.0 * (tintB * body + env * 0.6) + fringeB + specB * gloss;

    double opacity = 1.0 - clamp01(transparency);
    double coverage = 0.18 + 0.82 * opacity;
    coverage += (1.0 - coverage) * clamp01(smoothRim * 0.75 + gloss + env * 0.35);

    // Alpha must stay below 255, otherwise the engine does not blend
    int a = Math.min(254, Math.max(1, (int) (coverage * 255.0)));

    return ((a << 24) | (toChannel(r) << 16) | (toChannel(g) << 8) | toChannel(b));
  }

  private static double clamp01(double v) {
    return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
  }

  private static double smoothstep(double edge0, double edge1, double v) {
    double t = clamp01((v - edge0) / (edge1 - edge0));
    return t * t * (3.0 - 2.0 * t);
  }

  private static int toChannel(double v) {
    return v <= 0.0 ? 0 : (v >= 255.0 ? 255 : (int) v);
  }

  @Override
  public double getTransparency() {
    return this.transparency;
  }

  @Override
  public double getReflectivity() {
    return this.reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return this.indexOfRefraction;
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
    // inverse() returns null for a singular matrix
    this.inverseTransposeTransform =
        this.inverseObjectTransform == null
            ? new Matrix4()
            : this.inverseObjectTransform.inverseTransposeForNormal();
  }

  // ===== GETTERS/SETTERS =====
  public int getBaseColor() {
    return this.baseColor;
  }

  public void setBaseColor(int baseColorPacked) {
    this.baseColor = baseColorPacked;
    this.baseR = (baseColorPacked >> 16) & 0xFF;
    this.baseG = (baseColorPacked >> 8) & 0xFF;
    this.baseB = baseColorPacked & 0xFF;
  }

  public int getSpecularColor() {
    return this.specularColor;
  }

  public void setSpecularColor(int specularColorPacked) {
    this.specularColor = specularColorPacked;
    this.specR = (specularColorPacked >> 16) & 0xFF;
    this.specG = (specularColorPacked >> 8) & 0xFF;
    this.specB = specularColorPacked & 0xFF;
  }

  public void setTransparency(double transparency) {
    this.transparency = transparency;
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = reflectivity;
  }

  public void setIndexOfRefraction(double ior) {
    this.indexOfRefraction = ior;
  }

  public void setShininess(double shininess) {
    this.shininess = shininess;
  }

  public double getShininess() {
    return this.shininess;
  }

  public void setSpecularStrength(double strength) {
    this.specularStrength = strength;
  }

  public double getSpecularStrength() {
    return this.specularStrength;
  }

  public void setColorDepth(double colorDepth) {
    this.colorDepth = colorDepth;
  }

  public double getColorDepth() {
    return this.colorDepth;
  }

  public void setGlowStrength(double glowStrength) {
    this.glowStrength = glowStrength;
  }

  public double getGlowStrength() {
    return this.glowStrength;
  }

  public void setEnvStrength(double envStrength) {
    this.envStrength = envStrength;
  }

  public double getEnvStrength() {
    return this.envStrength;
  }

  public void setFringeStrength(double fringeStrength) {
    this.fringeStrength = fringeStrength;
  }

  public double getFringeStrength() {
    return this.fringeStrength;
  }

  public void setTintedTransparency(boolean tintedTransparency) {
    this.tintedTransparency = tintedTransparency;
  }

  public boolean isTintedTransparency() {
    return this.tintedTransparency;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("ColoredGlassMaterial cglass {\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColor))
        .append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ior = ").append(indexOfRefraction).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("        colorDepth = ").append(colorDepth).append(";\n");
    sb.append("        glowStrength = ").append(glowStrength).append(";\n");
    sb.append("        envStrength = ").append(envStrength).append(";\n");
    sb.append("        fringeStrength = ").append(fringeStrength).append(";\n");
    sb.append("        tintedTransparency = ").append(tintedTransparency).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
