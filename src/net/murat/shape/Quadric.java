package net.murat.shape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.murat.material.Material;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Quadric - a superquadric: one family of smooth solids that runs from a box through a sphere to
 * a star. Two exponents control the shape:
 *
 * <ul>
 *   <li>exponent1 shapes the profile from top to bottom (north-south),
 *   <li>exponent2 shapes the cross section around the vertical axis (east-west).
 * </ul>
 *
 * <p>An exponent of 1 is round (1 and 1 is a sphere or an ellipsoid), a value below 1 squares the
 * shape (0.1 and 0.1 is almost a box with rounded edges), 2 makes pointed shapes (2 and 2 is an
 * octahedron), and in between you get pillows, barrels, spinning tops and stars. Both exponents
 * are limited to 0.1 ... 2.0.
 *
 * <p>The surface is the set of points where
 *
 * <pre>
 *   ( |x/rx|^(2/e2) + |z/rz|^(2/e2) )^(e2/e1) + |y/ry|^(2/e1) = 1
 * </pre>
 *
 * <p>The ray test clips the ray with the bounding box, scans the clipped part in equal steps for
 * sign changes of the function and refines every sign change by bisection. Shapes with both
 * exponents up to 1 are convex and need fewer steps. t values stay in the parametrization of the
 * incoming ray, so scaled transforms, rays that start inside (refraction) and CSG intervals work.
 * The normal is the exact gradient. Garbage free during rendering.
 */
public class Quadric implements EMShape {

  // =========================================================================
  // CONSTANTS
  // =========================================================================

  private static final List<IntersectionInterval> EMPTY_INTERVAL_LIST =
      java.util.Collections.emptyList();
  private static final Vector3 FALLBACK_NORMAL = new Vector3(0, 1, 0);

  private static final double MIN_EXPONENT = 0.1;
  private static final double MAX_EXPONENT = 2.0;
  private static final double MIN_RADIUS = 0.001;
  private static final double BOX_MARGIN = 1.0e-3;
  private static final double MIN_HIT_T = 1.0e-4;
  private static final int STEPS_CONVEX = 32;
  private static final int STEPS_GENERAL = 64;
  private static final int BISECTIONS = 24;
  private static final double GRAZE_VALUE = 0.35;
  private static final int GRAZE_SUBSTEPS = 8;
  private static final int MAX_CROSSINGS = 16;
  private static final int MAX_INTERVALS = 8;

  // =========================================================================
  // PROPERTIES
  // =========================================================================

  private double radiusX;
  private double radiusY;
  private double radiusZ;
  private double exponent1;
  private double exponent2;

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

  private String name = "quadric";

  private List<Triangle> cachedTriangles;

  // Derived powers
  private double powerXZ; // 2 / e2
  private double powerY; // 2 / e1
  private double powerOuter; // e2 / e1

  // =========================================================================
  // GC-FREE SCRATCH POOL
  // =========================================================================

  private final Point3 tempLocalPoint = new Point3();
  private final Point3 tempWorldPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempWorldNormal = new Vector3();
  private final Point3 tempOrigin = new Point3();
  private final Vector3 tempDirLocal = new Vector3();

  // Result of the last boxClip() call
  private double boxNear;
  private double boxFar;

  // Crossing list of the last findCrossings() call
  private final double[] crossT = new double[MAX_CROSSINGS];
  private final boolean[] crossEnter = new boolean[MAX_CROSSINGS];

  private final Intersection singleHit = new Intersection();
  private final Intersection[] inHits = new Intersection[MAX_INTERVALS];
  private final Intersection[] outHits = new Intersection[MAX_INTERVALS];
  private final IntersectionInterval[] intervals = new IntersectionInterval[MAX_INTERVALS];
  private final List<IntersectionInterval> resultList =
      new ArrayList<IntersectionInterval>(MAX_INTERVALS);

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  /** A unit sphere. */
  public Quadric() {
    this(1.0, 1.0, 1.0, 1.0, 1.0);
  }

  /** A superquadric with the same radius on all three axes. */
  public Quadric(double radius, double exponent1, double exponent2) {
    this(radius, radius, radius, exponent1, exponent2);
  }

  public Quadric(
      double radiusX, double radiusY, double radiusZ, double exponent1, double exponent2) {
    this.radiusX = Math.max(MIN_RADIUS, radiusX);
    this.radiusY = Math.max(MIN_RADIUS, radiusY);
    this.radiusZ = Math.max(MIN_RADIUS, radiusZ);
    this.exponent1 = clampExponent(exponent1);
    this.exponent2 = clampExponent(exponent2);
    this.material = null;
    initCommon();
  }

  private static double clampExponent(double e) {
    return Math.max(MIN_EXPONENT, Math.min(MAX_EXPONENT, e));
  }

  private void initCommon() {
    this.transform = new Matrix4();
    this.inverseTransform = new Matrix4();
    this.inverseTransposeTransformForNormal = new Matrix4();
    for (int i = 0; i < MAX_INTERVALS; i++) {
      inHits[i] = new Intersection();
      outHits[i] = new Intersection();
      intervals[i] = new IntersectionInterval(0, 0, inHits[i], outHits[i]);
    }
    updateDerived();
  }

  private void updateDerived() {
    this.powerXZ = 2.0 / exponent2;
    this.powerY = 2.0 / exponent1;
    this.powerOuter = exponent2 / exponent1;
    this.cachedTriangles = null;
  }

  // =========================================================================
  // PARAMETERS
  // =========================================================================

  public double getRadiusX() {
    return this.radiusX;
  }

  public double getRadiusY() {
    return this.radiusY;
  }

  public double getRadiusZ() {
    return this.radiusZ;
  }

  public void setRadii(double radiusX, double radiusY, double radiusZ) {
    this.radiusX = Math.max(MIN_RADIUS, radiusX);
    this.radiusY = Math.max(MIN_RADIUS, radiusY);
    this.radiusZ = Math.max(MIN_RADIUS, radiusZ);
    updateDerived();
  }

  public double getExponent1() {
    return this.exponent1;
  }

  public double getExponent2() {
    return this.exponent2;
  }

  public void setExponents(double exponent1, double exponent2) {
    this.exponent1 = clampExponent(exponent1);
    this.exponent2 = clampExponent(exponent2);
    updateDerived();
  }

  /** True when both exponents are at most 1: the solid is convex. */
  private boolean isConvex() {
    return exponent1 <= 1.0 && exponent2 <= 1.0;
  }

  // =========================================================================
  // IMPLICIT FUNCTION - GC-FREE
  // =========================================================================

  /** Inside-outside function minus one: negative inside, zero on the surface, positive outside. */
  private double value(double x, double y, double z) {
    double ax = Math.abs(x) / radiusX;
    double ay = Math.abs(y) / radiusY;
    double az = Math.abs(z) / radiusZ;
    double s = Math.pow(ax, powerXZ) + Math.pow(az, powerXZ);
    return Math.pow(s, powerOuter) + Math.pow(ay, powerY) - 1.0;
  }

  /** Outward normal (gradient) in object space, written to tempLocalNormal. */
  private void gradient(double x, double y, double z) {
    double ax = Math.abs(x) / radiusX;
    double ay = Math.abs(y) / radiusY;
    double az = Math.abs(z) / radiusZ;
    double s = Math.pow(ax, powerXZ) + Math.pow(az, powerXZ);

    double gx = 0.0;
    double gz = 0.0;
    if (s > 1.0e-12) {
      double common = powerOuter * Math.pow(s, powerOuter - 1.0) * powerXZ;
      gx = common * Math.pow(ax, powerXZ - 1.0) / radiusX;
      gz = common * Math.pow(az, powerXZ - 1.0) / radiusZ;
    }
    double gy = powerY * Math.pow(ay, powerY - 1.0) / radiusY;

    gx = x < 0.0 ? -gx : gx;
    gy = y < 0.0 ? -gy : gy;
    gz = z < 0.0 ? -gz : gz;

    double len = Math.sqrt(gx * gx + gy * gy + gz * gz);
    if (len < 1.0e-30 || Double.isNaN(len) || Double.isInfinite(len)) {
      tempLocalNormal.set(0.0, y < 0.0 ? -1.0 : 1.0, 0.0);
    } else {
      tempLocalNormal.set(gx / len, gy / len, gz / len);
    }
  }

  // =========================================================================
  // RAY TESTS - GC-FREE
  // =========================================================================

  /** Clips the local ray with the bounding box. Result in boxNear and boxFar. */
  private boolean boxClip(Point3 o, Vector3 d) {
    double tMin = Double.NEGATIVE_INFINITY;
    double tMax = Double.POSITIVE_INFINITY;
    for (int axis = 0; axis < 3; axis++) {
      double oo;
      double dd;
      double h;
      if (axis == 0) {
        oo = o.x;
        dd = d.x;
        h = radiusX + BOX_MARGIN;
      } else if (axis == 1) {
        oo = o.y;
        dd = d.y;
        h = radiusY + BOX_MARGIN;
      } else {
        oo = o.z;
        dd = d.z;
        h = radiusZ + BOX_MARGIN;
      }
      if (Math.abs(dd) < 1.0e-12) {
        if (oo < -h || oo > h) {
          return false;
        }
      } else {
        double t1 = (-h - oo) / dd;
        double t2 = (h - oo) / dd;
        if (t1 > t2) {
          double tmp = t1;
          t1 = t2;
          t2 = tmp;
        }
        if (t1 > tMin) {
          tMin = t1;
        }
        if (t2 < tMax) {
          tMax = t2;
        }
        if (tMin > tMax) {
          return false;
        }
      }
    }
    this.boxNear = tMin;
    this.boxFar = tMax;
    return true;
  }

  private double valueAt(Point3 o, Vector3 d, double t) {
    return value(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t);
  }

  /**
   * Scans [tStart, tEnd] for sign changes of the function and stores the crossings (refined by
   * bisection) in crossT and crossEnter. When includeStart is true and the scan starts inside the
   * solid, the start is stored as an entry. Returns the number of crossings.
   */
  private int findCrossings(Point3 o, Vector3 d, double tStart, double tEnd, boolean includeStart) {
    int count = 0;
    int steps = isConvex() ? STEPS_CONVEX : STEPS_GENERAL;
    double prevT = tStart;
    double prevV = valueAt(o, d, prevT);
    if (prevV < 0.0 && includeStart) {
      crossT[count] = prevT;
      crossEnter[count] = true;
      count++;
    }
    double dt = (tEnd - tStart) / steps;
    for (int i = 1; i <= steps && count < MAX_CROSSINGS; i++) {
      double t = (i == steps) ? tEnd : tStart + dt * i;
      double v = valueAt(o, d, t);
      if ((prevV < 0.0) != (v < 0.0)) {
        count = addCrossing(o, d, prevT, t, prevV < 0.0, count);
      } else if (prevV > 0.0 && v > 0.0 && Math.min(prevV, v) < GRAZE_VALUE) {
        // Both ends are outside but close to the surface: a thin chord (grazing ray) may hide
        // between the samples. Probe the interval more finely.
        double sub = (t - prevT) / GRAZE_SUBSTEPS;
        double subPrevT = prevT;
        double subPrevV = prevV;
        for (int k = 1; k <= GRAZE_SUBSTEPS && count < MAX_CROSSINGS; k++) {
          double st = (k == GRAZE_SUBSTEPS) ? t : prevT + sub * k;
          double sv = (k == GRAZE_SUBSTEPS) ? v : valueAt(o, d, st);
          if ((subPrevV < 0.0) != (sv < 0.0)) {
            count = addCrossing(o, d, subPrevT, st, subPrevV < 0.0, count);
          }
          subPrevT = st;
          subPrevV = sv;
        }
      }
      prevT = t;
      prevV = v;
    }
    return count;
  }

  /** Refines one sign change inside [lo, hi] by bisection and stores it. Returns the new count. */
  private int addCrossing(Point3 o, Vector3 d, double lo, double hi, boolean loInside, int count) {
    for (int b = 0; b < BISECTIONS; b++) {
      double mid = 0.5 * (lo + hi);
      boolean midInside = valueAt(o, d, mid) < 0.0;
      if (midInside == loInside) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    crossT[count] = 0.5 * (lo + hi);
    crossEnter[count] = !loInside;
    return count + 1;
  }

  /** Fills a hit from a local crossing parameter. */
  private void fillHit(Ray ray, Point3 o, Vector3 d, double t, Intersection hit) {
    ray.pointAtParameter(t, tempWorldPoint);
    gradient(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t);
    if (inverseTransposeTransformForNormal != null) {
      inverseTransposeTransformForNormal.transformVector(tempLocalNormal, tempWorldNormal);
      tempWorldNormal.normalize();
    } else {
      tempWorldNormal.set(tempLocalNormal);
    }
    hit.set(tempWorldPoint, tempWorldNormal, t, this);
  }

  @Override
  public boolean intersect(Ray ray, Intersection hit) {
    if (inverseTransform == null) {
      return false;
    }
    inverseTransform.transformPoint(ray.getOrigin(), tempOrigin);
    inverseTransform.transformDirection(ray.getDirection(), tempDirLocal);
    if (!boxClip(tempOrigin, tempDirLocal) || boxFar < MIN_HIT_T) {
      return false;
    }
    double tStart = Math.max(boxNear, 0.0);
    boolean includeStart = boxNear > MIN_HIT_T;
    int count = findCrossings(tempOrigin, tempDirLocal, tStart, boxFar, includeStart);
    boolean originInside = boxNear <= 0.0 && valueAt(tempOrigin, tempDirLocal, 0.0) < 0.0;
    for (int i = 0; i < count; i++) {
      // A ray that starts outside must meet an entry first; a lone exit is a sampling artifact.
      if (i == 0 && !crossEnter[0] && !originInside) {
        continue;
      }
      if (crossT[i] > MIN_HIT_T) {
        fillHit(ray, tempOrigin, tempDirLocal, crossT[i], hit);
        return true;
      }
    }
    return false;
  }

  @Override
  public List<IntersectionInterval> intersectAll(Ray ray) {
    if (inverseTransform == null) {
      return EMPTY_INTERVAL_LIST;
    }
    inverseTransform.transformPoint(ray.getOrigin(), tempOrigin);
    inverseTransform.transformDirection(ray.getDirection(), tempDirLocal);
    if (!boxClip(tempOrigin, tempDirLocal) || boxFar < Ray.EPSILON) {
      return EMPTY_INTERVAL_LIST;
    }
    int count = findCrossings(tempOrigin, tempDirLocal, boxNear, boxFar, true);

    resultList.clear();
    int used = 0;
    int i = 0;
    while (i < count && used < MAX_INTERVALS) {
      if (!crossEnter[i]) {
        i++;
        continue;
      }
      double tIn = crossT[i];
      double tOut;
      if (i + 1 < count && !crossEnter[i + 1]) {
        tOut = crossT[i + 1];
        i += 2;
      } else {
        // The solid reaches the end of the scan
        tOut = boxFar;
        i++;
      }
      if (tOut < Ray.EPSILON) {
        continue;
      }
      fillHit(ray, tempOrigin, tempDirLocal, tIn, inHits[used]);
      fillHit(ray, tempOrigin, tempDirLocal, tOut, outHits[used]);
      intervals[used].set(tIn, tOut, inHits[used], outHits[used]);
      resultList.add(intervals[used]);
      used++;
    }
    return resultList.isEmpty() ? EMPTY_INTERVAL_LIST : resultList;
  }

  @Override
  public Vector3 getNormalAt(Point3 worldPoint) {
    if (inverseTransform == null) {
      return FALLBACK_NORMAL;
    }
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);
    gradient(tempLocalPoint.x, tempLocalPoint.y, tempLocalPoint.z);
    if (inverseTransposeTransformForNormal != null) {
      inverseTransposeTransformForNormal.transformVector(tempLocalNormal, tempWorldNormal);
      tempWorldNormal.normalize();
    } else {
      tempWorldNormal.set(tempLocalNormal);
    }
    return tempWorldNormal;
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
    return ("Quadric: " + getTransform().toString());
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

  /** Signed power: sign(v) * |v|^m. */
  private static double signedPow(double v, double m) {
    double a = Math.pow(Math.abs(v), m);
    return v < 0.0 ? -a : a;
  }

  /** Point of the parametric surface at latitude eta and longitude omega. */
  private Point3 surfacePoint(double eta, double omega) {
    double ce = signedPow(Math.cos(eta), exponent1);
    double se = signedPow(Math.sin(eta), exponent1);
    double co = signedPow(Math.cos(omega), exponent2);
    double so = signedPow(Math.sin(omega), exponent2);
    return new Point3(radiusX * ce * co, radiusY * se, radiusZ * ce * so);
  }

  /** Builds a latitude/longitude grid of the surface and splits it into triangles. */
  @Override
  public List<Triangle> generateMesh() {
    if (cachedTriangles != null) {
      return cachedTriangles;
    }
    final int latSteps = 40;
    final int lonSteps = 64;
    Point3[][] grid = new Point3[latSteps + 1][lonSteps + 1];
    for (int i = 0; i <= latSteps; i++) {
      double eta = -Math.PI / 2.0 + Math.PI * i / latSteps;
      for (int j = 0; j <= lonSteps; j++) {
        double omega = -Math.PI + 2.0 * Math.PI * j / lonSteps;
        grid[i][j] = surfacePoint(eta, omega);
      }
    }

    List<Triangle> triangles = new ArrayList<Triangle>();
    for (int i = 0; i < latSteps; i++) {
      for (int j = 0; j < lonSteps; j++) {
        Point3 p00 = grid[i][j];
        Point3 p10 = grid[i + 1][j];
        Point3 p01 = grid[i][j + 1];
        Point3 p11 = grid[i + 1][j + 1];
        addOriented(triangles, p00, p10, p11);
        addOriented(triangles, p00, p11, p01);
      }
    }
    cachedTriangles = triangles;
    return triangles;
  }

  /** Adds a triangle wound so that its normal points away from the center. Skips slivers. */
  private static void addOriented(List<Triangle> out, Point3 a, Point3 b, Point3 c) {
    double ux = b.x - a.x;
    double uy = b.y - a.y;
    double uz = b.z - a.z;
    double vx = c.x - a.x;
    double vy = c.y - a.y;
    double vz = c.z - a.z;
    double nx = uy * vz - uz * vy;
    double ny = uz * vx - ux * vz;
    double nz = ux * vy - uy * vx;
    if (nx * nx + ny * ny + nz * nz < 1.0e-18) {
      return;
    }
    double cx = (a.x + b.x + c.x) / 3.0;
    double cy = (a.y + b.y + c.y) / 3.0;
    double cz = (a.z + b.z + c.z) / 3.0;
    if (nx * cx + ny * cy + nz * cz >= 0.0) {
      out.add(new Triangle(a, b, c));
    } else {
      out.add(new Triangle(a, c, b));
    }
  }

  @Override
  public List<Triangle> getTriangles() {
    return cachedTriangles;
  }

  @Override
  public String toObjString() {
    StringBuilder sb = new StringBuilder();
    sb.append("# Murat Ray Tracer Mesh File\n");
    sb.append("# Shape: Quadric\n");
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
    sb.append("Quadric " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    sb.append("    radiusX = " + radiusX + ";\n");
    sb.append("    radiusY = " + radiusY + ";\n");
    sb.append("    radiusZ = " + radiusZ + ";\n");
    sb.append("    exponent1 = " + exponent1 + ";\n");
    sb.append("    exponent2 = " + exponent2 + ";\n");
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
