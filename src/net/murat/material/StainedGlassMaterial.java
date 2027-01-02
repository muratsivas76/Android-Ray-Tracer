package net.murat.material;

import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Stained glass (vitray): clear physically based glass that is divided into irregular colored
 * panes separated by dark lead lines.
 *
 * <p>The panes are the cells of a Voronoi (Worley) pattern, so the pattern is endless, needs no
 * stored data and is identical for every ray. Each pane gets one color of the palette (paneColors)
 * and a slight thickness variation, like hand made glass. The border between two panes is the lead
 * came: it is painted as an opaque overlay (the lighting of the glass overlay is reused), so the
 * ray tracer does not trace through it.
 *
 * <p>This class only answers questions about the pattern. The ray tracer does the rest:
 *
 * <ul>
 *   <li>the refracted light is multiplied by {@link #getTintAt(Point3)} when it enters the glass,
 *   <li>the lead is returned by {@link #getOverlayColor(Point3, Vector3)},
 *   <li>when coloredShadows is true, a light that passes through a pane lights the surfaces behind
 *       the glass with the pane color ({@link #getShadowTint(Point3)}), a lead line blocks it.
 * </ul>
 *
 * <p>Pattern space: the pattern follows the shape, so it turns, scales and moves with it. With
 * projection 0 (planar) the pattern lies in the local xy plane and is the same for every z, which
 * is right for windows made of a thin Box. With projection 1 (spatial) the cells are 3D blobs, so
 * the pattern also works on a sphere or any other solid.
 *
 * <p>Colors are in 0xAARRGGBB format. Garbage free during rendering.
 */
public class StainedGlassMaterial extends PureDielectricMaterial {

  /** The pattern lies in the local xy plane. */
  public static final int PROJECTION_PLANAR = 0;

  /** The pattern fills the local 3D space. */
  public static final int PROJECTION_SPATIAL = 1;

  /** Jewel colors used when no palette is given. */
  private static final int[] DEFAULT_PANE_COLORS = {
    0xFFE0112B, // ruby
    0xFF1F4FE0, // sapphire
    0xFF14B84B, // emerald
    0xFFFFB30D, // amber
    0xFF9F26D9, // amethyst
    0xFF0DB8C7, // teal
    0xFFFF590D, // orange
    0xFFF2338C // rose
  };

  // ===== PATTERN PROPERTIES =====
  private double cellSize = 0.5;
  private double leadWidth = 0.03;
  private int leadColor = 0xFF1A1A1E;
  private int seed = 7;
  private int projection = PROJECTION_PLANAR;
  private double paneVariation = 0.25;
  private int[] paneColors = DEFAULT_PANE_COLORS;

  // ===== LIGHT PROPERTIES =====
  private boolean coloredShadows = true;
  private double shadowTransmission = 0.9;
  private double leadAmbient = 0.35;

  // ===== TRANSFORM =====
  // Convention of the engine: the matrix received is the inverse (world to object) transform.
  private Matrix4 worldToLocal = new Matrix4();
  private boolean hasTransform = false;

  // ===== GC-FRIENDLY SCRATCH =====
  private final Point3 tempLocal = new Point3();

  // Result of the last pattern lookup
  private int cellHash;
  private double edgeDistance;
  private double nearestDistance;

  /** Creates a clear window glass with the jewel palette. */
  public StainedGlassMaterial() {
    super(0xFFFFFFFF, 0xFFFFFFFF, 1.52, 0.95, 4.0, 600.0, 1.0);
  }

  public StainedGlassMaterial(
      int glassColor,
      int specularColor,
      double ior,
      double transparency,
      double absorptionDistance,
      double shininess,
      double specularStrength,
      double cellSize,
      double leadWidth,
      int leadColor,
      int seed,
      int[] paneColors) {
    super(glassColor, specularColor, ior, transparency, absorptionDistance, shininess,
        specularStrength);
    setCellSize(cellSize);
    setLeadWidth(leadWidth);
    this.leadColor = leadColor;
    this.seed = seed;
    setPaneColors(paneColors);
  }

  // =========================================================================
  // PATTERN
  // =========================================================================

  /** Integer hash of a cell coordinate and the seed. */
  private static int hash(int x, int y, int z, int seed) {
    int h = seed * 0x27D4EB2D;
    h ^= x * 0x165667B1;
    h = (h ^ (h >>> 15)) * 0x85EBCA6B;
    h ^= y * 0xC2B2AE35;
    h = (h ^ (h >>> 13)) * 0x27D4EB2F;
    h ^= z * 0x9E3779B1;
    h = (h ^ (h >>> 16)) * 0x85EBCA6B;
    return h ^ (h >>> 13);
  }

  /** Remixes a hash so that the three jitter values of a cell are independent. */
  private static int remix(int h, int salt) {
    int r = (h ^ salt) * 0x9E3779B1;
    r ^= r >>> 15;
    r *= 0x85EBCA77;
    return r ^ (r >>> 13);
  }

  /** Maps the low 24 bits of a hash to [0, 1). */
  private static double unit(int h) {
    return (h & 0xFFFFFF) / 16777216.0;
  }

  /**
   * Finds the nearest and the second nearest cell point around a local point and stores the cell
   * hash, the distance to the nearest point and the distance to the pane border, all in local
   * object units.
   */
  private void lookup(double x, double y, double z) {
    double inv = 1.0 / cellSize;
    boolean spatial = projection == PROJECTION_SPATIAL;
    double px = x * inv;
    double py = y * inv;
    double pz = spatial ? z * inv : 0.0;
    int ix = (int) Math.floor(px);
    int iy = (int) Math.floor(py);
    int iz = spatial ? (int) Math.floor(pz) : 0;
    int zr = spatial ? 1 : 0;

    double best = Double.MAX_VALUE;
    double second = Double.MAX_VALUE;
    int bestHash = 0;

    for (int dz = -zr; dz <= zr; dz++) {
      for (int dy = -1; dy <= 1; dy++) {
        for (int dx = -1; dx <= 1; dx++) {
          int cx = ix + dx;
          int cy = iy + dy;
          int cz = iz + dz;
          int h = hash(cx, cy, cz, seed);
          // Keep the cell point away from the cell edge, so the panes stay chunky.
          double fx = cx + 0.15 + 0.7 * unit(remix(h, 0x68E31DA4));
          double fy = cy + 0.15 + 0.7 * unit(remix(h, 0xB5297A4D));
          double fz = spatial ? cz + 0.15 + 0.7 * unit(remix(h, 0x1B56C4E9)) : 0.0;
          double ex = fx - px;
          double ey = fy - py;
          double ez = fz - pz;
          double d2 = ex * ex + ey * ey + ez * ez;
          if (d2 < best) {
            second = best;
            best = d2;
            bestHash = h;
          } else if (d2 < second) {
            second = d2;
          }
        }
      }
    }

    double d1 = Math.sqrt(best);
    double d2 = Math.sqrt(second);
    this.cellHash = bestHash;
    this.nearestDistance = d1 * cellSize;
    this.edgeDistance = 0.5 * (d2 - d1) * cellSize;
  }

  /** Converts a world point to the local pattern space and runs the lookup. */
  private void lookupWorld(Point3 worldPoint) {
    if (hasTransform) {
      worldToLocal.transformPoint(worldPoint, tempLocal);
    } else {
      tempLocal.set(worldPoint);
    }
    lookup(tempLocal.x, tempLocal.y, tempLocal.z);
  }

  /** Pane color of the last lookup (0xFFRRGGBB), with the thickness variation applied. */
  private int paneColorOfLastLookup() {
    int base = paneColors[((cellHash >>> 8) & 0x7FFFFF) % paneColors.length];
    double phase = (cellHash & 0xFF) * 0.05;
    double wave = 0.5 + 0.5 * Math.cos(nearestDistance / cellSize * 5.5 + phase);
    double factor = 1.0 - paneVariation * wave;
    int r = (int) (((base >> 16) & 0xFF) * factor);
    int g = (int) (((base >> 8) & 0xFF) * factor);
    int b = (int) ((base & 0xFF) * factor);
    return 0xFF000000 | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
  }

  private static int clamp255(int v) {
    return v < 0 ? 0 : (v > 255 ? 255 : v);
  }

  /** Returns true when the world point lies on a lead line. */
  public boolean isLeadAt(Point3 worldPoint) {
    lookupWorld(worldPoint);
    return edgeDistance < leadWidth;
  }

  /**
   * Color (0xFFRRGGBB) that the light takes when it passes through the glass at the world point:
   * the pane color. On a lead line the lead color is returned.
   */
  public int getTintAt(Point3 worldPoint) {
    lookupWorld(worldPoint);
    if (edgeDistance < leadWidth) {
      return 0xFF000000 | (leadColor & 0x00FFFFFF);
    }
    return paneColorOfLastLookup();
  }

  /**
   * Color (0xFFRRGGBB) that a light takes when it passes through a pane at the world point on its
   * way to a surface behind the glass. It is the pane color weighted by the transparency and the
   * shadowTransmission. Call {@link #isLeadAt(Point3)} first, a lead line blocks the light.
   */
  public int getShadowTint(Point3 worldPoint) {
    lookupWorld(worldPoint);
    int pane = paneColorOfLastLookup();
    double k = shadowTransmission * getTransparency();
    int r = (int) (((pane >> 16) & 0xFF) * k);
    int g = (int) (((pane >> 8) & 0xFF) * k);
    int b = (int) ((pane & 0xFF) * k);
    return 0xFF000000 | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
  }

  // =========================================================================
  // PureDielectricMaterial HOOKS
  // =========================================================================

  /** The lead is painted on the glass surface. Panes have no overlay. */
  @Override
  public int getOverlayColor(Point3 point, Vector3 normal) {
    lookupWorld(point);
    if (edgeDistance >= leadWidth) {
      return 0x00000000;
    }
    // The lead is slightly rounded: brighter in the middle, darker at the borders.
    double round = leadWidth > 1.0e-9 ? edgeDistance / leadWidth : 1.0;
    double shade = 0.7 + 0.3 * round;
    int r = (int) (((leadColor >> 16) & 0xFF) * shade);
    int g = (int) (((leadColor >> 8) & 0xFF) * shade);
    int b = (int) ((leadColor & 0xFF) * shade);
    int alpha = (leadColor >>> 24) & 0xFF;
    return (alpha << 24) | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
  }

  @Override
  public double getOverlayAmbient() {
    return leadAmbient;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) {
      this.worldToLocal = new Matrix4();
      this.hasTransform = false;
    } else {
      this.worldToLocal = new Matrix4(tm);
      this.hasTransform = true;
    }
  }

  // =========================================================================
  // SETTERS / GETTERS
  // =========================================================================

  public double getCellSize() {
    return cellSize;
  }

  public void setCellSize(double cellSize) {
    this.cellSize = Math.max(0.0001, cellSize);
  }

  public double getLeadWidth() {
    return leadWidth;
  }

  public void setLeadWidth(double leadWidth) {
    this.leadWidth = Math.max(0.0, leadWidth);
  }

  public int getLeadColor() {
    return leadColor;
  }

  public void setLeadColor(int leadColor) {
    this.leadColor = leadColor;
  }

  public int getSeed() {
    return seed;
  }

  public void setSeed(int seed) {
    this.seed = seed;
  }

  public int getProjection() {
    return projection;
  }

  public void setProjection(int projection) {
    this.projection = projection == PROJECTION_SPATIAL ? PROJECTION_SPATIAL : PROJECTION_PLANAR;
  }

  public double getPaneVariation() {
    return paneVariation;
  }

  public void setPaneVariation(double paneVariation) {
    this.paneVariation = Math.max(0.0, Math.min(1.0, paneVariation));
  }

  /** Returns a copy of the palette. */
  public int[] getPaneColors() {
    int[] copy = new int[paneColors.length];
    System.arraycopy(paneColors, 0, copy, 0, copy.length);
    return copy;
  }

  /** Sets the palette. A null or empty array restores the jewel palette. */
  public void setPaneColors(int[] colors) {
    if (colors == null || colors.length == 0) {
      this.paneColors = DEFAULT_PANE_COLORS;
      return;
    }
    int[] copy = new int[colors.length];
    System.arraycopy(colors, 0, copy, 0, copy.length);
    this.paneColors = copy;
  }

  public boolean isColoredShadows() {
    return coloredShadows;
  }

  public void setColoredShadows(boolean coloredShadows) {
    this.coloredShadows = coloredShadows;
  }

  public double getShadowTransmission() {
    return shadowTransmission;
  }

  public void setShadowTransmission(double shadowTransmission) {
    this.shadowTransmission = Math.max(0.0, Math.min(1.0, shadowTransmission));
  }

  public double getLeadAmbient() {
    return leadAmbient;
  }

  public void setLeadAmbient(double leadAmbient) {
    this.leadAmbient = Math.max(0.0, Math.min(1.0, leadAmbient));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("StainedGlassMaterial sgm {\n");
    sb.append("        glassColor = ").append(ColorUtil.toColorString(getGlassColor())).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(getSpecularColor()))
        .append(";\n");
    sb.append("        ior = ").append(getIndexOfRefraction()).append(";\n");
    sb.append("        transparency = ").append(getTransparency()).append(";\n");
    sb.append("        absorptionDistance = ").append(getAbsorptionDistance()).append(";\n");
    sb.append("        shininess = ").append(getShininess()).append(";\n");
    sb.append("        specularStrength = ").append(getSpecularStrength()).append(";\n");
    sb.append("        upperHemisphereColor = ").append(isUpperHemisphereColor()).append(";\n");
    sb.append("        trappedLightLevel = ").append(getTrappedLightLevel()).append(";\n");
    sb.append("        cellSize = ").append(cellSize).append(";\n");
    sb.append("        leadWidth = ").append(leadWidth).append(";\n");
    sb.append("        leadColor = ").append(ColorUtil.toColorString(leadColor)).append(";\n");
    sb.append("        leadAmbient = ").append(leadAmbient).append(";\n");
    sb.append("        seed = ").append(seed).append(";\n");
    sb.append("        projection = ").append(projection).append(";\n");
    sb.append("        paneVariation = ").append(paneVariation).append(";\n");
    sb.append("        coloredShadows = ").append(coloredShadows).append(";\n");
    sb.append("        shadowTransmission = ").append(shadowTransmission).append(";\n");
    sb.append("        paneColors = [");
    for (int i = 0; i < paneColors.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(ColorUtil.toColorString(paneColors[i]));
    }
    sb.append("];\n");
    sb.append("    }");
    return sb.toString();
  }
}
