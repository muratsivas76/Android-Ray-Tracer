package net.murat.shape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.murat.material.Material;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Gem - a faceted gemstone in brilliant cut: a flat table on top, a crown, a thin girdle and a
 * pavilion that ends in a point at the bottom. Every facet is a flat plane, so the stone is a
 * convex polyhedron. With a glass material (PureDielectric, StainedGlass) the many internal
 * reflections give the typical sparkle of a diamond; with ior 2.42 the stone is a diamond.
 *
 * <p>Parameters (all but facets are relative to the radius, so the shape scales with it):
 *
 * <ul>
 *   <li>radius: radius of the girdle corners,
 *   <li>facets: number of main facets around the stone (3 to 32, 8 is the classic cut),
 *   <li>tableRatio: radius of the table relative to the girdle (0.3 to 0.9),
 *   <li>crownHeight: height from the girdle to the table,
 *   <li>pavilionDepth: depth from the girdle to the bottom point,
 *   <li>girdleThickness: height of the vertical band around the stone.
 * </ul>
 *
 * <p>The stone has 1 table, 2 * facets crown facets, facets girdle faces and 2 * facets pavilion
 * facets, in two rings each: the main facets and the half step facets (upper and lower girdle
 * facets).
 *
 * <p>The ray test clips the ray against the half spaces of all planes (slab method), which is exact
 * and cheap. The stone is centered on the origin, the table points to +y. Garbage free during
 * rendering.
 */
public class Gem implements EMShape {

  // =========================================================================
  // CONSTANTS
  // =========================================================================

  private static final List<IntersectionInterval> EMPTY_INTERVAL_LIST =
      java.util.Collections.emptyList();
  private static final Vector3 FALLBACK_NORMAL = new Vector3(0, 1, 0);

  private static final double MIN_T = 1.0e-6;
  private static final double PARALLEL_EPSILON = 1.0e-12;
  private static final int MIN_FACETS = 3;
  private static final int MAX_FACETS = 32;

  // =========================================================================
  // PROPERTIES
  // =========================================================================

  private double radius;
  private int facets;
  private double tableRatio;
  private double crownHeight;
  private double pavilionDepth;
  private double girdleThickness;

  private Material material;

  private Matrix4 transform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransformForNormal;

  private int shadowColor = 0xFF000000;
  private double shadowBias = 0.001;
  private Matrix4[] animTransforms = new Matrix4[] {new Matrix4(), new Matrix4()};

  private String otherAnimationInfo = "veofr,0e0fr,veofr";
  private boolean isVisibleSpecial = true;
  private boolean isVisible = true;
  private boolean isShadowEnable = true;
  private boolean isShadowOnly = false;
  private boolean isReflective = true;
  private boolean isRefractive = true;

  private String name = "gem";

  private List<Triangle> cachedTriangles;

  // Planes in object space: inside is dot(n, p) <= d. The normals are unit length.
  private double[] planeNx;
  private double[] planeNy;
  private double[] planeNz;
  private double[] planeD;
  private int planeCount;

  // Bounding sphere in object space
  private double boundCenterY;
  private double boundRadiusSquared;

  // =========================================================================
  // GC-FREE SCRATCH POOL
  // =========================================================================

  private final Point3 tempLocalPoint = new Point3();
  private final Point3 tempWorldPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempWorldNormal = new Vector3();
  private final Point3 tempOrigin = new Point3();
  private final Vector3 tempDirLocal = new Vector3();

  // Result of the last clip() call
  private double clipNear;
  private double clipFar;
  private int clipNearPlane;
  private int clipFarPlane;

  private final Intersection inHit = new Intersection();
  private final Intersection outHit = new Intersection();
  private final IntersectionInterval singleInterval =
      new IntersectionInterval(0, 0, inHit, outHit);
  private final List<IntersectionInterval> resultList =
      new ArrayList<IntersectionInterval>(1);

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  public Gem() {
    this(1.0, 8);
  }

  public Gem(double radius, int facets) {
    this(radius, facets, 0.56, 0.32, 0.86, 0.04);
  }

  public Gem(
      double radius,
      int facets,
      double tableRatio,
      double crownHeight,
      double pavilionDepth,
      double girdleThickness) {
    this.radius = Math.max(0.01, radius);
    this.facets = clampFacets(facets);
    this.tableRatio = clampTable(tableRatio);
    this.crownHeight = Math.max(0.02, crownHeight);
    this.pavilionDepth = Math.max(0.05, pavilionDepth);
    this.girdleThickness = Math.max(0.0, girdleThickness);
    this.material = null;
    initCommon();
  }

  private static int clampFacets(int f) {
    return Math.max(MIN_FACETS, Math.min(MAX_FACETS, f));
  }

  private static double clampTable(double t) {
    return Math.max(0.3, Math.min(0.9, t));
  }

  private void initCommon() {
    this.transform = new Matrix4();
    this.inverseTransform = new Matrix4();
    this.inverseTransposeTransformForNormal = new Matrix4();
    rebuild();
  }

  // =========================================================================
  // PARAMETERS
  // =========================================================================

  public double getRadius() {
    return this.radius;
  }

  public void setRadius(double radius) {
    this.radius = Math.max(0.01, radius);
    rebuild();
  }

  public int getFacets() {
    return this.facets;
  }

  public void setFacets(int facets) {
    this.facets = clampFacets(facets);
    rebuild();
  }

  public double getTableRatio() {
    return this.tableRatio;
  }

  public void setTableRatio(double tableRatio) {
    this.tableRatio = clampTable(tableRatio);
    rebuild();
  }

  public double getCrownHeight() {
    return this.crownHeight;
  }

  public void setCrownHeight(double crownHeight) {
    this.crownHeight = Math.max(0.02, crownHeight);
    rebuild();
  }

  public double getPavilionDepth() {
    return this.pavilionDepth;
  }

  public void setPavilionDepth(double pavilionDepth) {
    this.pavilionDepth = Math.max(0.05, pavilionDepth);
    rebuild();
  }

  public double getGirdleThickness() {
    return this.girdleThickness;
  }

  public void setGirdleThickness(double girdleThickness) {
    this.girdleThickness = Math.max(0.0, girdleThickness);
    rebuild();
  }

  /** Stores one plane with a unit length normal. */
  private void putPlane(int index, double nx, double ny, double nz, double d) {
    double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
    planeNx[index] = nx / len;
    planeNy[index] = ny / len;
    planeNz[index] = nz / len;
    planeD[index] = d / len;
  }

  /** Builds the planes of the cut from the parameters. */
  private void rebuild() {
    final int n = facets;
    final double step = 2.0 * Math.PI / n;
    final double half = Math.PI / n;

    // Apothem of the girdle polygon: the distance from the axis to the middle of a girdle side.
    double apothem = radius * Math.cos(half);
    double girdleHalf = 0.5 * girdleThickness * radius;
    double yTable = girdleHalf + crownHeight * radius;
    double yTip = girdleHalf + pavilionDepth * radius;
    double tableRadius = tableRatio * apothem;

    planeCount = 1 + 5 * n;
    planeNx = new double[planeCount];
    planeNy = new double[planeCount];
    planeNz = new double[planeCount];
    planeD = new double[planeCount];

    int p = 0;

    // Table
    putPlane(p++, 0.0, 1.0, 0.0, yTable);

    // Crown main facets: from the girdle edge up to the table edge
    double rise = yTable - girdleHalf;
    double shift = apothem - tableRadius;
    for (int k = 0; k < n; k++) {
      double f = step * k;
      putPlane(
          p++,
          rise * Math.cos(f),
          shift,
          rise * Math.sin(f),
          rise * apothem + shift * girdleHalf);
    }

    // Crown half step facets (upper girdle facets): cut the corners between the main facets
    double cornerRadius = radius * 0.985;
    double upperY = girdleHalf + 0.62 * (yTable - girdleHalf);
    double upperR = tableRadius / Math.cos(half) + 0.18 * (radius - tableRadius);
    double upperRise = upperY - girdleHalf;
    double upperShift = cornerRadius - upperR;
    for (int k = 0; k < n; k++) {
      double f = step * k + half;
      putPlane(
          p++,
          upperRise * Math.cos(f),
          upperShift,
          upperRise * Math.sin(f),
          upperRise * cornerRadius + upperShift * girdleHalf);
    }

    // Girdle: vertical band
    for (int k = 0; k < n; k++) {
      double f = step * k;
      putPlane(p++, Math.cos(f), 0.0, Math.sin(f), apothem);
    }

    // Pavilion main facets: from the girdle edge down to the bottom point
    double drop = yTip - girdleHalf;
    for (int k = 0; k < n; k++) {
      double f = step * k;
      putPlane(p++, drop * Math.cos(f), -apothem, drop * Math.sin(f), apothem * yTip);
    }

    // Pavilion half step facets (lower girdle facets)
    double lowerTip = yTip * 0.93;
    double lowerDrop = lowerTip - girdleHalf;
    for (int k = 0; k < n; k++) {
      double f = step * k + half;
      putPlane(
          p++,
          lowerDrop * Math.cos(f),
          -cornerRadius,
          lowerDrop * Math.sin(f),
          cornerRadius * lowerTip);
    }

    // Bounding sphere around the whole stone
    double top = yTable;
    double bottom = -lowerTip;
    this.boundCenterY = 0.5 * (top + bottom);
    double halfHeight = 0.5 * (top - bottom);
    double br = Math.sqrt(radius * radius + halfHeight * halfHeight) + 0.01;
    this.boundRadiusSquared = br * br;
    this.cachedTriangles = null;
  }

  // =========================================================================
  // RAY CLIPPING - GC-FREE
  // =========================================================================

  /**
   * Clips a local ray against all planes. Returns false when the ray misses the stone. On success
   * the entry and exit parameters and their plane indices are stored in clipNear, clipFar,
   * clipNearPlane and clipFarPlane (the entry is negative when the ray starts inside).
   */
  private boolean clip(Point3 o, Vector3 d) {
    // Early out against the bounding sphere
    double a = d.x * d.x + d.y * d.y + d.z * d.z;
    if (a < 1.0e-18) {
      return false;
    }
    double oy = o.y - boundCenterY;
    double b = o.x * d.x + oy * d.y + o.z * d.z;
    double c = o.x * o.x + oy * oy + o.z * o.z - boundRadiusSquared;
    if (b * b - a * c < 0.0) {
      return false;
    }

    double tNear = Double.NEGATIVE_INFINITY;
    double tFar = Double.POSITIVE_INFINITY;
    int nearPlane = -1;
    int farPlane = -1;

    for (int i = 0; i < planeCount; i++) {
      double nx = planeNx[i];
      double ny = planeNy[i];
      double nz = planeNz[i];
      double den = nx * d.x + ny * d.y + nz * d.z;
      double num = planeD[i] - (nx * o.x + ny * o.y + nz * o.z);
      if (Math.abs(den) < PARALLEL_EPSILON) {
        if (num < 0.0) {
          return false;
        }
        continue;
      }
      double t = num / den;
      if (den < 0.0) {
        if (t > tNear) {
          tNear = t;
          nearPlane = i;
        }
      } else {
        if (t < tFar) {
          tFar = t;
          farPlane = i;
        }
      }
      if (tNear > tFar) {
        return false;
      }
    }

    if (farPlane < 0) {
      return false;
    }
    clipNear = tNear;
    clipFar = tFar;
    clipNearPlane = nearPlane;
    clipFarPlane = farPlane;
    return true;
  }

  private boolean prepareRay(Ray ray) {
    if (inverseTransform == null) {
      return false;
    }
    inverseTransform.transformPoint(ray.getOrigin(), tempOrigin);
    inverseTransform.transformDirection(ray.getDirection(), tempDirLocal);
    return clip(tempOrigin, tempDirLocal);
  }

  /** Converts the normal of one local plane to world space, result in tempWorldNormal. */
  private Vector3 worldNormalOfPlane(int plane) {
    tempLocalNormal.set(planeNx[plane], planeNy[plane], planeNz[plane]);
    if (inverseTransposeTransformForNormal != null) {
      inverseTransposeTransformForNormal.transformVector(tempLocalNormal, tempWorldNormal);
      tempWorldNormal.normalize();
    } else {
      tempWorldNormal.set(tempLocalNormal);
    }
    return tempWorldNormal;
  }

  @Override
  public boolean intersect(Ray ray, Intersection hit) {
    if (!prepareRay(ray)) {
      return false;
    }
    double t;
    int plane;
    if (clipNear > MIN_T && clipNearPlane >= 0) {
      t = clipNear;
      plane = clipNearPlane;
    } else if (clipFar > MIN_T) {
      // The ray starts inside the stone: the first surface is the exit
      t = clipFar;
      plane = clipFarPlane;
    } else {
      return false;
    }
    ray.pointAtParameter(t, tempWorldPoint);
    hit.set(tempWorldPoint, worldNormalOfPlane(plane), t, this);
    return true;
  }

  @Override
  public List<IntersectionInterval> intersectAll(Ray ray) {
    if (!prepareRay(ray)) {
      return EMPTY_INTERVAL_LIST;
    }
    // Whole stone is behind the ray origin
    if (clipFar < Ray.EPSILON || clipNearPlane < 0) {
      return EMPTY_INTERVAL_LIST;
    }
    // Entry surface (clipNear may be negative if the ray starts inside the stone)
    ray.pointAtParameter(clipNear, tempWorldPoint);
    inHit.set(tempWorldPoint, worldNormalOfPlane(clipNearPlane), clipNear, this);
    // Exit surface
    ray.pointAtParameter(clipFar, tempWorldPoint);
    outHit.set(tempWorldPoint, worldNormalOfPlane(clipFarPlane), clipFar, this);

    singleInterval.set(clipNear, clipFar, inHit, outHit);
    resultList.clear();
    resultList.add(singleInterval);
    return resultList;
  }

  /** Surface normal in world space: the plane the point lies closest to (or beyond). */
  @Override
  public Vector3 getNormalAt(Point3 worldPoint) {
    if (inverseTransform == null) {
      return FALLBACK_NORMAL;
    }
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);
    double x = tempLocalPoint.x;
    double y = tempLocalPoint.y;
    double z = tempLocalPoint.z;
    int best = 0;
    double bestValue = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < planeCount; i++) {
      double v = planeNx[i] * x + planeNy[i] * y + planeNz[i] * z - planeD[i];
      if (v > bestValue) {
        bestValue = v;
        best = i;
      }
    }
    return worldNormalOfPlane(best);
  }

  // =========================================================================
  // EMShape ACCESSORS
  // =========================================================================

  @Override
  public Material getMaterial() {
    return material;
  }

  @Override
  public void setMaterial(Material material) {
    this.material = material;
  }

  @Override
  public void setTransform(Matrix4 transform) {
    if (transform == null) {
      transform = new Matrix4();
    }
    this.transform = transform;
    Matrix4 inv = transform.inverse();
    this.inverseTransform = inv != null ? inv : new Matrix4();
    // Normal matrix = transpose of the inverse transform (inverse-transpose of the forward one).
    this.inverseTransposeTransformForNormal = this.inverseTransform.transpose(new Matrix4());
    this.cachedTriangles = null;
  }

  @Override
  public Matrix4 getTransform() {
    return this.transform;
  }

  @Override
  public Matrix4 getInverseTransform() {
    return this.inverseTransform;
  }

  @Override
  public void setAnimationTransforms(Matrix4[] atm) {
    this.animTransforms = atm;
  }

  @Override
  public Matrix4[] getAnimationTransforms() {
    return this.animTransforms;
  }

  @Override
  public int getShadowColor() {
    return this.shadowColor;
  }

  @Override
  public void setShadowColor(int color) {
    this.shadowColor = color;
  }

  @Override
  public double getShadowBias() {
    return this.shadowBias;
  }

  @Override
  public void setShadowBias(double bias) {
    this.shadowBias = bias;
  }

  @Override
  public String getNameInfo() {
    return ("Gem: " + getTransform().toString());
  }

  @Override
  public String getOtherAnimationInfo() {
    return this.otherAnimationInfo;
  }

  @Override
  public void setOtherAnimationInfo(String str) {
    this.otherAnimationInfo = str;
  }

  @Override
  public boolean isVisible() {
    return this.isVisible;
  }

  @Override
  public boolean isShadowEnable() {
    return this.isShadowEnable;
  }

  @Override
  public boolean isShadowOnly() {
    return this.isShadowOnly;
  }

  @Override
  public boolean isReflective() {
    return this.isReflective;
  }

  @Override
  public boolean isRefractive() {
    return this.isRefractive;
  }

  @Override
  public void setVisible(boolean visible) {
    this.isVisible = visible;
  }

  @Override
  public void setShadowEnable(boolean enable) {
    this.isShadowEnable = enable;
  }

  @Override
  public void setShadowOnly(boolean only) {
    this.isShadowOnly = only;
  }

  @Override
  public void setReflective(boolean rfl) {
    this.isReflective = rfl;
  }

  @Override
  public void setRefractive(boolean rfr) {
    this.isRefractive = rfr;
  }

  @Override
  public boolean isVisibleSpecial() {
    return this.isVisibleSpecial;
  }

  @Override
  public void setVisibleSpecial(boolean visible) {
    this.isVisibleSpecial = visible;
  }

  @Override
  public String getName() {
    return this.name;
  }

  @Override
  public void setName(String name) {
    this.name = name;
  }

  // =========================================================================
  // MESH METHODS - called once, GC acceptable
  // =========================================================================

  /**
   * Builds the facets by clipping one large square on every plane against all other planes
   * (Sutherland-Hodgman), then splits every facet into triangles.
   */
  @Override
  public List<Triangle> generateMesh() {
    if (cachedTriangles != null) {
      return cachedTriangles;
    }
    List<Triangle> triangles = new ArrayList<Triangle>();
    final double big = 4.0 * (radius + (crownHeight + pavilionDepth) * radius + 1.0);

    for (int i = 0; i < planeCount; i++) {
      double nx = planeNx[i];
      double ny = planeNy[i];
      double nz = planeNz[i];
      double cx = nx * planeD[i];
      double cy = ny * planeD[i];
      double cz = nz * planeD[i];

      // Two axes in the plane
      double ax;
      double ay;
      double az;
      if (Math.abs(ny) < 0.9) {
        // cross(n, up)
        ax = -nz;
        ay = 0.0;
        az = nx;
      } else {
        // cross(n, xAxis)
        ax = 0.0;
        ay = nz;
        az = -ny;
      }
      double alen = Math.sqrt(ax * ax + ay * ay + az * az);
      ax /= alen;
      ay /= alen;
      az /= alen;
      double bx = ny * az - nz * ay;
      double by = nz * ax - nx * az;
      double bz = nx * ay - ny * ax;

      List<double[]> poly = new ArrayList<double[]>();
      poly.add(new double[] {cx - big * ax - big * bx, cy - big * ay - big * by,
          cz - big * az - big * bz});
      poly.add(new double[] {cx + big * ax - big * bx, cy + big * ay - big * by,
          cz + big * az - big * bz});
      poly.add(new double[] {cx + big * ax + big * bx, cy + big * ay + big * by,
          cz + big * az + big * bz});
      poly.add(new double[] {cx - big * ax + big * bx, cy - big * ay + big * by,
          cz - big * az + big * bz});

      for (int j = 0; j < planeCount && poly.size() >= 3; j++) {
        if (j == i) {
          continue;
        }
        poly = clipPolygon(poly, planeNx[j], planeNy[j], planeNz[j], planeD[j]);
      }
      if (poly.size() < 3) {
        continue;
      }

      // Fan triangulation, wound so that the normal points out of the stone
      double[] first = poly.get(0);
      for (int k = 1; k + 1 < poly.size(); k++) {
        double[] p1 = poly.get(k);
        double[] p2 = poly.get(k + 1);
        double ux = p1[0] - first[0];
        double uy = p1[1] - first[1];
        double uz = p1[2] - first[2];
        double vx = p2[0] - first[0];
        double vy = p2[1] - first[1];
        double vz = p2[2] - first[2];
        double tx = uy * vz - uz * vy;
        double ty = uz * vx - ux * vz;
        double tz = ux * vy - uy * vx;
        Point3 a = new Point3(first[0], first[1], first[2]);
        Point3 b = new Point3(p1[0], p1[1], p1[2]);
        Point3 c = new Point3(p2[0], p2[1], p2[2]);
        if (tx * nx + ty * ny + tz * nz >= 0.0) {
          triangles.add(new Triangle(a, b, c));
        } else {
          triangles.add(new Triangle(a, c, b));
        }
      }
    }
    cachedTriangles = triangles;
    return triangles;
  }

  /** Clips a convex polygon against the half space dot(n, p) <= d. */
  private static List<double[]> clipPolygon(
      List<double[]> poly, double nx, double ny, double nz, double d) {
    List<double[]> out = new ArrayList<double[]>(poly.size() + 2);
    int count = poly.size();
    for (int i = 0; i < count; i++) {
      double[] p = poly.get(i);
      double[] q = poly.get((i + 1) % count);
      double dp = nx * p[0] + ny * p[1] + nz * p[2] - d;
      double dq = nx * q[0] + ny * q[1] + nz * q[2] - d;
      if (dp <= 0.0) {
        out.add(p);
      }
      if ((dp < 0.0) != (dq < 0.0) && dp != dq) {
        double t = dp / (dp - dq);
        out.add(
            new double[] {
              p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t, p[2] + (q[2] - p[2]) * t
            });
      }
    }
    return out;
  }

  @Override
  public List<Triangle> getTriangles() {
    return cachedTriangles;
  }

  @Override
  public String toObjString() {
    StringBuilder sb = new StringBuilder();
    sb.append("# Murat Ray Tracer Mesh File\n");
    sb.append("# Shape: Gem\n");
    sb.append("# Generated: ").append(new java.util.Date()).append("\n");
    if (material != null) {
      sb.append("# Material: ").append(material.getClass().getSimpleName()).append("\n");
    }
    sb.append("\n");

    List<Triangle> triangles = generateMesh();
    if (triangles == null || triangles.isEmpty()) {
      sb.append("# No triangles generated\n");
      return sb.toString();
    }

    Matrix4 trans = (transform != null) ? transform : new Matrix4();
    List<Point3> vertices = new ArrayList<Point3>();
    Map<String, Integer> lookup = new HashMap<String, Integer>();
    int[] indices = new int[triangles.size() * 3];
    for (int i = 0; i < triangles.size(); i++) {
      Triangle tri = triangles.get(i);
      indices[i * 3] = getOrAddVertex(vertices, lookup, trans.transformPoint(tri.getV0()));
      indices[i * 3 + 1] = getOrAddVertex(vertices, lookup, trans.transformPoint(tri.getV1()));
      indices[i * 3 + 2] = getOrAddVertex(vertices, lookup, trans.transformPoint(tri.getV2()));
    }

    sb.append("# ===== VERTICES =====\n");
    for (Point3 v : vertices) {
      sb.append(String.format(java.util.Locale.US, "v %.6f %.6f %.6f\n", v.x, v.y, v.z));
    }
    sb.append("\n# ===== TRIANGLES =====\n");
    for (int i = 0; i < triangles.size(); i++) {
      sb.append(
          String.format(
              java.util.Locale.US,
              "f %d %d %d\n",
              indices[i * 3] + 1,
              indices[i * 3 + 1] + 1,
              indices[i * 3 + 2] + 1));
    }
    if (material != null) {
      sb.append("\n# ===== MATERIAL =====\n");
      sb.append("material = ").append(material.toString()).append("\n");
    }
    sb.append("\n# ===== END =====\n");
    return sb.toString();
  }

  private int getOrAddVertex(List<Point3> vertices, Map<String, Integer> map, Point3 v) {
    String key = String.format(java.util.Locale.US, "%.5f,%.5f,%.5f", v.x, v.y, v.z);
    Integer existing = map.get(key);
    if (existing != null) {
      return existing.intValue();
    }
    int index = vertices.size();
    vertices.add(new Point3(v.x, v.y, v.z));
    map.put(key, Integer.valueOf(index));
    return index;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("Gem " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    sb.append("    radius = " + radius + ";\n");
    sb.append("    facets = " + facets + ";\n");
    sb.append("    tableRatio = " + tableRatio + ";\n");
    sb.append("    crownHeight = " + crownHeight + ";\n");
    sb.append("    pavilionDepth = " + pavilionDepth + ";\n");
    sb.append("    girdleThickness = " + girdleThickness + ";\n");
    sb.append("\n");
    sb.append("    " + getTransform().toString() + "\n");
    sb.append("\n");
    sb.append("    firstAnim_" + animTransforms[0].toString() + "\n");
    sb.append("    secondAnim_" + animTransforms[1].toString() + "\n");
    sb.append("    otherAnimationInfo = " + otherAnimationInfo + ";\n");
    sb.append("\n");
    sb.append("    shadowColor = " + ColorUtil.toColorString(shadowColor) + ";\n");
    sb.append("    shadowBias = " + shadowBias + ";\n");
    sb.append("\n");
    sb.append("    isVisibleSpecial = " + isVisibleSpecial + ";\n");
    sb.append("    isVisible = " + isVisible + ";\n");
    sb.append("    isShadowEnable = " + isShadowEnable + ";\n");
    sb.append("    isShadowOnly = " + isShadowOnly + ";\n");
    sb.append("    isReflective = " + isReflective + ";\n");
    sb.append("    isRefractive = " + isRefractive + ";\n");
    sb.append("\n");
    sb.append("    material = " + (material != null ? material.toString() : "null") + ";\n}");
    return sb.toString();
  }
}
