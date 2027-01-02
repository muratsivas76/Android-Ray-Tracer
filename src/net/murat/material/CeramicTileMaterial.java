package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * CeramicTileMaterial - High performance PBR-style tile rendering engine. Implements Material
 * interface with pure integer ARGB operations using ColorUtil. Zero GC overhead, fully optimized
 * for Java 6-8 environments.
 *
 * <p>Optimization notes: 1. Uses LightProperties for zero-allocation light calculations 2. All
 * lighting math is done in world space (no local-space mixing) 3. Pre-allocated temp objects for
 * GC-friendly operation 4. All color operations use ColorUtil for consistency and performance 5.
 * Preserves all original visual behavior while optimizing performance
 */
public class CeramicTileMaterial implements Material {
  // Packed ARGB colors (0xAARRGGBB)
  private final int tileColor;
  private final int groutColor;

  // Tile color as given by the caller, written by toString so that saving does not re-saturate
  private final int sourceTileColor;

  // Hand painted motif on the tiles (false = plain tiles)
  private boolean motifEnabled = true;

  // true = the tile pattern moves, rotates and scales together with the shape
  // false = the pattern stays fixed in world space (old behavior)
  private boolean followObjectTransform = true;

  // Images of the world X, Y, Z axes under the inverse object transform (identity by default)
  private Matrix4 inverseTransform;
  private double axx = 1.0, axy = 0.0, axz = 0.0;
  private double ayx = 0.0, ayy = 1.0, ayz = 0.0;
  private double azx = 0.0, azy = 0.0, azz = 1.0;

  // Ambient light strength on the tile face (the grout gets GROUT_AMBIENT_RATIO times this)
  private double ambientCoeff = DEFAULT_AMBIENT_COEFF;

  private static final double DEFAULT_AMBIENT_COEFF = 0.2;
  private static final double GROUT_AMBIENT_RATIO = 1.5;

  // Motif paints
  private static final int COBALT = 0xFF1E4C9A;
  private static final int TURQUOISE = 0xFF149C9A;
  private static final int CORAL = 0xFFC0392B;
  private static final int PAINT_WHITE = 0xFFFDFBF4;
  private static final double SOFT = 0.012; // edge softness of the painted shapes
  private static final double BEVEL = 0.07; // rounded tile edge, as a fraction of the tile

  // Material properties
  private final double tileSize;
  private final double groutWidth;
  private final double tileRoughness;
  private final double groutRoughness;
  private final double tileSpecular;
  private final double groutSpecular;
  private final double fresnelIntensity;
  private final double normalMicroFacet;
  private final double reflectionSharpness;
  private final double energyConservation;

  // Default values
  private static final int DEFAULT_TILE_COLOR = 0xFFF5F5FF; // Ice white
  private static final int DEFAULT_GROUT_COLOR = 0xFF464650; // Dark gray
  private static final double DEFAULT_TILE_SIZE = 0.6;
  private static final double DEFAULT_GROUT_WIDTH = 0.03;
  private static final double DEFAULT_TILE_ROUGHNESS = 0.1;
  private static final double DEFAULT_GROUT_ROUGHNESS = 0.6;
  private static final double DEFAULT_TILE_SPECULAR = 0.5;
  private static final double DEFAULT_GROUT_SPECULAR = 0.3;
  private static final double DEFAULT_FRESNEL = 0.9;
  private static final double DEFAULT_MICRO_FACET = 0.02;
  private static final double DEFAULT_SHARPNESS = 0.95;
  private static final double DEFAULT_ENERGY = 1.0;

  // ===== GC-FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();

  // Constructors
  public CeramicTileMaterial() {
    this(
        DEFAULT_TILE_COLOR,
        DEFAULT_GROUT_COLOR,
        DEFAULT_TILE_SIZE,
        DEFAULT_GROUT_WIDTH,
        DEFAULT_TILE_ROUGHNESS,
        DEFAULT_GROUT_ROUGHNESS,
        DEFAULT_TILE_SPECULAR,
        DEFAULT_GROUT_SPECULAR,
        DEFAULT_FRESNEL,
        DEFAULT_MICRO_FACET,
        DEFAULT_SHARPNESS,
        DEFAULT_ENERGY);
  }

  public CeramicTileMaterial(
      int tileColor,
      int groutColor,
      double tileSize,
      double groutWidth,
      double tileRoughness,
      double groutRoughness) {
    this(
        tileColor,
        groutColor,
        tileSize,
        groutWidth,
        tileRoughness,
        groutRoughness,
        DEFAULT_TILE_SPECULAR,
        DEFAULT_GROUT_SPECULAR,
        DEFAULT_FRESNEL,
        DEFAULT_MICRO_FACET,
        DEFAULT_SHARPNESS,
        DEFAULT_ENERGY);
  }

  public CeramicTileMaterial(
      int tileColor,
      int groutColor,
      double tileSize,
      double groutWidth,
      double tileRoughness,
      double groutRoughness,
      double tileSpecular,
      double groutSpecular) {
    this(
        tileColor,
        groutColor,
        tileSize,
        groutWidth,
        tileRoughness,
        groutRoughness,
        tileSpecular,
        groutSpecular,
        DEFAULT_FRESNEL,
        DEFAULT_MICRO_FACET,
        DEFAULT_SHARPNESS,
        DEFAULT_ENERGY);
  }

  // Full constructor
  public CeramicTileMaterial(
      int tileColor,
      int groutColor,
      double tileSize,
      double groutWidth,
      double tileRoughness,
      double groutRoughness,
      double tileSpecular,
      double groutSpecular,
      double fresnelIntensity,
      double normalMicroFacet,
      double reflectionSharpness,
      double energyConservation) {
    this.sourceTileColor = tileColor;
    // Boost tile color saturation slightly (multiply by 1.2)
    this.tileColor = ColorUtil.enhanceColorSaturation(tileColor, 1.2f);
    this.groutColor = groutColor;
    this.tileSize = Math.max(0.1, tileSize);
    this.groutWidth = Math.max(0.01, Math.min(0.1, groutWidth));
    this.tileRoughness = clamp(tileRoughness, 0.01, 1.0);
    this.groutRoughness = clamp(groutRoughness, 0.01, 1.0);
    this.tileSpecular = clamp(tileSpecular, 0.0, 1.0);
    this.groutSpecular = clamp(groutSpecular, 0.0, 1.0);
    this.fresnelIntensity = clamp(fresnelIntensity, 0.0, 1.0);
    this.normalMicroFacet = clamp(normalMicroFacet, 0.0, 0.1);
    this.reflectionSharpness = clamp(reflectionSharpness, 0.5, 1.0);
    this.energyConservation = clamp(energyConservation, 0.8, 1.0);
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    // point, normal and viewerPos are in world space. Lighting is done in world space,
    // only the tile pattern is looked up in object space.
    tempNormal.set(normal).normalize();

    boolean follow = followObjectTransform && inverseTransform != null;
    Point3 patternPoint = point;
    tempLocalNormal.set(tempNormal);
    if (follow) {
      inverseTransform.transformPoint(point, tempLocalPoint);
      patternPoint = tempLocalPoint;
      toLocalNormal(tempNormal, tempLocalNormal);
    }

    // 1. UV mapping for tile pattern
    double invTileSize = 1.0 / tileSize;
    // Project along the dominant axis of the normal, so walls are tiled too
    double ax = Math.abs(tempLocalNormal.x);
    double ay = Math.abs(tempLocalNormal.y);
    double az = Math.abs(tempLocalNormal.z);
    int axis = (ay >= ax && ay >= az) ? 1 : (ax >= az ? 0 : 2);
    double pu = (axis == 0) ? patternPoint.z : patternPoint.x;
    double pv = (axis == 1) ? patternPoint.z : patternPoint.y;

    double u = ((pu % tileSize) + tileSize) % tileSize * invTileSize;
    double v = ((pv % tileSize) + tileSize) % tileSize * invTileSize;

    double groutRatio = groutWidth * invTileSize;
    double invGroutRatio = 1.0 - groutRatio;

    boolean isGrout = (u < groutRatio || u > invGroutRatio || v < groutRatio || v > invGroutRatio);

    // 2. Select material properties
    int baseColor;
    if (isGrout) {
      // Sandy grain in the grout
      double grain = noise((int) Math.floor(pu * 90.0), (int) Math.floor(pv * 90.0));
      baseColor = ColorUtil.multiply(groutColor, (float) (0.85 + 0.3 * grain));
    } else {
      // Position inside the visible tile face, both in [-1, 1]
      double span = 1.0 - 2.0 * groutRatio;
      double x = (u - groutRatio) / span * 2.0 - 1.0;
      double y = (v - groutRatio) / span * 2.0 - 1.0;
      baseColor = motifEnabled ? paintMotif(x, y) : tileColor;

      // Every tile comes out of the kiln with a slightly different shade
      double kiln = noise((int) Math.floor(pu * invTileSize), (int) Math.floor(pv * invTileSize));
      baseColor = ColorUtil.multiply(baseColor, (float) (0.93 + 0.07 * kiln));
    }
    double roughness = isGrout ? groutRoughness : tileRoughness;
    double specularIntensity = isGrout ? groutSpecular : tileSpecular;

    // 3. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // 4. View direction - world point to world viewer, correct subtraction.
    tempViewDir.set(viewerPos).subtract(point).normalize();

    // 5. Micro-facet perturbation: wavy glaze and rounded tile edges
    double nx = tempNormal.x;
    double ny = tempNormal.y;
    double nz = tempNormal.z;

    if (!isGrout) {
      double wave = normalMicroFacet * 1.5;
      double tiltU = wave * Math.sin(pu * 11.0 + pv * 5.0) + edgeTilt(u, groutRatio, invGroutRatio);
      double tiltV = wave * Math.cos(pv * 13.0 - pu * 4.0) + edgeTilt(v, groutRatio, invGroutRatio);

      // The perturbation is applied in pattern space, so it turns with the tiles
      double mx = tempLocalNormal.x;
      double my = tempLocalNormal.y;
      double mz = tempLocalNormal.z;

      if (axis == 0) {
        mz += tiltU;
        my += tiltV;
      } else if (axis == 1) {
        mx += tiltU;
        mz += tiltV;
      } else {
        mx += tiltU;
        my += tiltV;
      }

      // Back to world space
      if (follow) {
        nx = axx * mx + axy * my + axz * mz;
        ny = ayx * mx + ayy * my + ayz * mz;
        nz = azx * mx + azy * my + azz * mz;
      } else {
        nx = mx;
        ny = my;
        nz = mz;
      }

      double nLenInv = 1.0 / Math.sqrt(nx * nx + ny * ny + nz * nz);
      nx *= nLenInv;
      ny *= nLenInv;
      nz *= nLenInv;
    }

    // 6. Fresnel effect
    double dotNV = nx * tempViewDir.x + ny * tempViewDir.y + nz * tempViewDir.z;
    double cosTheta = (dotNV > 0.001) ? dotNV : 0.001;
    double fresnel = Math.pow(1.0 - cosTheta, 5.0);
    fresnel = fresnelIntensity * (0.04 + 0.96 * fresnel);

    // 7. Diffuse component (Lambertian)
    double dotNL = nx * tempLightDir.x + ny * tempLightDir.y + nz * tempLightDir.z;
    double NdotL = (dotNL > 0.0) ? dotNL : 0.0;
    double diffuseIntensity = NdotL * energyConservation * intensity;

    // 8. Specular component - using tempReflectDir
    double dotNLReflect = -(tempLightDir.x * nx + tempLightDir.y * ny + tempLightDir.z * nz);
    tempReflectDir.set(tempLightDir);
    tempReflectDir.x = -tempLightDir.x - 2.0 * dotNLReflect * nx;
    tempReflectDir.y = -tempLightDir.y - 2.0 * dotNLReflect * ny;
    tempReflectDir.z = -tempLightDir.z - 2.0 * dotNLReflect * nz;
    tempReflectDir.normalize();

    double dotRV =
        tempReflectDir.x * tempViewDir.x
            + tempReflectDir.y * tempViewDir.y
            + tempReflectDir.z * tempViewDir.z;
    double RdotV = (dotRV > 0.0) ? dotRV : 0.0;

    double specularPower = (1.0 - roughness * reflectionSharpness) * 256.0 + 1.0;
    // The glaze adds a visible highlight on the tiles
    double glaze = isGrout ? 0.0 : 0.6 * (1.0 - roughness);
    double specular =
        specularIntensity * (fresnel + glaze) * Math.pow(RdotV, specularPower) * intensity;

    // 9. Ambient component (light color aware)
    double ambientIntensity = isGrout ? ambientCoeff * GROUT_AMBIENT_RATIO : ambientCoeff;

    // 10. Combine components using ColorUtil methods
    int finalColor =
        combineColorsWithColorUtil(
            baseColor, diffuseIntensity, specular, ambientIntensity, lightColor);

    // 11. Contrast and gamma correction using ColorUtil (preserves original behavior)
    finalColor = ColorUtil.adjustContrast(finalColor, 1.1f);
    return ColorUtil.gammaCorrect(finalColor, 0.8f);
  }

  /**
   * Combines diffuse, specular, and ambient components into final ARGB color. Uses ColorUtil
   * methods for consistent and GC-friendly operations.
   *
   * @param baseColor Base tile/grout color
   * @param diffuseIntensity Diffuse lighting intensity
   * @param specularIntensity Specular lighting intensity
   * @param ambientIntensity Ambient lighting intensity
   * @param lightColor Light color in ARGB format
   * @return Combined ARGB color
   */
  private int combineColorsWithColorUtil(
      int baseColor,
      double diffuseIntensity,
      double specularIntensity,
      double ambientIntensity,
      int lightColor) {
    // Create diffuse lighting
    int diffuseLight = ColorUtil.multiplyColor(lightColor, diffuseIntensity);
    int diffuseResult = ColorUtil.multiply(baseColor, diffuseLight);

    // Create ambient lighting
    int ambientLight = ColorUtil.multiplyColor(lightColor, ambientIntensity);
    int ambientResult = ColorUtil.multiply(baseColor, ambientLight);

    // Create specular (white light reflection with light color influence)
    int specularColor = ColorUtil.multiplyColor(lightColor, specularIntensity);

    // Combine all components using additive blending
    int combined = ColorUtil.add(ambientResult, diffuseResult);
    combined = ColorUtil.add(combined, specularColor);

    return combined;
  }

  /**
   * Legacy combine method for backward compatibility. Kept for reference but not used in optimized
   * version.
   */
  @Deprecated
  private int combineColors(
      int baseColor,
      double diffuseIntensity,
      double specularIntensity,
      double ambientIntensity,
      int lightR,
      int lightG,
      int lightB) {
    int lightColor = (0xFF << 24) | (lightR << 16) | (lightG << 8) | lightB;
    return combineColorsWithColorUtil(
        baseColor, diffuseIntensity, specularIntensity, ambientIntensity, lightColor);
  }

  /** Paints one tile: an eight pointed Seljuk star, tulips and shared corner medallions. */
  private int paintMotif(double x, double y) {
    double ax = Math.abs(x);
    double ay = Math.abs(y);
    double r = Math.sqrt(x * x + y * y);
    int color = tileColor;

    // Thin frame near the tile edge
    color = paint(color, COBALT, Math.abs(Math.max(ax, ay) - 0.92) - 0.018);

    // Corner medallion, four neighbor tiles complete the circle
    double cx = 1.0 - ax;
    double cy = 1.0 - ay;
    double cr = Math.sqrt(cx * cx + cy * cy);
    double scallop = 0.29 + 0.025 * Math.cos(12.0 * Math.atan2(cy, cx));
    color = paint(color, COBALT, cr - scallop);
    color = paint(color, PAINT_WHITE, cr - 0.19);
    color = paint(color, TURQUOISE, cr - 0.15);
    color = paint(color, CORAL, cr - 0.07);

    // Leaves pointing to the edge midpoints
    double major = Math.max(ax, ay);
    double minor = Math.min(ax, ay);
    color = paint(color, TURQUOISE, leaf(major - 0.52, minor, 0.34, 0.085));
    color = paint(color, COBALT, Math.max(major - 0.82, minor - 0.010));

    // Tulips on the diagonals: stem, two side petals and a middle petal
    double d = (ax + ay) * 0.7071067811865476;
    double e = Math.abs(ax - ay) * 0.7071067811865476;
    color = paint(color, TURQUOISE, Math.max(Math.abs(d - 0.56) - 0.12, e - 0.014));
    double side = e - 0.55 * (d - 0.62);
    color = paint(color, CORAL, leaf(d - 0.62, side, 0.34, 0.06));
    color = paint(color, CORAL, leaf(d - 0.64, e, 0.27, 0.065));

    // Central star: a square and the same square turned by 45 degrees
    double square = Math.max(ax, ay) - 0.34;
    double diamond = (ax + ay) * 0.7071067811865476 - 0.34;
    double star = Math.min(square, diamond);
    color = paint(color, PAINT_WHITE, star - 0.050);
    color = paint(color, COBALT, star - 0.025);
    color = paint(color, PAINT_WHITE, r - 0.245);
    color = paint(color, TURQUOISE, r - 0.215);

    // Eight petal flower in the middle
    double petals = 0.135 + 0.040 * Math.cos(8.0 * Math.atan2(y, x));
    color = paint(color, PAINT_WHITE, r - petals - 0.022);
    color = paint(color, CORAL, r - petals);
    color = paint(color, PAINT_WHITE, r - 0.045);

    return color;
  }

  /** Signed distance like value of a pointed leaf starting at along = 0. */
  private static double leaf(double along, double across, double length, double width) {
    double t = along / length;
    if (t <= 0.0 || t >= 1.0) {
      return 1.0;
    }
    return Math.abs(across) - width * 4.0 * t * (1.0 - t);
  }

  /** Puts paint over color where distance is negative, with a soft edge. */
  private static int paint(int color, int paint, double distance) {
    if (distance >= SOFT) {
      return color;
    }
    if (distance <= -SOFT) {
      return paint;
    }
    float t = (float) (0.5 - distance / (2.0 * SOFT));
    return ColorUtil.add(ColorUtil.multiply(color, 1.0f - t), ColorUtil.multiply(paint, t));
  }

  private static double edgeTilt(double t, double low, double high) {
    if (t < low + BEVEL) {
      double k = (low + BEVEL - t) / BEVEL;
      return -0.45 * k * k;
    }
    if (t > high - BEVEL) {
      double k = (t - high + BEVEL) / BEVEL;
      return 0.45 * k * k;
    }
    return 0.0;
  }

  /** Pseudo random value in [0, 1] for an integer cell. */
  private static double noise(int x, int y) {
    int h = x * 374761393 + y * 668265263;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= h >>> 16;
    return (h & 0xFFFF) / 65535.0;
  }

  // Helper methods
  private double clamp(double value, double min, double max) {
    return Math.max(min, Math.min(max, value));
  }

  // PBR properties exposed through Material interface
  @Override
  public double getReflectivity() {
    return 0.4 * fresnelIntensity;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.52;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  /** Receives the inverse (world to object) transform of the shape. */
  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = tm;
    if (tm == null) {
      return;
    }

    Point3 origin = tm.transformPoint(new Point3(0, 0, 0), new Point3());
    Point3 px = tm.transformPoint(new Point3(1, 0, 0), new Point3());
    Point3 py = tm.transformPoint(new Point3(0, 1, 0), new Point3());
    Point3 pz = tm.transformPoint(new Point3(0, 0, 1), new Point3());

    axx = px.x - origin.x;
    axy = px.y - origin.y;
    axz = px.z - origin.z;
    ayx = py.x - origin.x;
    ayy = py.y - origin.y;
    ayz = py.z - origin.z;
    azx = pz.x - origin.x;
    azy = pz.y - origin.y;
    azz = pz.z - origin.z;
  }

  /** World normal to object space normal (works with rotation and non uniform scale). */
  private void toLocalNormal(Vector3 world, Vector3 target) {
    // Cofactors of the 3x3 matrix whose rows are the axis images
    double c0x = ayy * azz - ayz * azy;
    double c0y = ayz * azx - ayx * azz;
    double c0z = ayx * azy - ayy * azx;
    double c1x = azy * axz - azz * axy;
    double c1y = azz * axx - azx * axz;
    double c1z = azx * axy - azy * axx;
    double c2x = axy * ayz - axz * ayy;
    double c2y = axz * ayx - axx * ayz;
    double c2z = axx * ayy - axy * ayx;

    double det = axx * c0x + axy * c0y + axz * c0z;
    if (Math.abs(det) < 1e-12) {
      target.set(world);
      return;
    }

    double x = (c0x * world.x + c1x * world.y + c2x * world.z) / det;
    double y = (c0y * world.x + c1y * world.y + c2y * world.z) / det;
    double z = (c0z * world.x + c1z * world.y + c2z * world.z) / det;
    target.x = x;
    target.y = y;
    target.z = z;
    target.normalize();
  }

  public void setFollowObjectTransform(boolean followObjectTransform) {
    this.followObjectTransform = followObjectTransform;
  }

  public boolean isFollowObjectTransform() {
    return followObjectTransform;
  }

  public void setMotifEnabled(boolean motifEnabled) {
    this.motifEnabled = motifEnabled;
  }

  public boolean isMotifEnabled() {
    return motifEnabled;
  }

  public void setAmbientCoeff(double ambientCoeff) {
    this.ambientCoeff = clamp(ambientCoeff, 0.0, 1.0);
  }

  public double getAmbientCoeff() {
    return ambientCoeff;
  }

  // Getters
  public int getTileColor() {
    return tileColor;
  }

  public int getGroutColor() {
    return groutColor;
  }

  public double getTileSize() {
    return tileSize;
  }

  public double getGroutWidth() {
    return groutWidth;
  }

  public double getTileRoughness() {
    return tileRoughness;
  }

  public double getGroutRoughness() {
    return groutRoughness;
  }

  public double getTileSpecular() {
    return tileSpecular;
  }

  public double getGroutSpecular() {
    return groutSpecular;
  }

  public double getFresnelIntensity() {
    return fresnelIntensity;
  }

  public double getNormalMicroFacet() {
    return normalMicroFacet;
  }

  public double getReflectionSharpness() {
    return reflectionSharpness;
  }

  public double getEnergyConservation() {
    return energyConservation;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("CeramicTileMaterial ceramic {\n");
    sb.append("        tileColor = ")
        .append(ColorUtil.toColorString(sourceTileColor))
        .append(";\n");
    sb.append("        groutColor = ").append(ColorUtil.toColorString(groutColor)).append(";\n");
    sb.append("        tileSize = ").append(tileSize).append(";\n");
    sb.append("        groutWidth = ").append(groutWidth).append(";\n");
    sb.append("        tileRoughness = ").append(tileRoughness).append(";\n");
    sb.append("        groutRoughness = ").append(groutRoughness).append(";\n");
    sb.append("        tileSpecular = ").append(tileSpecular).append(";\n");
    sb.append("        groutSpecular = ").append(groutSpecular).append(";\n");
    sb.append("        fresnelIntensity = ").append(fresnelIntensity).append(";\n");
    sb.append("        normalMicroFacet = ").append(normalMicroFacet).append(";\n");
    sb.append("        reflectionSharpness = ").append(reflectionSharpness).append(";\n");
    sb.append("        energyConservation = ").append(energyConservation).append(";\n");
    sb.append("        motifEnabled = ").append(motifEnabled).append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        followObjectTransform = ").append(followObjectTransform).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
