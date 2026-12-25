package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * LambertMaterial - Matte, non-glossy surface with ambient and diffuse lighting. Zero-allocation
 * using packed ARGB integers.
 *
 * <p>Optional extras (all off by default, so existing scenes look exactly as before): roughness
 * (Oren-Nayar model for clay, plaster, moon-like surfaces: flatter, no dark edges), wrap (soft
 * shadow terminator, skin or wax) and sheen (brighter grazing angles, cloth and velvet). The
 * extras are written by toString() only when they are not zero.
 */
public class LambertMaterial implements Material {
  private int diffuseColorPacked;
  private double ambientCoefficient;
  private double diffuseCoefficient;

  private double reflectivity = 0.0;
  private final double ior = 1.0;
  private final double transparency = 0.0;

  // Pre-cached color components
  private int diffR, diffG, diffB;

  /** Oren-Nayar surface roughness, 0 = pure Lambert, 1 = very rough. */
  private double roughness = 0.0;

  /** Soft terminator amount, 0..1. 0 = hard Lambert. */
  private double wrap = 0.0;

  /** Grazing angle brightening, 0..1. 0 = off. */
  private double sheen = 0.0;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public LambertMaterial(int color) {
    this(color, 0.1, 1.0, 0.0);
  }

  public LambertMaterial(int color, double ambientCoeff, double diffuseCoeff) {
    this(color, ambientCoeff, diffuseCoeff, 0.0);
  }

  public LambertMaterial(int color, double ambientCoeff, double diffuseCoeff, double reflectivity) {
    this.diffuseColorPacked = color;
    this.ambientCoefficient = ambientCoeff;
    this.diffuseCoefficient = diffuseCoeff;

    this.diffR = (color >> 16) & 0xFF;
    this.diffG = (color >> 8) & 0xFF;
    this.diffB = color & 0xFF;

    this.reflectivity = reflectivity;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    // Lambertian shading uses world-space lighting
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    // 1. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    double intensity = tempLightProps.intensity;

    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;

    // 2. Ambient component
    int ambR = (int) (diffR * ambientCoefficient * lightR / 255.0);
    int ambG = (int) (diffG * ambientCoefficient * lightG / 255.0);
    int ambB = (int) (diffB * ambientCoefficient * lightB / 255.0);

    // 3. Ambient light check
    if (light instanceof MuratAmbientLight) {
      ambR = ambR > 255 ? 255 : (ambR < 0 ? 0 : ambR);
      ambG = ambG > 255 ? 255 : (ambG < 0 ? 0 : ambG);
      ambB = ambB > 255 ? 255 : (ambB < 0 ? 0 : ambB);
      return (0xFF000000 | (ambR << 16) | (ambG << 8) | ambB);
    }

    // 4. Diffuse component
    double nl = normal.dot(tempLightDir);
    double NdotL = Math.max(0, nl);
    double shade = NdotL;
    if (wrap > 0.0) {
      shade = Math.max(0.0, (nl + wrap) / (1.0 + wrap));
    }

    if ((roughness > 0.0 || sheen > 0.0) && viewerPos != null) {
      tempViewDir.set(viewerPos).subtract(point).normalize();
      double cosR = normal.dot(tempViewDir);

      if (roughness > 0.0 && NdotL > 0.0 && cosR > 0.0) {
        // Oren-Nayar: A + B * max(0, cos(phiI - phiR)) * sin(alpha) * tan(beta)
        double sinI2 = 1.0 - NdotL * NdotL;
        double sinR2 = 1.0 - cosR * cosR;
        double denom = Math.sqrt(sinI2 * sinR2);
        double cosPhi = 0.0;
        if (denom > 1e-6) {
          cosPhi = (tempViewDir.dot(tempLightDir) - NdotL * cosR) / denom;
          cosPhi = cosPhi < 0.0 ? 0.0 : cosPhi;
        }
        double cosAlpha = Math.min(NdotL, cosR);
        double cosBeta = Math.max(NdotL, cosR);
        double sinAlpha = Math.sqrt(Math.max(0.0, 1.0 - cosAlpha * cosAlpha));
        double tanBeta = Math.sqrt(Math.max(0.0, 1.0 - cosBeta * cosBeta)) / cosBeta;
        double s2 = roughness * roughness;
        double a = 1.0 - 0.5 * s2 / (s2 + 0.33);
        double b = 0.45 * s2 / (s2 + 0.09);
        shade *= a + b * cosPhi * sinAlpha * tanBeta;
      }

      if (sheen > 0.0 && shade > 0.0) {
        double edge = 1.0 - Math.max(0.0, cosR);
        shade *= 1.0 + 3.0 * sheen * edge * edge * edge;
      }
    }

    double diffFactor = diffuseCoefficient * shade * intensity;

    int dr = (int) (diffR * diffFactor * lightR / 255.0);
    int dg = (int) (diffG * diffFactor * lightG / 255.0);
    int db = (int) (diffB * diffFactor * lightB / 255.0);

    // 5. Combine ambient + diffuse
    int r = ambR + dr;
    int g = ambG + dg;
    int b = ambB + db;

    r = r > 255 ? 255 : (r < 0 ? 0 : r);
    g = g > 255 ? 255 : (g < 0 ? 0 : g);
    b = b > 255 ? 255 : (b < 0 ? 0 : b);

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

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

  // ===== SETTERS/GETTERS =====

  public int getColor() {
    return diffuseColorPacked;
  }

  public void setColor(int color) {
    this.diffuseColorPacked = color;
    this.diffR = (color >> 16) & 0xFF;
    this.diffG = (color >> 8) & 0xFF;
    this.diffB = color & 0xFF;
  }

  public void setAmbient(double ambientCoeff) {
    this.ambientCoefficient = ambientCoeff;
  }

  public double getAmbient() {
    return ambientCoefficient;
  }

  public void setDiffuse(double diffuseCoeff) {
    this.diffuseCoefficient = diffuseCoeff;
  }

  public double getDiffuse() {
    return diffuseCoefficient;
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = reflectivity;
  }

  public double getRoughness() {
    return roughness;
  }

  public void setRoughness(double roughness) {
    this.roughness = Math.max(0.0, Math.min(1.0, roughness));
  }

  public double getWrap() {
    return wrap;
  }

  public void setWrap(double wrap) {
    this.wrap = Math.max(0.0, Math.min(1.0, wrap));
  }

  public double getSheen() {
    return sheen;
  }

  public void setSheen(double sheen) {
    this.sheen = Math.max(0.0, Math.min(1.0, sheen));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("LambertMaterial lambert {\n");
    sb.append("        color = ").append(ColorUtil.toColorString(diffuseColorPacked)).append(";\n");
    sb.append("        ambient = ").append(ambientCoefficient).append(";\n");
    sb.append("        diffuse = ").append(diffuseCoefficient).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    if (roughness != 0.0) {
      sb.append("        roughness = ").append(roughness).append(";\n");
    }
    if (wrap != 0.0) {
      sb.append("        wrap = ").append(wrap).append(";\n");
    }
    if (sheen != 0.0) {
      sb.append("        sheen = ").append(sheen).append(";\n");
    }
    sb.append("    }");
    return sb.toString();
  }
}
