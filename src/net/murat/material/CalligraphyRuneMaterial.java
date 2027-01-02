package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class CalligraphyRuneMaterial implements Material {
  private final int parchmentColorPacked;
  private final int inkColorPacked;
  private final int goldLeafColorPacked;
  private final double writingIntensity;
  private Matrix4 objectTransform;

  // Pre-computed inverse matrix to save billions of dynamic CPU iterations inside the loop
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-allocated static global constants to achieve clean zero-allocation pipeline paths
  private static final int WHITE_REFERENCE = ColorUtil.WHITE;

  private final double ambientCoeff = 0.45;
  private final double diffuseCoeff = 0.8;
  private final double specularCoeff = 0.18;
  private final double shininess = 25.0;
  private final double reflectivity = 0.1;
  private final double ior = 1.6;
  private final double transparency = 0.0;

  // ===== PEN AND PAGE LAYOUT =====
  private static final double CELL_WIDTH = 0.25;
  private static final double CELL_HEIGHT = 0.35;
  private static final double UNIT = 0.025; // size of one pen unit in object space
  private static final double FLAT_LIMIT = 0.999999; // normals beyond this are flat faces
  private static final double NIB_ANGLE = Math.toRadians(70.0);
  private static final double NIB_COS = Math.cos(NIB_ANGLE);
  private static final double NIB_SIN = Math.sin(NIB_ANGLE);
  private static final double NIB_LENGTH = 0.62;
  private static final double NIB_THICKNESS = 0.24;

  // Isolated Arabic letters in alphabet order, as pen strokes (x, y pairs; baseline is y = 0)
  private static final double[][] LETTERS = {
    build(true, pts(0.5, 5.8, 0.3, 3.5, 0.3, 1.6, -0.1, -0.2), pts(-0.4, 5.1, 0.5, 5.8)), // alif
    build(true, pts(3.6, 2, 3.8, 0.8, 2.8, 0.1, 0, -0.2, -2.6, 0, -3.6, 0.7, -3.4, 1.9)), // ba
    build(true, pts(3.6, 2, 3.8, 0.8, 2.8, 0.1, 0, -0.2, -2.6, 0, -3.6, 0.7, -3.4, 1.9)), // ta
    build(true, pts(3.6, 2, 3.8, 0.8, 2.8, 0.1, 0, -0.2, -2.6, 0, -3.6, 0.7, -3.4, 1.9)), // tha
    build(
        true,
        pts(-3, 2.4, -1.2, 3.4, 0.8, 2.6, 3, 2.8),
        pts(1.4, 2.6, -1.2, 1.4, -2.4, -0.6, -1.6, -2.8, 0.6, -3.6, 2.8, -2.8)), // jim
    build(
        true,
        pts(-3, 2.4, -1.2, 3.4, 0.8, 2.6, 3, 2.8),
        pts(1.4, 2.6, -1.2, 1.4, -2.4, -0.6, -1.6, -2.8, 0.6, -3.6, 2.8, -2.8)), // hha
    build(
        true,
        pts(-3, 2.4, -1.2, 3.4, 0.8, 2.6, 3, 2.8),
        pts(1.4, 2.6, -1.2, 1.4, -2.4, -0.6, -1.6, -2.8, 0.6, -3.6, 2.8, -2.8)), // kha
    build(true, pts(-0.8, 3.6, 1, 2, 1.8, 0.7, 0.8, 0, -1.2, 0, -2, 0.7)), // dal
    build(true, pts(-0.8, 3.6, 1, 2, 1.8, 0.7, 0.8, 0, -1.2, 0, -2, 0.7)), // dhal
    build(true, pts(1.2, 2, 1.6, 0.6, 1, -1.2, -0.6, -2.4, -2.6, -2.9)), // ra
    build(true, pts(1.2, 2, 1.6, 0.6, 1, -1.2, -0.6, -2.4, -2.6, -2.9)), // zay
    build(
        true,
        pts(3.8, 2, 3.5, 0.6, 2.7, 0.3, 2.3, 1.7),
        pts(2.3, 1.7, 2.0, 0.5, 1.2, 0.3, 0.8, 1.7),
        pts(0.8, 1.7, 0.7, 0, 0, -1.8, -1.8, -2.6, -3.3, -1.8, -3.7, 0.4)), // sin
    build(
        true,
        pts(3.8, 2, 3.5, 0.6, 2.7, 0.3, 2.3, 1.7),
        pts(2.3, 1.7, 2.0, 0.5, 1.2, 0.3, 0.8, 1.7),
        pts(0.8, 1.7, 0.7, 0, 0, -1.8, -1.8, -2.6, -3.3, -1.8, -3.7, 0.4)), // shin
    build(
        true,
        pts(0.2, 0.2, 1.6, 1.9, 3.1, 2.4, 4, 1.5, 3.2, 0.3, 1.7, 0, 0.2, 0.2),
        pts(0.2, 0.2, 0, 1.8),
        pts(0.2, 0.2, 0, -1.4, -1.6, -2.6, -3.3, -1.8, -3.7, 0.4)), // sad
    build(
        true,
        pts(0.2, 0.2, 1.6, 1.9, 3.1, 2.4, 4, 1.5, 3.2, 0.3, 1.7, 0, 0.2, 0.2),
        pts(0.2, 0.2, 0, 1.8),
        pts(0.2, 0.2, 0, -1.4, -1.6, -2.6, -3.3, -1.8, -3.7, 0.4)), // dad
    build(
        true,
        pts(-3.2, 0, -0.8, 1.8, 1.2, 2.5, 2.7, 1.6, 2, 0.4, -0.2, -0.1, -3.2, 0),
        pts(-1.6, 5.8, -1.3, 3, -1.4, 1.1)), // tah
    build(
        true,
        pts(-3.2, 0, -0.8, 1.8, 1.2, 2.5, 2.7, 1.6, 2, 0.4, -0.2, -0.1, -3.2, 0),
        pts(-1.6, 5.8, -1.3, 3, -1.4, 1.1)), // zah
    build(
        true,
        pts(1.8, 3.3, 0.4, 3.9, -0.8, 2.9, -0.2, 1.9, 1.8, 2.1),
        pts(1.8, 2.1, -0.8, 1, -2.2, -0.8, -1.4, -2.8, 0.8, -3.6, 2.8, -2.8)), // ayn
    build(
        true,
        pts(1.8, 3.3, 0.4, 3.9, -0.8, 2.9, -0.2, 1.9, 1.8, 2.1),
        pts(1.8, 2.1, -0.8, 1, -2.2, -0.8, -1.4, -2.8, 0.8, -3.6, 2.8, -2.8)), // ghayn
    build(
        true,
        pts(2.2, 0.2, 1.6, 1.4, 2.4, 2.4, 3.4, 1.8, 3.2, 0.5, 2.2, 0.2),
        pts(2.2, 0.2, 0, -0.2, -2.6, 0, -3.6, 0.7, -3.4, 1.9)), // fa
    build(
        true,
        pts(2.4, 1, 0.9, 1.2, 0.8, 2.6, 1.8, 3, 2.6, 2.2, 2.4, 1),
        pts(2.6, 2.2, 2.5, -0.2, 1.4, -2.2, -0.8, -2.8, -2.6, -1.8, -2.8, 0.4)), // qaf
    build(
        true,
        pts(2.6, 5.8, 2.3, 3, 2.4, 0.8, 1.4, 0, -2.4, 0, -3.4, 0.7, -3.2, 1.9),
        pts(0.5, 3.6, -0.8, 3.3, 0.3, 2.4, -1, 1.8)), // kaf
    build(true, pts(2.2, 5.8, 2.1, 3, 2, 1, 1.6, -1.2, 0, -2.3, -1.7, -1.7, -2.4, 0.6)), // lam
    build(
        true,
        pts(0.6, 0.4, 1.4, 1.8, 2.7, 1.6, 2.8, 0.4, 1.6, 0, 0.6, 0.4),
        pts(0.6, 0.4, -0.8, 0.2, -1.3, -1.4, -1.2, -4)), // mim
    build(true, pts(2.6, 1.8, 2.4, -0.6, 0.8, -2.2, -1.2, -2.2, -2.6, -0.8, -2.6, 1)), // nun
    build(
        true,
        pts(0.2, 3.8, 1.8, 2.4, 2.2, 0.8, 0.8, 0, -0.9, 0.2, -1.4, 1.4, -0.4, 2.4, 0.2, 3.8)), // ha
    build(
        true,
        pts(1.2, 0.8, 0.7, 2, 1.6, 2.9, 2.6, 2.2, 2.4, 1, 1.2, 0.8),
        pts(2.6, 2.2, 2.3, -0.4, 0.9, -2, -1.6, -2.8)), // waw
    build(
        true,
        pts(
            3, 2.2, 1.6, 2.8, 0.4, 2, 1.4, 1, 2.3, 0, 1.4, -1.4, -1, -1.9, -2.7, -1.1, -3,
            0.6)), // ya
  };

  // Centers of the letter dots, same order as LETTERS
  private static final double[][] DOTS = {
    {}, // alif
    {0, -1.8}, // ba
    {-0.7, 1.8, 0.7, 1.8}, // ta
    {-0.7, 1.6, 0.7, 1.6, 0, 2.8}, // tha
    {0.2, -1.0}, // jim
    {}, // hha
    {0, 4.9}, // kha
    {}, // dal
    {-0.6, 5.0}, // dhal
    {}, // ra
    {1.2, 3.8}, // zay
    {}, // sin
    {2.5, 3.2, 1.3, 3.2, 1.9, 4.3}, // shin
    {}, // sad
    {2.4, 4.0}, // dad
    {}, // tah
    {0.8, 4.2}, // zah
    {}, // ayn
    {0.4, 5.4}, // ghayn
    {2.6, 4.0}, // fa
    {1.1, 4.5, 2.4, 4.5}, // qaf
    {}, // kaf
    {}, // lam
    {}, // mim
    {0, 1.4}, // nun
    {}, // ha
    {}, // waw
    {-0.7, -3.4, 0.7, -3.4}, // ya
  };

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

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final Vector3 tempViewDirPattern = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public CalligraphyRuneMaterial() {
    this(0xFFF5DEB3, 0xFF2F4F4F, 0xFFFFD700, 0.65);
  }

  public CalligraphyRuneMaterial(
      int parchmentColor, int inkColor, int goldLeafColor, double writingIntensity) {
    this.parchmentColorPacked = parchmentColor;
    this.inkColorPacked = inkColor;
    this.goldLeafColorPacked = goldLeafColor;
    this.writingIntensity = Math.max(0.0, Math.min(1.0, writingIntensity));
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
    // World space -> object space for normals
    Matrix4 normalMatrix = tm.inverseTransposeForNormal();
    this.inverseTransposeTransform = (normalMatrix != null) ? normalMatrix : new Matrix4();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    // 1. Transform to local space - ZERO ALLOCATION (FIXED!)
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // 2. Transform normal - ZERO ALLOCATION (FIXED!)
    inverseTransposeTransform.transformDirection(worldNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    // 3. Calculate writing pattern - ZERO ALLOCATION (FIXED!)
    int surfaceColor = calculateWritingPattern(tempLocalPoint, tempLocalNormal);

    // Lighting is calculated in world space, so switch back to the world space normal
    tempLocalNormal.set(worldNormal);
    tempLocalNormal.normalize();

    // 4. Get light properties - ZERO ALLOCATION (FIXED!)
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);

    // 5. Ambient
    int ambient = ColorUtil.multiplyColors(surfaceColor, tempLightProps.color, ambientCoeff);

    if (light instanceof MuratAmbientLight) {
      return ambient;
    }

    // 6. Light direction
    tempLightDir.set(tempLightProps.direction);

    // 7. Diffuse
    double NdotL = Math.max(0.0, tempLocalNormal.dot(tempLightDir));
    int diffuse =
        ColorUtil.multiplyColors(
            surfaceColor, tempLightProps.color, diffuseCoeff * NdotL * tempLightProps.intensity);

    // 8. View direction - ZERO ALLOCATION (FIXED!)
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 9. Reflection direction - ZERO ALLOCATION (FIXED!)
    tempReflectDir.set(tempLightDir);
    tempReflectDir.negate();
    tempReflectDir.reflect(tempLocalNormal, tempReflectDir);

    // 10. Specular
    double RdotV = Math.max(0.0, tempReflectDir.dot(tempViewDir));
    double specFactor = Math.pow(RdotV, shininess) * tempLightProps.intensity;

    int specular =
        ColorUtil.multiplyColors(
            goldLeafColorPacked, tempLightProps.color, specularCoeff * specFactor);

    return ColorUtil.combineColors(ambient, diffuse, specular);
  }

  /**
   * Manuscript page wrapped around the shape: rows of isolated Arabic letters (alphabet order,
   * right to left, written with a slanted reed pen) alternate with rows of Elder Futhark runes in
   * gold leaf, on aged parchment. Spheres get whole letters per latitude band, so there is no seam.
   */
  private int calculateWritingPattern(Point3 point, Vector3 normal) {
    double px = point.x;
    double py = point.y;
    double pz = point.z;
    double nx = normal.x;
    double ny = normal.y;
    double nz = normal.z;

    // 1. Surface coordinates: u runs along a writing line, v runs up across the lines
    double u;
    double v;
    double circleRadius = 0.0; // greater than zero on curved surfaces
    double sphereRadius = 0.0; // greater than zero on spheres
    if (Math.abs(nx) > FLAT_LIMIT) {
      u = nx > 0 ? -pz : pz;
      v = py;
    } else if (Math.abs(ny) > FLAT_LIMIT) {
      u = px;
      v = ny > 0 ? -pz : pz;
    } else if (Math.abs(nz) > FLAT_LIMIT) {
      u = nz > 0 ? px : -px;
      v = py;
    } else {
      double length = Math.sqrt(px * px + py * py + pz * pz);
      boolean spherical = length > 1.0e-9 && (px * nx + py * ny + pz * nz) / length > 0.9999;
      double longitude = Math.atan2(px, pz);
      if (spherical) {
        sphereRadius = length;
        v = Math.asin(Math.max(-1.0, Math.min(1.0, py / length))) * length;
        circleRadius = length;
      } else {
        circleRadius = Math.sqrt(px * px + pz * pz);
        v = py;
      }
      u = longitude;
    }

    int row = (int) Math.floor(v / CELL_HEIGHT);
    double rowFraction = v / CELL_HEIGHT - row;

    // 2. Cell of the letter inside the row
    double columns;
    int count = 0;
    double cellWidth = CELL_WIDTH;
    if (circleRadius > 0.0) {
      // A whole number of letters goes around the shape
      double radius = circleRadius;
      if (sphereRadius > 0.0) {
        double latitude = (row + 0.5) * CELL_HEIGHT / sphereRadius;
        radius = sphereRadius * Math.max(0.0, Math.cos(latitude));
      }
      count = Math.max(1, (int) Math.floor(2.0 * Math.PI * radius / CELL_WIDTH + 0.5));
      columns = (u / (2.0 * Math.PI) + 0.5) * count;
      double localRadius = sphereRadius > 0.0 ? sphereRadius * Math.cos(v / sphereRadius) : radius;
      cellWidth = 2.0 * Math.PI * localRadius / count;
    } else {
      columns = u / CELL_WIDTH;
    }
    int column = (int) Math.floor(columns);
    if (count > 0 && column >= count) column = count - 1;
    double columnFraction = columns - column;

    // Position inside the cell, measured in pen units
    double gx = (columnFraction - 0.5) * cellWidth / UNIT;
    double gy = (rowFraction - 0.5) * CELL_HEIGHT / UNIT + 1.0;

    // 3. Aged parchment: soft mottling, fibers and small foxing stains
    double mottle = fbm(px * 3.1 + 7.3, py * 3.1 + 1.9, pz * 3.1 + 4.4);
    double fiber = valueNoise(px * 9.0 + 2.2, py * 70.0 + 8.1, pz * 9.0 + 5.7);
    double stain = smoothstep(0.62, 0.80, fbm(px * 7.0 + 31.0, py * 7.0 + 17.0, pz * 7.0 + 3.0));
    double paperTone = 0.84 + 0.24 * mottle + 0.07 * (fiber - 0.5) - 0.16 * stain;
    double r = ((parchmentColorPacked >> 16) & 0xFF) * paperTone;
    double g = ((parchmentColorPacked >> 8) & 0xFF) * paperTone;
    double b = (parchmentColorPacked & 0xFF) * paperTone * (1.0 - 0.10 * stain);

    double opacity = Math.min(1.0, writingIntensity * 1.6);
    double weight = 0.65 + 0.55 * writingIntensity;

    // Gold leaf is slightly uneven and brighter where it faces the viewer axis
    tempViewDirPattern.set(0, 0, 1);
    double viewEffect = Math.abs(tempViewDirPattern.dot(normal)) * 0.5 + 0.5;
    double leaf = valueNoise(px * 28.0, py * 28.0, pz * 28.0);
    double goldTone = (0.72 + 0.40 * leaf) * (0.70 + 0.30 * viewEffect);
    double goldR = Math.min(255.0, ((goldLeafColorPacked >> 16) & 0xFF) * goldTone);
    double goldG = Math.min(255.0, ((goldLeafColorPacked >> 8) & 0xFF) * goldTone);
    double goldB = Math.min(255.0, (goldLeafColorPacked & 0xFF) * goldTone);

    int inkR = (inkColorPacked >> 16) & 0xFF;
    int inkG = (inkColorPacked >> 8) & 0xFF;
    int inkB = inkColorPacked & 0xFF;

    // 4. Gold rule between two lines of writing
    double edge = Math.min(rowFraction, 1.0 - rowFraction) * CELL_HEIGHT / UNIT;
    double rule = (1.0 - smoothstep(0.22, 0.42, edge)) * opacity;
    r = lerp(r, goldR, rule);
    g = lerp(g, goldG, rule);
    b = lerp(b, goldB, rule);

    // Close to the poles of a sphere there is no room for letters
    boolean pole = sphereRadius > 0.0 && count < 6;

    if (!pole && (row & 1) == 0) {
      // 5a. Arabic letters, read from right to left
      int order = (count > 0 ? count - 1 - column : -column) - 5 * (row >> 1);
      int letter = order % LETTERS.length;
      if (letter < 0) letter += LETTERS.length;
      double distance = letterDistance(letter, gx, gy, weight);
      // Dry reed pen leaves a little paper showing through
      double dryness = 0.88 + 0.12 * valueNoise(px * 45.0, py * 45.0, pz * 45.0);
      double ink = (1.0 - smoothstep(-0.12, 0.14, distance)) * opacity * dryness;
      r = lerp(r, inkR, ink);
      g = lerp(g, inkG, ink);
      b = lerp(b, inkB, ink);
    } else if (!pole) {
      // 5b. Runes: gold leaf with a thin ink contour
      int order = column + 7 * (row >> 1);
      int rune = order % RUNES.length;
      if (rune < 0) rune += RUNES.length;
      double distance = strokeDistance(RUNES[rune], gx, gy) - 0.34 * weight;
      double contour = (1.0 - smoothstep(0.18, 0.40, distance)) * opacity;
      r = lerp(r, inkR, contour);
      g = lerp(g, inkG, contour);
      b = lerp(b, inkB, contour);
      double fill = (1.0 - smoothstep(-0.10, 0.10, distance)) * opacity;
      r = lerp(r, goldR, fill);
      g = lerp(g, goldG, fill);
      b = lerp(b, goldB, fill);
    }

    int color = 0xFF000000 | (toChannel(r) << 16) | (toChannel(g) << 8) | toChannel(b);
    return color;
  }

  /**
   * Distance to the ink edge of a letter (negative inside). The broad nib is an ellipse held at
   * NIB_ANGLE, so strokes are thick or thin depending on their direction, and dots are rhombic.
   */
  private static double letterDistance(int letter, double x, double y, double weight) {
    double a = (x * NIB_COS + y * NIB_SIN) / NIB_LENGTH;
    double c = (y * NIB_COS - x * NIB_SIN) / NIB_THICKNESS;
    double distance = (strokeDistance(LETTERS[letter], a, c) - weight) * NIB_THICKNESS * 1.6;

    double[] dots = DOTS[letter];
    for (int i = 0; i < dots.length; i += 2) {
      double dot = Math.abs(x - dots[i]) + Math.abs(y - dots[i + 1]) - 0.75 * (0.5 + 0.5 * weight);
      distance = Math.min(distance, dot * 0.7071067811865476);
    }
    return distance;
  }

  /** Distance from a point to a set of line segments stored as x0, y0, x1, y1 quadruples. */
  private static double strokeDistance(double[] segments, double x, double y) {
    double best = 1.0e9;
    for (int i = 0; i < segments.length; i += 4) {
      double ax = segments[i];
      double ay = segments[i + 1];
      double dx = segments[i + 2] - ax;
      double dy = segments[i + 3] - ay;
      double lengthSquared = dx * dx + dy * dy;
      double t = lengthSquared > 0.0 ? ((x - ax) * dx + (y - ay) * dy) / lengthSquared : 0.0;
      t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
      double ex = x - ax - t * dx;
      double ey = y - ay - t * dy;
      double squared = ex * ex + ey * ey;
      if (squared < best) best = squared;
    }
    return Math.sqrt(best);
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

  private static int toChannel(double value) {
    return value <= 0.0 ? 0 : (value >= 255.0 ? 255 : (int) (value + 0.5));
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
    sb.append("CalligraphyRuneMaterial calligraphy {\n");
    sb.append("        parchmentColor = ")
        .append(ColorUtil.toColorString(parchmentColorPacked))
        .append(";\n");
    sb.append("        inkColor = ").append(ColorUtil.toColorString(inkColorPacked)).append(";\n");
    sb.append("        goldLeafColor = ")
        .append(ColorUtil.toColorString(goldLeafColorPacked))
        .append(";\n");
    sb.append("        writingIntensity = ").append(writingIntensity).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
