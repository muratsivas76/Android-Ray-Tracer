package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * KilimRosemalingMaterial - cultural fusion of Turkish kilim and Norwegian rosemaling.
 *
 * <p>The surface is woven like a flat textile from horizontal bands. Bands alternate between a
 * kilim row (stepped diamonds with a gold core) and a rosemaling row (a petal flower with two
 * C-scrolls), separated by gold and teal border stripes. A fine warp and weft thread texture makes
 * it look like wool. The red kilimColor is the ground, rosemalingColor draws the motifs and
 * accentColor the gold details.
 *
 * <p>The pattern is mapped in object space with the axis the surface faces most, so it works on
 * planes, boxes and spheres and follows translate / rotate / scale of the shape. The matrix given
 * to setObjectTransform is the inverse (world to object) transform. Zero allocation.
 */
public class KilimRosemalingMaterial implements Material {

  // ===== PROPERTIES =====
  private int kilimColorPacked;
  private int rosemalingColorPacked;
  private int accentColorPacked;
  private double patternIntensity;

  /** Motif repeats per object space unit. */
  private double scale = 2.0;

  /** Strength of the woven thread texture, 0.0 - 1.0. */
  private double grain = 0.25;

  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // ===== CACHED COLOR COMPONENTS =====
  private int kilimR, kilimG, kilimB;
  private int rosemalingR, rosemalingG, rosemalingB;
  private int accentR, accentG, accentB;

  private final double ambientCoeff = 0.5;
  private final double diffuseCoeff = 0.85;
  private final double specularCoeff = 0.1;
  private final double shininess = 15.0;
  private final double reflectivity = 0.06;
  private final double ior = 1.5;
  private final double transparency = 0.0;

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  // Result of the pattern evaluation
  private double patR;
  private double patG;
  private double patB;

  public KilimRosemalingMaterial() {
    this(0xFFC40000, 0xFF006464, 0xFFFFD700, 0.7);
  }

  public KilimRosemalingMaterial(
      int kilimColor, int rosemalingColor, int accentColor, double patternIntensity) {
    this.kilimColorPacked = kilimColor;
    this.rosemalingColorPacked = rosemalingColor;
    this.accentColorPacked = accentColor;
    this.patternIntensity = Math.max(0, Math.min(1, patternIntensity));
    updateComponents();

    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  private void updateComponents() {
    kilimR = (kilimColorPacked >> 16) & 0xFF;
    kilimG = (kilimColorPacked >> 8) & 0xFF;
    kilimB = kilimColorPacked & 0xFF;
    rosemalingR = (rosemalingColorPacked >> 16) & 0xFF;
    rosemalingG = (rosemalingColorPacked >> 8) & 0xFF;
    rosemalingB = rosemalingColorPacked & 0xFF;
    accentR = (accentColorPacked >> 16) & 0xFF;
    accentG = (accentColorPacked >> 8) & 0xFF;
    accentB = accentColorPacked & 0xFF;
  }

  /** The given matrix is the inverse (world to object) transform. */
  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
    this.inverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  // =========================================================================
  // PATTERN
  // =========================================================================

  private static double smooth(double a, double b, double x) {
    double t = (x - a) / (b - a);
    t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
    return t * t * (3.0 - 2.0 * t);
  }

  /** Mixes the current pattern color toward the given color by the coverage amount. */
  private void paint(int r, int g, int b, double coverage) {
    if (coverage <= 0.0) return;
    if (coverage > 1.0) coverage = 1.0;
    patR += (r - patR) * coverage;
    patG += (g - patG) * coverage;
    patB += (b - patB) * coverage;
  }

  private static int hashCell(int x, int y) {
    int h = x * 374761393 + y * 668265263;
    h = (h ^ (h >>> 13)) * 1274126177;
    return (h ^ (h >>> 16)) & 255;
  }

  /** Evaluates the woven pattern at object space point p, result in patR/patG/patB. */
  private void evalPattern(Point3 p, Vector3 n) {
    // Pick the projection plane from the axis the surface faces most
    double ax = Math.abs(n.x);
    double ay = Math.abs(n.y);
    double az = Math.abs(n.z);
    double u;
    double v;
    if (ay >= ax && ay >= az) {
      u = p.x;
      v = p.z;
    } else if (ax >= az) {
      u = p.z;
      v = p.y;
    } else {
      u = p.x;
      v = p.y;
    }
    double uu = u * scale;
    double vv = v * scale;

    int row = (int) Math.floor(vv);
    double ty = vv - row;
    double tx = uu - Math.floor(uu);

    // Ground
    patR = kilimR;
    patG = kilimG;
    patB = kilimB;

    final double w = 0.02;

    // Border stripes at the band edges: teal line outside, gold line inside
    double edge = Math.min(ty, 1.0 - ty);
    double gold = smooth(0.07, 0.07 + w, edge) * (1.0 - smooth(0.12, 0.12 + w, edge));
    double tealCover = edge < 0.05 + w ? 1.0 - smooth(0.05, 0.05 + w, edge) : 0.0;
    paint(rosemalingR, rosemalingG, rosemalingB, tealCover);
    paint(accentR, accentG, accentB, gold);

    // Band motif area
    double y = (ty - 0.15) / 0.70;
    if (y > 0.0 && y < 1.0) {
      double x = tx;
      boolean kilimRow = (row & 1) == 0;
      if (kilimRow) {
        // Stepped diamond: distance measured on a coarse grid gives the staircase edges
        double qx = (Math.floor(x * 8.0) + 0.5) / 8.0;
        double qy = (Math.floor(y * 8.0) + 0.5) / 8.0;
        double d = Math.abs(qx - 0.5) + Math.abs(qy - 0.5);
        if (d < 0.50) {
          paint(rosemalingR, rosemalingG, rosemalingB, 1.0);
        }
        if (d < 0.40) {
          paint(kilimR, kilimG, kilimB, 1.0);
        }
        if (d < 0.30) {
          paint(rosemalingR, rosemalingG, rosemalingB, 1.0);
        }
        if (d < 0.18) {
          paint(accentR, accentG, accentB, 1.0);
        }
        if (d < 0.07) {
          paint(kilimR, kilimG, kilimB, 1.0);
        }
        // Small gold squares in the four corners of the cell
        double cx = Math.abs(qx - 0.5);
        double cy = Math.abs(qy - 0.5);
        if (cx > 0.40 && cy > 0.35) {
          paint(accentR, accentG, accentB, 1.0);
        }
      } else {
        // Rosemaling: five petal flower in the middle and two C-scrolls
        double dx = x - 0.5;
        double dy = y - 0.5;
        double r = Math.sqrt(dx * dx + dy * dy);
        double theta = Math.atan2(dy, dx);
        double petal = 0.24 + 0.09 * Math.cos(5.0 * theta);
        paint(rosemalingR, rosemalingG, rosemalingB, 1.0 - smooth(petal - w, petal, r));
        double inner = petal * 0.62;
        paint(accentR, accentG, accentB, 1.0 - smooth(inner - w, inner, r));
        paint(kilimR, kilimG, kilimB, 1.0 - smooth(0.07 - w, 0.07, r));

        // C-scrolls: ring arcs that open toward the flower
        double s1x = x - 0.14;
        double s1y = y - 0.72;
        double rs1 = Math.sqrt(s1x * s1x + s1y * s1y);
        double arc1 = 1.0 - smooth(0.045, 0.045 + w, Math.abs(rs1 - 0.16));
        if (s1x > -0.02 || s1y < 0.0) {
          arc1 *= 0.0;
        }
        paint(rosemalingR, rosemalingG, rosemalingB, arc1);

        double s2x = x - 0.86;
        double s2y = y - 0.28;
        double rs2 = Math.sqrt(s2x * s2x + s2y * s2y);
        double arc2 = 1.0 - smooth(0.045, 0.045 + w, Math.abs(rs2 - 0.16));
        if (s2x < 0.02 || s2y > 0.0) {
          arc2 *= 0.0;
        }
        paint(rosemalingR, rosemalingG, rosemalingB, arc2);

        // Gold dots at the scroll ends
        double dot1 = Math.sqrt((x - 0.14) * (x - 0.14) + (y - 0.56) * (y - 0.56));
        double dot2 = Math.sqrt((x - 0.86) * (x - 0.86) + (y - 0.44) * (y - 0.44));
        paint(accentR, accentG, accentB, 1.0 - smooth(0.035 - w, 0.035, dot1));
        paint(accentR, accentG, accentB, 1.0 - smooth(0.035 - w, 0.035, dot2));
      }
    }

    // Blend with the plain ground according to patternIntensity
    patR = kilimR + (patR - kilimR) * patternIntensity;
    patG = kilimG + (patG - kilimG) * patternIntensity;
    patB = kilimB + (patB - kilimB) * patternIntensity;

    // Woven thread texture: warp and weft lines plus fiber noise
    if (grain > 0.0) {
      double warp = 0.5 + 0.5 * Math.sin(uu * 6.283185307179586 * 12.0);
      double weft = 0.5 + 0.5 * Math.sin(vv * 6.283185307179586 * 12.0);
      double thread = (((int) Math.floor(uu * 12.0) + (int) Math.floor(vv * 12.0)) & 1) == 0
          ? warp
          : weft;
      double fiber =
          hashCell((int) Math.floor(uu * 48.0), (int) Math.floor(vv * 48.0)) / 255.0 - 0.5;
      double shade = 1.0 - grain * (0.20 * (1.0 - thread) + 0.10 * (0.5 - fiber));
      patR *= shade;
      patG *= shade;
      patB *= shade;
    }
  }

  // =========================================================================
  // SHADING
  // =========================================================================

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    if (inverseTransform == null) {
      return 0xFF000000;
    }

    // Object space point and normal only for the pattern lookup
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);
    inverseTransposeTransform.transformDirection(worldNormal, tempLocalNormal);
    tempLocalNormal.normalize();
    evalPattern(tempLocalPoint, tempLocalNormal);

    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    double lr = ((tempLightProps.color >> 16) & 0xFF) / 255.0;
    double lg = ((tempLightProps.color >> 8) & 0xFF) / 255.0;
    double lb = (tempLightProps.color & 0xFF) / 255.0;
    double intensity = tempLightProps.intensity;

    if (light instanceof MuratAmbientLight) {
      return pack(
          patR * ambientCoeff * lr * intensity,
          patG * ambientCoeff * lg * intensity,
          patB * ambientCoeff * lb * intensity);
    }

    // Lighting in world space with the world normal
    double nx = worldNormal.x;
    double ny = worldNormal.y;
    double nz = worldNormal.z;
    double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
    if (nLen > 0.0) {
      nx /= nLen;
      ny /= nLen;
      nz /= nLen;
    }
    double lx = tempLightProps.direction.x;
    double ly = tempLightProps.direction.y;
    double lz = tempLightProps.direction.z;

    double nl = nx * lx + ny * ly + nz * lz;
    if (nl < 0.0) nl = 0.0;
    double diff = diffuseCoeff * nl * intensity;

    double vx = viewerPos.x - worldPoint.x;
    double vy = viewerPos.y - worldPoint.y;
    double vz = viewerPos.z - worldPoint.z;
    double vLen = Math.sqrt(vx * vx + vy * vy + vz * vz);
    if (vLen > 0.0) {
      vx /= vLen;
      vy /= vLen;
      vz /= vLen;
    }

    // Wool is almost matte: a very soft Blinn-Phong sheen
    double spec = 0.0;
    double hx = lx + vx;
    double hy = ly + vy;
    double hz = lz + vz;
    double hLen = Math.sqrt(hx * hx + hy * hy + hz * hz);
    if (hLen > 1.0e-9 && nl > 0.0) {
      double nh = (nx * hx + ny * hy + nz * hz) / hLen;
      if (nh > 0.0) {
        spec = specularCoeff * Math.pow(nh, shininess) * intensity * 255.0;
      }
    }

    double amb = ambientCoeff * intensity;
    return pack(
        patR * (amb + diff) * lr + spec * lr,
        patG * (amb + diff) * lg + spec * lg,
        patB * (amb + diff) * lb + spec * lb);
  }

  private static int pack(double r, double g, double b) {
    int ri = r >= 255.0 ? 255 : (r <= 0.0 ? 0 : (int) r);
    int gi = g >= 255.0 ? 255 : (g <= 0.0 ? 0 : (int) g);
    int bi = b >= 255.0 ? 255 : (b <= 0.0 ? 0 : (int) b);
    return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
  }

  // =========================================================================
  // MATERIAL PROPERTIES
  // =========================================================================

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

  // =========================================================================
  // GETTERS / SETTERS
  // =========================================================================

  public int getKilimColor() {
    return kilimColorPacked;
  }

  public void setKilimColor(int color) {
    this.kilimColorPacked = color;
    updateComponents();
  }

  public int getRosemalingColor() {
    return rosemalingColorPacked;
  }

  public void setRosemalingColor(int color) {
    this.rosemalingColorPacked = color;
    updateComponents();
  }

  public int getAccentColor() {
    return accentColorPacked;
  }

  public void setAccentColor(int color) {
    this.accentColorPacked = color;
    updateComponents();
  }

  public double getPatternIntensity() {
    return patternIntensity;
  }

  public void setPatternIntensity(double patternIntensity) {
    this.patternIntensity = Math.max(0, Math.min(1, patternIntensity));
  }

  public double getScale() {
    return scale;
  }

  public void setScale(double scale) {
    this.scale = Math.max(0.05, scale);
  }

  public double getGrain() {
    return grain;
  }

  public void setGrain(double grain) {
    this.grain = Math.max(0.0, Math.min(1.0, grain));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("KilimRosemalingMaterial kilim {\n");
    sb.append("        kilimColor = ")
        .append(ColorUtil.toColorString(kilimColorPacked))
        .append(";\n");
    sb.append("        rosemalingColor = ")
        .append(ColorUtil.toColorString(rosemalingColorPacked))
        .append(";\n");
    sb.append("        accentColor = ")
        .append(ColorUtil.toColorString(accentColorPacked))
        .append(";\n");
    sb.append("        patternIntensity = ").append(patternIntensity).append(";\n");
    sb.append("        scale = ").append(scale).append(";\n");
    sb.append("        grain = ").append(grain).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
