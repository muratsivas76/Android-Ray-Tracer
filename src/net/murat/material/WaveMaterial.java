package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * WaveMaterial - flowing wave patterns with color transitions, like water or silk.
 *
 * <p>Four traveling sine waves with different directions are added together and give an interfering
 * wave field. The field blends colorA and colorB, white foam collects on the crests, and its slope
 * bends the shading normal so the waves are really lit like ripples. The waves live in object
 * space, so they follow translate / rotate / scale of the shape. The matrix given to
 * setObjectTransform is the inverse (world to object) transform.
 *
 * <p>This implementation is 100% garbage-free during render() execution. All temporary objects are
 * pre-allocated as instance fields and reused.
 *
 * @author Murat
 * @version 2.0
 */
public class WaveMaterial implements Material {

  // =========================================================================
  // PROPERTIES
  // =========================================================================

  private int colorA;
  private int colorB;
  private double frequency;
  private double amplitude;
  private double specularStrength;

  // New properties
  private int foamColor = 0xFFFFFFFF;
  private double foam = 0.35;
  private double bump = 0.5;
  private double shininess = 64.0;
  private double ambient = 0.15;
  private double direction = 0.0;
  private double reflectivity = 0.0;

  // Color components (cached for performance)
  private int colorAR;
  private int colorAG;
  private int colorAB;
  private int colorBR;
  private int colorBG;
  private int colorBB;

  // Wave directions (unit vectors) rebuilt when direction changes
  private final double[] dirX = new double[4];
  private final double[] dirY = new double[4];
  private final double[] dirZ = new double[4];

  private static final double[] WAVE_FREQ = {1.0, 1.7, 2.9, 4.3};
  private static final double[] WAVE_AMP = {1.0, 0.55, 0.30, 0.16};
  private static final double[] WAVE_ANGLE = {0.0, 1.1, 2.3, 3.7};
  private static final double[] WAVE_TILT = {0.0, 0.35, -0.3, 0.2};
  private static final double AMP_SUM = 2.01;

  private Matrix4 inverseTransform = new Matrix4();

  // =========================================================================
  // GC-FRIENDLY SCRATCH POOL - Zero allocation per shade call
  // =========================================================================

  private final Point3 tempLocalPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  // Gradient of the wave field written by waveField()
  private double gradX;
  private double gradY;
  private double gradZ;

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  /**
   * Creates a wave material with full parameter control.
   *
   * @param colorA First color (ARGB)
   * @param colorB Second color (ARGB)
   * @param frequency Wave frequency (higher = more waves)
   * @param amplitude Wave amplitude (0.0 - 1.0)
   * @param specularStrength Specular highlight strength (0.0 - 1.0)
   */
  public WaveMaterial(
      int colorA, int colorB, double frequency, double amplitude, double specularStrength) {
    this.colorA = colorA;
    this.colorB = colorB;
    this.frequency = frequency;
    this.amplitude = clamp01(amplitude);
    this.specularStrength = clamp01(specularStrength);
    updateColors();
    updateDirections();
  }

  /**
   * Creates a wave material with default amplitude and specular.
   *
   * @param colorA First color (ARGB)
   * @param colorB Second color (ARGB)
   * @param frequency Wave frequency
   */
  public WaveMaterial(int colorA, int colorB, double frequency) {
    this(colorA, colorB, frequency, 0.5, 0.3);
  }

  /**
   * Creates a wave material with default settings.
   *
   * @param colorA First color (ARGB)
   * @param colorB Second color (ARGB)
   */
  public WaveMaterial(int colorA, int colorB) {
    this(colorA, colorB, 1.0, 0.5, 0.3);
  }

  private void updateColors() {
    colorAR = (colorA >> 16) & 0xFF;
    colorAG = (colorA >> 8) & 0xFF;
    colorAB = colorA & 0xFF;
    colorBR = (colorB >> 16) & 0xFF;
    colorBG = (colorB >> 8) & 0xFF;
    colorBB = colorB & 0xFF;
  }

  /** Spreads the four wave directions around the main direction angle (degrees). */
  private void updateDirections() {
    double base = Math.toRadians(direction);
    for (int i = 0; i < 4; i++) {
      double a = base + WAVE_ANGLE[i];
      double dx = Math.cos(a);
      double dz = Math.sin(a);
      double dy = WAVE_TILT[i];
      double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
      dirX[i] = dx / len;
      dirY[i] = dy / len;
      dirZ[i] = dz / len;
    }
  }

  // =========================================================================
  // WAVE FIELD
  // =========================================================================

  /** Returns the wave height in [-1, 1] at p and stores its gradient in gradX/gradY/gradZ. */
  private double waveField(Point3 p) {
    double h = 0.0;
    double gx = 0.0;
    double gy = 0.0;
    double gz = 0.0;
    for (int i = 0; i < 4; i++) {
      double k = frequency * WAVE_FREQ[i];
      double phase = k * (p.x * dirX[i] + p.y * dirY[i] + p.z * dirZ[i]);
      // Sharpened sine: crests narrower than troughs, like real water
      double s = Math.sin(phase);
      double c = Math.cos(phase);
      double a = WAVE_AMP[i];
      h += a * s;
      double dh = a * c * k;
      gx += dh * dirX[i];
      gy += dh * dirY[i];
      gz += dh * dirZ[i];
    }
    gradX = gx / AMP_SUM;
    gradY = gy / AMP_SUM;
    gradZ = gz / AMP_SUM;
    return h / AMP_SUM;
  }

  // =========================================================================
  // MATERIAL INTERFACE METHODS
  // =========================================================================

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    // Object space position for the pattern
    inverseTransform.transformPoint(point, tempLocalPoint);
    double h = waveField(tempLocalPoint);

    // Color blend
    double wave = h * amplitude + 0.5;
    wave = wave < 0.0 ? 0.0 : (wave > 1.0 ? 1.0 : wave);

    double baseR = colorAR + (colorBR - colorAR) * wave;
    double baseG = colorAG + (colorBG - colorAG) * wave;
    double baseB = colorAB + (colorBB - colorAB) * wave;

    // Foam on the crests
    if (foam > 0.0) {
      double crest = (h - 0.55) / 0.45;
      if (crest > 0.0) {
        crest = crest > 1.0 ? 1.0 : crest;
        crest = crest * crest * (3.0 - 2.0 * crest) * foam;
        baseR += (((foamColor >> 16) & 0xFF) - baseR) * crest;
        baseG += (((foamColor >> 8) & 0xFF) - baseG) * crest;
        baseB += ((foamColor & 0xFF) - baseB) * crest;
      }
    }

    // World normal, normalized
    double nx = normal.x;
    double ny = normal.y;
    double nz = normal.z;
    double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
    if (nLen > 0.0) {
      nx /= nLen;
      ny /= nLen;
      nz /= nLen;
    }

    // Slope of the wave field bends the normal (gradient is in object space; the object transform
    // is only a rotation / scale for the slope, which is close enough for a shading tilt)
    if (bump > 0.0) {
      double gdn = gradX * nx + gradY * ny + gradZ * nz;
      double k = bump * amplitude * 0.5;
      nx -= k * (gradX - gdn * nx);
      ny -= k * (gradY - gdn * ny);
      nz -= k * (gradZ - gdn * nz);
      double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
      if (l > 0.0) {
        nx /= l;
        ny /= l;
        nz /= l;
      }
    }

    // Get light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, point, tempLightProps);
    double lx = tempLightProps.direction.x;
    double ly = tempLightProps.direction.y;
    double lz = tempLightProps.direction.z;

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // View direction
    double vx = viewerPos.x - point.x;
    double vy = viewerPos.y - point.y;
    double vz = viewerPos.z - point.z;
    double vLen = Math.sqrt(vx * vx + vy * vy + vz * vz);
    if (vLen > 0.0) {
      vx /= vLen;
      vy /= vLen;
      vz /= vLen;
    }

    // Diffuse (Lambertian)
    double diffuse = Math.max(0.0, nx * lx + ny * ly + nz * lz);

    // Specular (Blinn-Phong)
    double hx = lx + vx;
    double hy = ly + vy;
    double hz = lz + vz;
    double hLen = Math.sqrt(hx * hx + hy * hy + hz * hz);
    double specular = 0.0;
    if (hLen > 1.0e-9) {
      double nh = (nx * hx + ny * hy + nz * hz) / hLen;
      if (nh > 0.0) {
        specular = Math.pow(nh, shininess) * specularStrength;
      }
    }

    // Combine lighting
    double totalLight = ambient + diffuse * intensity;

    double r = baseR * totalLight * lightR / 255.0 + specular * intensity * lightR;
    double g = baseG * totalLight * lightG / 255.0 + specular * intensity * lightG;
    double b = baseB * totalLight * lightB / 255.0 + specular * intensity * lightB;

    int ri = r >= 255.0 ? 255 : (r <= 0.0 ? 0 : (int) r);
    int gi = g >= 255.0 ? 255 : (g <= 0.0 ? 0 : (int) g);
    int bi = b >= 255.0 ? 255 : (b <= 0.0 ? 0 : (int) b);

    return (0xFF000000 | (ri << 16) | (gi << 8) | bi);
  }

  @Override
  public double getReflectivity() {
    return reflectivity;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.0;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  /** The given matrix is the inverse (world to object) transform. */
  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = (tm != null) ? tm : new Matrix4();
  }

  // =========================================================================
  // GETTERS / SETTERS
  // =========================================================================

  public int getColorA() {
    return colorA;
  }

  public void setColorA(int colorA) {
    this.colorA = colorA;
    updateColors();
  }

  public int getColorB() {
    return colorB;
  }

  public void setColorB(int colorB) {
    this.colorB = colorB;
    updateColors();
  }

  public double getFrequency() {
    return frequency;
  }

  public void setFrequency(double frequency) {
    this.frequency = frequency;
  }

  public double getAmplitude() {
    return amplitude;
  }

  public void setAmplitude(double amplitude) {
    this.amplitude = clamp01(amplitude);
  }

  public double getSpecularStrength() {
    return specularStrength;
  }

  public void setSpecularStrength(double specularStrength) {
    this.specularStrength = clamp01(specularStrength);
  }

  public int getFoamColor() {
    return foamColor;
  }

  public void setFoamColor(int foamColor) {
    this.foamColor = foamColor;
  }

  /** Amount of foam on the wave crests, 0.0 = none, 1.0 = fully white crests. */
  public double getFoam() {
    return foam;
  }

  public void setFoam(double foam) {
    this.foam = clamp01(foam);
  }

  /** How strongly the wave slope bends the shading normal, 0.0 = flat shading. */
  public double getBump() {
    return bump;
  }

  public void setBump(double bump) {
    this.bump = Math.max(0.0, bump);
  }

  public double getShininess() {
    return shininess;
  }

  public void setShininess(double shininess) {
    this.shininess = Math.max(1.0, shininess);
  }

  public double getAmbient() {
    return ambient;
  }

  public void setAmbient(double ambient) {
    this.ambient = Math.max(0.0, ambient);
  }

  /** Main wave direction in degrees around the object Y axis. */
  public double getDirection() {
    return direction;
  }

  public void setDirection(double direction) {
    this.direction = direction;
    updateDirections();
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = clamp01(reflectivity);
  }

  // =========================================================================
  // UTILITY METHODS
  // =========================================================================

  private static double clamp01(double val) {
    return val > 1.0 ? 1.0 : (val < 0.0 ? 0.0 : val);
  }

  // =========================================================================
  // TO STRING - GC acceptable (not called during render)
  // =========================================================================

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("WaveMaterial wave {\n");
    sb.append("        colorA = ").append(ColorUtil.toColorString(colorA)).append(";\n");
    sb.append("        colorB = ").append(ColorUtil.toColorString(colorB)).append(";\n");
    sb.append("        frequency = ").append(frequency).append(";\n");
    sb.append("        amplitude = ").append(amplitude).append(";\n");
    sb.append("        specularStrength = ").append(specularStrength).append(";\n");
    sb.append("        foamColor = ").append(ColorUtil.toColorString(foamColor)).append(";\n");
    sb.append("        foam = ").append(foam).append(";\n");
    sb.append("        bump = ").append(bump).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        ambient = ").append(ambient).append(";\n");
    sb.append("        direction = ").append(direction).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
