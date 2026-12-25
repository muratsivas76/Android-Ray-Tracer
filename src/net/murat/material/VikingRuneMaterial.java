package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * VikingRuneMaterial - Stone surface with Viking rune carvings. Zero-allocation using packed ARGB
 * integers.
 */
public class VikingRuneMaterial implements Material {
  private final int stoneColorPacked;
  private final int runeColorPacked;
  private final double runeDepth;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int stoneR, stoneG, stoneB;
  private final int runeR, runeG, runeB;
  private final int specularR, specularG, specularB;

  private double ambientCoeff = 0.4;
  private final double diffuseCoeff = 0.75;
  private final double specularCoeff = 0.1;
  private final double shininess = 12.0;
  private final double reflectivity = 0.05;
  private final double ior = 1.8;
  private final double transparency = 0.0;

  private static final int SPECULAR_COLOR = 0xFFCCCCCC;

  private static final double FLAT_LIMIT = 0.999999; // normals beyond this are flat faces
  private static final double GROOVE_HALF_WIDTH = 0.62; // in rune units

  // Settings with setters
  private double runeScale = 0.4; // rune height in object space units
  private double runeGlow = 0.0; // 0 = painted runes, 1 = fully glowing runes

  // Nib constants needed by the shared stroke builder
  private static final double NIB_COS = 1.0;
  private static final double NIB_SIN = 0.0;
  private static final double NIB_LENGTH = 1.0;
  private static final double NIB_THICKNESS = 1.0;

  // The 24 Elder Futhark runes, from fehu to othala
  private static final double[][] RUNES = {
    build(false, pts(-1.2, -2.5, -1.2, 4.5), pts(-1.2, 2.4, 1.5, 4.5), pts(-1.2, 0.4, 1.5, 2.5)),
    build(false, pts(-1.5, -2.5, -1.5, 4.5, 1.5, 2, 1.5, -2.5)),
    build(false, pts(-1, -2.5, -1, 4.5), pts(-1, 3, 1.3, 1, -1, -1)),
    build(false, pts(-1.2, -2.5, -1.2, 4.5), pts(-1.2, 4.5, 1.4, 2.6), pts(-1.2, 2.4, 1.4, 0.5)),
    build(false, pts(-1.2, -2.5, -1.2, 4.5), pts(-1.2, 4.5, 1.2, 3, -1.2, 1.2, 1.4, -2.5)),
    build(false, pts(1.2, 3.2, -1, 1, 1.2, -1.2)),
    build(false, pts(-1.8, -1.5, 1.8, 3.5), pts(-1.8, 3.5, 1.8, -1.5)),
    build(false, pts(-1, -2.5, -1, 4.5), pts(-1, 4.5, 1.2, 2.8, -1, 1.2)),
    build(false, pts(-1.4, -2.5, -1.4, 4.5), pts(1.4, -2.5, 1.4, 4.5), pts(-1.4, 2, 1.4, 0)),
    build(false, pts(0, -2.5, 0, 4.5), pts(-1.5, 2, 1.5, 0)),
    build(false, pts(0, -2.5, 0, 4.5)),
    build(false, pts(0.2, 4.2, -1.5, 2.6, 0.2, 0.9), pts(-0.2, 1.4, 1.5, -0.4, -0.2, -2.2)),
    build(false, pts(0, -2.5, 0, 4.5), pts(0, 4.5, 1.4, 3), pts(0, -2.5, -1.4, -1)),
    build(
        false,
        pts(-1.2, -2.5, -1.2, 4.5),
        pts(-1.2, 4.5, 0.2, 3, 1.5, 4.2),
        pts(-1.2, -2.5, 0.2, -1, 1.5, -2.2)),
    build(false, pts(0, -2.5, 0, 4.5), pts(-1.8, 4.5, 0, 2, 1.8, 4.5)),
    build(false, pts(1.1, 4.5, -1.1, 2.4, 1.1, 0.2, -1.1, -2.5)),
    build(false, pts(0, -2.5, 0, 4.5), pts(-1.6, 2.7, 0, 4.5, 1.6, 2.7)),
    build(false, pts(-1, -2.5, -1, 4.5), pts(-1, 4.5, 1.2, 2.8, -1, 1, 1.2, -0.8, -1, -2.5)),
    build(
        false,
        pts(-1.5, -2.5, -1.5, 4.5),
        pts(1.5, -2.5, 1.5, 4.5),
        pts(-1.5, 4.5, 0, 2, 1.5, 4.5)),
    build(
        false,
        pts(-1.5, -2.5, -1.5, 4.5),
        pts(1.5, -2.5, 1.5, 4.5),
        pts(-1.5, 4.5, 1.5, 1),
        pts(1.5, 4.5, -1.5, 1)),
    build(false, pts(-0.8, -2.5, -0.8, 4.5), pts(-0.8, 4.5, 1.3, 2.3)),
    build(false, pts(0, 3.2, 1.7, 1, 0, -1.2, -1.7, 1, 0, 3.2)),
    build(
        false,
        pts(-1.6, -2.5, -1.6, 4.5),
        pts(1.6, -2.5, 1.6, 4.5),
        pts(-1.6, 4.5, 1.6, -2.5),
        pts(-1.6, -2.5, 1.6, 4.5)),
    build(false, pts(-1.6, -2.5, 1.5, 2, 0, 4.5, -1.5, 2, 1.6, -2.5)),
  };

  // World space -> object space for normals
  private Matrix4 localNormalTransform = Matrix4.identity();

  // Results of the last pattern evaluation (primitives only, no allocation)
  private double grooveAmount;
  private double closestX;
  private double closestY;

  // ===== GC FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public VikingRuneMaterial() {
    this(0xFF606060, 0xFFE8D8C8, 0.35);
  }

  public VikingRuneMaterial(int stoneColor, int runeColor, double runeDepth) {
    this.stoneColorPacked = stoneColor;
    this.runeColorPacked = runeColor;
    this.runeDepth = Math.max(0, Math.min(1, runeDepth));

    this.stoneR = (stoneColor >> 16) & 0xFF;
    this.stoneG = (stoneColor >> 8) & 0xFF;
    this.stoneB = stoneColor & 0xFF;

    this.runeR = (runeColor >> 16) & 0xFF;
    this.runeG = (runeColor >> 8) & 0xFF;
    this.runeB = runeColor & 0xFF;

    this.specularR = 204;
    this.specularG = 204;
    this.specularB = 204;

    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    // The engine already passes the INVERSE object transform (world space -> object space),
    // so it must not be inverted again, otherwise the pattern moves against the shape.
    if (tm == null) tm = new Matrix4();
    Matrix4 forward = tm.inverse();
    this.objectTransform = (forward != null) ? forward : new Matrix4();
    this.inverseTransform = tm;
    Matrix4 toWorld = this.objectTransform.inverseTransposeForNormal();
    this.inverseTransposeTransform = (toWorld != null) ? toWorld : new Matrix4();
    Matrix4 toLocal = tm.inverseTransposeForNormal();
    this.localNormalTransform = (toLocal != null) ? toLocal : new Matrix4();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    if (inverseTransform == null) {
      return 0xFF000000;
    }

    // 1. Transform to local space
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // 2. Transform normal
    localNormalTransform.transformDirection(worldNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    // 3. Calculate rune carving
    int surfaceColor = calculateRuneCarving(tempLocalPoint);
    int surfR = (surfaceColor >> 16) & 0xFF;
    int surfG = (surfaceColor >> 8) & 0xFF;
    int surfB = surfaceColor & 0xFF;

    // The carved (bumped) normal goes back to world space for lighting
    inverseTransposeTransform.transformDirection(tempLocalNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    // 4. Light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;
    double intensity = tempLightProps.intensity;

    // 5. Ambient check
    // Less ambient light reaches the bottom of a groove
    double occlusion = 1.0 - 0.35 * runeDepth * grooveAmount;
    int ambient =
        ColorUtil.multiplyColors(surfaceColor, tempLightProps.color, ambientCoeff * occlusion);

    if (light instanceof MuratAmbientLight) {
      if (runeGlow <= 0.0 || grooveAmount <= 0.0) {
        return ambient;
      }
      double glow = runeGlow * grooveAmount;
      int glowR = clamp(((ambient >> 16) & 0xFF) + (int) (runeR * glow));
      int glowG = clamp(((ambient >> 8) & 0xFF) + (int) (runeG * glow));
      int glowB = clamp((ambient & 0xFF) + (int) (runeB * glow));
      return (0xFF000000 | (glowR << 16) | (glowG << 8) | glowB);
    }

    // 6. View direction - ZERO ALLOCATION
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 7. Diffuse
    double NdotL = Math.max(0.0, tempLocalNormal.dot(tempLightDir));
    double diffFactor = diffuseCoeff * NdotL * intensity;
    int diffR = (int) (surfR * diffFactor * lightR / 255.0);
    int diffG = (int) (surfG * diffFactor * lightG / 255.0);
    int diffB = (int) (surfB * diffFactor * lightB / 255.0);

    // 8. Reflection direction - ZERO ALLOCATION
    tempReflectDir.set(tempLightDir);
    tempReflectDir.negate();
    tempReflectDir.reflect(tempLocalNormal, tempReflectDir);

    // 9. Specular
    double RdotV = Math.max(0.0, tempReflectDir.dot(tempViewDir));
    double specFactor = Math.pow(RdotV, shininess) * specularCoeff * intensity;
    int specR = (int) (specularR * specFactor * lightR / 255.0);
    int specG = (int) (specularG * specFactor * lightG / 255.0);
    int specB = (int) (specularB * specFactor * lightB / 255.0);

    // 10. Combine
    int r = ((ambient >> 16) & 0xFF) + diffR + specR;
    int g = ((ambient >> 8) & 0xFF) + diffG + specG;
    int b = (ambient & 0xFF) + diffB + specB;

    r = clamp(r);
    g = clamp(g);
    b = clamp(b);

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  /**
   * Rune stone: bands of Elder Futhark runes carved into weathered granite. Returns the surface
   * color, tilts tempLocalNormal along the groove walls and sets grooveAmount.
   */
  private int calculateRuneCarving(Point3 point) {
    double px = point.x;
    double py = point.y;
    double pz = point.z;
    double nx = tempLocalNormal.x;
    double ny = tempLocalNormal.y;
    double nz = tempLocalNormal.z;

    // 1. Surface coordinates (u along a band, v across) and the direction of increasing u
    double u;
    double v;
    double eastX = 1.0;
    double eastY = 0.0;
    double eastZ = 0.0;
    double circleRadius = 0.0; // greater than zero on curved surfaces
    double sphereRadius = 0.0; // greater than zero on spheres
    if (Math.abs(nx) > FLAT_LIMIT) {
      u = nx > 0 ? -pz : pz;
      v = py;
      eastX = 0.0;
      eastZ = nx > 0 ? -1.0 : 1.0;
    } else if (Math.abs(ny) > FLAT_LIMIT) {
      u = px;
      v = ny > 0 ? -pz : pz;
    } else if (Math.abs(nz) > FLAT_LIMIT) {
      u = nz > 0 ? px : -px;
      v = py;
      eastX = nz > 0 ? 1.0 : -1.0;
    } else {
      double length = Math.sqrt(px * px + py * py + pz * pz);
      boolean spherical = length > 1.0e-9 && (px * nx + py * ny + pz * nz) / length > 0.9999;
      u = Math.atan2(px, pz);
      eastX = Math.cos(u);
      eastZ = -Math.sin(u);
      if (spherical) {
        sphereRadius = length;
        circleRadius = length;
        v = Math.asin(Math.max(-1.0, Math.min(1.0, py / length))) * length;
      } else {
        circleRadius = Math.sqrt(px * px + pz * pz);
        v = py;
      }
    }

    double unit = runeScale / 7.0;
    double cellWidth = 5.2 * unit;
    double rowHeight = 10.0 * unit;
    int row = (int) Math.floor(v / rowHeight + 0.5);
    double rowOffset = v / rowHeight + 0.5 - row;

    // 2. Cell of the rune. Curved surfaces get a whole number of runes, so there is no seam
    double columns;
    int count = 0;
    if (circleRadius > 0.0) {
      double radius = circleRadius;
      double localRadius = circleRadius;
      if (sphereRadius > 0.0) {
        radius = sphereRadius * Math.max(0.0, Math.cos(row * rowHeight / sphereRadius));
        localRadius = sphereRadius * Math.cos(v / sphereRadius);
      }
      count = Math.max(1, (int) Math.floor(2.0 * Math.PI * radius / cellWidth + 0.5));
      columns = (u / (2.0 * Math.PI) + 0.5) * count;
      cellWidth = 2.0 * Math.PI * localRadius / count;
    } else {
      columns = u / cellWidth;
    }
    int column = (int) Math.floor(columns);
    if (count > 0 && column >= count) column = count - 1;

    double gx = (columns - column - 0.5) * cellWidth / unit;
    double gy = (rowOffset - 0.5) * 10.0 + 1.0;

    // 3. Distance to the nearest carved line: band borders first, then the rune of this cell
    double border = Math.min(rowOffset, 1.0 - rowOffset) * 10.0;
    double distance = border;
    closestX = 0.0;
    closestY = rowOffset < 0.5 ? 1.0 : -1.0;

    boolean pole = sphereRadius > 0.0 && count < 7;
    if (!pole) {
      int order = column + 9 * row;
      double glyph;
      if ((order % 6 + 6) % 6 == 5) {
        // Word divider of two dots, as on real rune stones
        double dotY = gy > 1.0 ? gy - 2.6 : gy + 0.6;
        glyph = Math.sqrt(gx * gx + dotY * dotY) - 0.15;
        if (glyph < distance) direction(gx, dotY);
      } else {
        int rune = order % RUNES.length;
        if (rune < 0) rune += RUNES.length;
        glyph = runeDistance(RUNES[rune], gx, gy, distance);
      }
      distance = Math.min(distance, glyph);
    }

    // Chisel strokes are a little ragged
    distance += 0.22 * (valueNoise(px * 23.0, py * 23.0, pz * 23.0) - 0.5);
    double groove = 1.0 - smoothstep(GROOVE_HALF_WIDTH - 0.12, GROOVE_HALF_WIDTH + 0.12, distance);
    grooveAmount = groove;

    // 4. Weathered granite: large clouds, mineral grains, cracks and lichen
    double cloud = fbm(px * 2.2 + 3.1, py * 2.2 + 7.7, pz * 2.2 + 1.3);
    double grain = valueNoise(px * 42.0 + 9.0, py * 42.0 + 2.0, pz * 42.0 + 5.0);
    double tone = 0.70 + 0.55 * cloud + 0.30 * (grain - 0.5);
    double mica = smoothstep(0.80, 0.90, valueNoise(px * 60.0, py * 60.0, pz * 60.0));
    double ridge = fbm(px * 3.3 + 21.0, py * 3.3 + 8.0, pz * 3.3 + 17.0);
    double crack = smoothstep(0.975, 0.997, 1.0 - Math.abs(2.0 * ridge - 1.0));
    tone *= 1.0 - 0.28 * crack;

    double r = stoneR * tone + 70.0 * mica;
    double g = stoneG * tone + 70.0 * mica;
    double b = stoneB * tone + 75.0 * mica;

    double lichen =
        smoothstep(0.60, 0.74, fbm(px * 4.0 + 40.0, py * 4.0 + 12.0, pz * 4.0 + 27.0))
            * (0.45 + 0.55 * grain);
    r = lerp(r, 128.0, 0.6 * lichen);
    g = lerp(g, 138.0, 0.6 * lichen);
    b = lerp(b, 84.0, 0.6 * lichen);

    // 5. Paint left in the grooves, worn away in places
    double wear = fbm(px * 9.0 + 5.0, py * 9.0 + 33.0, pz * 9.0 + 14.0);
    double paint = groove * (0.95 - 0.45 * smoothstep(0.45, 0.75, wear));
    double wall = 0.72 + 0.28 * (1.0 - smoothstep(0.0, GROOVE_HALF_WIDTH, distance));
    r = lerp(r, runeR * wall, paint);
    g = lerp(g, runeG * wall, paint);
    b = lerp(b, runeB * wall, paint);

    // 6. Carved relief: V shaped groove walls plus the rough stone surface
    double northX = ny * eastZ - nz * eastY;
    double northY = nz * eastX - nx * eastZ;
    double northZ = nx * eastY - ny * eastX;
    double slope = 2.2 * runeDepth * groove;
    double bx = nx - slope * (closestX * eastX + closestY * northX);
    double by = ny - slope * (closestX * eastY + closestY * northY);
    double bz = nz - slope * (closestX * eastZ + closestY * northZ);

    double base = valueNoise(px * 17.0, py * 17.0, pz * 17.0);
    double dx = valueNoise(px * 17.0 + 0.35, py * 17.0, pz * 17.0) - base;
    double dy = valueNoise(px * 17.0, py * 17.0 + 0.35, pz * 17.0) - base;
    double dz = valueNoise(px * 17.0, py * 17.0, pz * 17.0 + 0.35) - base;
    double along = dx * nx + dy * ny + dz * nz;
    bx -= 0.9 * (dx - along * nx);
    by -= 0.9 * (dy - along * ny);
    bz -= 0.9 * (dz - along * nz);

    tempLocalNormal.set(bx, by, bz);
    tempLocalNormal.normalize();

    return (0xFF000000 | (clamp((int) r) << 16) | (clamp((int) g) << 8) | clamp((int) b));
  }

  /** Stores the unit direction from a carved line to the current point. */
  private void direction(double x, double y) {
    double length = Math.sqrt(x * x + y * y);
    closestX = length > 1.0e-9 ? x / length : 0.0;
    closestY = length > 1.0e-9 ? y / length : 0.0;
  }

  /**
   * Distance from a point to the strokes of a rune (x0, y0, x1, y1 quadruples). When a stroke is
   * closer than the given limit, the direction away from it is stored as well.
   */
  private double runeDistance(double[] segments, double x, double y, double limit) {
    double best = 1.0e9;
    double bestX = 0.0;
    double bestY = 0.0;
    for (int i = 0; i < segments.length; i += 4) {
      double ax = segments[i];
      double ay = segments[i + 1];
      double sx = segments[i + 2] - ax;
      double sy = segments[i + 3] - ay;
      double lengthSquared = sx * sx + sy * sy;
      double t = lengthSquared > 0.0 ? ((x - ax) * sx + (y - ay) * sy) / lengthSquared : 0.0;
      t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
      double ex = x - ax - t * sx;
      double ey = y - ay - t * sy;
      double squared = ex * ex + ey * ey;
      if (squared < best) {
        best = squared;
        bestX = ex;
        bestY = ey;
      }
    }
    double distance = Math.sqrt(best);
    if (distance < limit) direction(bestX, bestY);
    return distance;
  }

  /**
   * Turns polylines into segment quadruples. Called only once, when the class is loaded. With
   * smooth = true the polylines become Catmull-Rom curves mapped into the pen's nib space.
   */
  private static double[] build(boolean smooth, double[]... strokes) {
    int steps = smooth ? 4 : 1;
    int total = 0;
    for (int s = 0; s < strokes.length; s++) {
      total += (strokes[s].length / 2 - 1) * steps;
    }
    double[] out = new double[total * 4];
    int k = 0;
    for (int s = 0; s < strokes.length; s++) {
      double[] p = strokes[s];
      int points = p.length / 2;
      for (int i = 0; i < points - 1; i++) {
        int i0 = Math.max(0, i - 1);
        int i3 = Math.min(points - 1, i + 2);
        double lastX = p[2 * i];
        double lastY = p[2 * i + 1];
        for (int step = 1; step <= steps; step++) {
          double t = (double) step / steps;
          double nextX;
          double nextY;
          if (smooth) {
            nextX = catmullRom(p[2 * i0], p[2 * i], p[2 * i + 2], p[2 * i3], t);
            nextY = catmullRom(p[2 * i0 + 1], p[2 * i + 1], p[2 * i + 3], p[2 * i3 + 1], t);
            out[k++] = (lastX * NIB_COS + lastY * NIB_SIN) / NIB_LENGTH;
            out[k++] = (lastY * NIB_COS - lastX * NIB_SIN) / NIB_THICKNESS;
            out[k++] = (nextX * NIB_COS + nextY * NIB_SIN) / NIB_LENGTH;
            out[k++] = (nextY * NIB_COS - nextX * NIB_SIN) / NIB_THICKNESS;
          } else {
            nextX = p[2 * i + 2];
            nextY = p[2 * i + 3];
            out[k++] = lastX;
            out[k++] = lastY;
            out[k++] = nextX;
            out[k++] = nextY;
          }
          lastX = nextX;
          lastY = nextY;
        }
      }
    }
    return out;
  }

  private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
    return 0.5
        * (2.0 * p1
            + (p2 - p0) * t
            + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t * t
            + (3.0 * p1 - p0 - 3.0 * p2 + p3) * t * t * t);
  }

  private static double[] pts(double... values) {
    return values;
  }

  /** Fractal sum of value noise in [0, 1]. */
  private static double fbm(double x, double y, double z) {
    return 0.57 * valueNoise(x, y, z)
        + 0.29 * valueNoise(x * 2.03 + 1.7, y * 2.03 + 9.2, z * 2.03 + 5.4)
        + 0.14 * valueNoise(x * 4.11 + 3.1, y * 4.11 + 4.7, z * 4.11 + 8.8);
  }

  /** Trilinear value noise with a smooth fade, in [0, 1]. */
  private static double valueNoise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double fx = x - ix;
    double fy = y - iy;
    double fz = z - iz;
    fx = fx * fx * (3.0 - 2.0 * fx);
    fy = fy * fy * (3.0 - 2.0 * fy);
    fz = fz * fz * (3.0 - 2.0 * fz);
    double x00 = lerp(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
    double x10 = lerp(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
    double x01 = lerp(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
    double x11 = lerp(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);
    return lerp(lerp(x00, x10, fy), lerp(x01, x11, fy), fz);
  }

  /** Pseudo random value in [0, 1] for an integer cell. */
  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1442695041;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= h >>> 16;
    return (h & 0xFFFF) / 65535.0;
  }

  private static double lerp(double a, double b, double t) {
    return a + (b - a) * t;
  }

  private static double smoothstep(double low, double high, double value) {
    double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
    return t * t * (3.0 - 2.0 * t);
  }

  private int clamp(int value) {
    return Math.max(0, Math.min(255, value));
  }

  public void setAmbientCoeff(double ambientCoeff) {
    this.ambientCoeff = Math.max(0.0, Math.min(1.0, ambientCoeff));
  }

  public double getAmbientCoeff() {
    return ambientCoeff;
  }

  public void setRuneScale(double runeScale) {
    this.runeScale = Math.max(0.05, runeScale);
  }

  public double getRuneScale() {
    return runeScale;
  }

  public void setRuneGlow(double runeGlow) {
    this.runeGlow = Math.max(0.0, Math.min(1.0, runeGlow));
  }

  public double getRuneGlow() {
    return runeGlow;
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

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("VikingRuneMaterial vrune {\n");
    sb.append("        stoneColor = ")
        .append(ColorUtil.toColorString(stoneColorPacked))
        .append(";\n");
    sb.append("        runeColor = ")
        .append(ColorUtil.toColorString(runeColorPacked))
        .append(";\n");
    sb.append("        runeDepth = ").append(runeDepth).append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        runeScale = ").append(runeScale).append(";\n");
    sb.append("        runeGlow = ").append(runeGlow).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
