package net.murat.shape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.murat.material.Material;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Tube - a round pipe that follows a path, with a radius that can change along the way. It gives cup
 * and teapot handles, spouts, ropes, snakes and rings.
 *
 * <p>points holds the path as x, y, z triples. radii holds one or more radius values spread evenly
 * along the path, so "0.2, 0.1" tapers and "0.1, 0.3, 0.1" bulges in the middle. With smooth = true
 * the path is rounded with a Catmull-Rom curve. The ends are round. Repeat the first point at the end
 * to close a ring.
 *
 * <p>The solid is the union of tapered capsules, intersected by sphere tracing in object space, so
 * refraction and CSG work. Garbage free during rendering.
 */
public class Tube implements EMShape {

  // =========================================================================
  // CONSTANTS
  // =========================================================================

  private static final List<IntersectionInterval> EMPTY_INTERVAL_LIST =
      java.util.Collections.emptyList();
  private static final Vector3 FALLBACK_NORMAL = new Vector3(0, 1, 0);

  private static final int MAX_STEPS = 700;
  private static final int BISECTIONS = 10;
  private static final int MAX_INTERVALS = 16;
  private static final double MIN_STEP = 2.0e-4;
  private static final double MIN_HIT_T = 1.0e-4;
  private static final double STEP_SAFETY = 0.85;

  // =========================================================================
  // PROPERTIES
  // =========================================================================

  private double[] points;
  private double[] radii;
  private boolean smooth = true;

  // Path samples: position and radius. Segment i joins sample i and sample i + 1
  private double[] px;
  private double[] py;
  private double[] pz;
  private double[] pr;
  private int pn;

  // Bounding sphere of every segment, used to skip far segments quickly
  private double[] segX;
  private double[] segY;
  private double[] segZ;
  private double[] segBound;
  private double stepSafety = STEP_SAFETY;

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

  private String name = "tube";

  private List<Triangle> cachedTriangles;

  // Bounding sphere in object space
  private double boundCenterX;
  private double boundCenterY;
  private double boundCenterZ;
  private double boundRadius;

  // =========================================================================
  // GC-FREE SCRATCH POOL
  // =========================================================================

  private final Point3 tempLocalPoint = new Point3();
  private final Point3 tempWorldPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempWorldNormal = new Vector3();
  private final Point3 tempOrigin = new Point3();
  private final Vector3 tempDirLocal = new Vector3();

  private double clipA;
  private double clipB;

  private final double[] crossT = new double[2 * MAX_INTERVALS];
  private final boolean[] crossEnter = new boolean[2 * MAX_INTERVALS];
  private final Intersection[] inHits = new Intersection[MAX_INTERVALS];
  private final Intersection[] outHits = new Intersection[MAX_INTERVALS];
  private final IntersectionInterval[] intervals = new IntersectionInterval[MAX_INTERVALS];
  private final List<IntersectionInterval> resultList =
      new ArrayList<IntersectionInterval>(MAX_INTERVALS);

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  /** Default shape: a cup handle. */
  public Tube() {
    this(
        new double[] {0.0, 0.5, 0.0, 0.55, 0.45, 0.0, 0.65, 0.0, 0.0, 0.45, -0.4, 0.0, 0.0, -0.45, 0.0},
        new double[] {0.1},
        true);
  }

  public Tube(double[] points, double[] radii) {
    this(points, radii, true);
  }

  public Tube(double[] points, double[] radii, boolean smooth) {
    this.points = copyPoints(points);
    this.radii = copyRadii(radii);
    this.smooth = smooth;
    this.material = null;
    initCommon();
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
    rebuild();
  }

  // =========================================================================
  // PATH
  // =========================================================================

  private static double[] copyPoints(double[] source) {
    if (source == null || source.length < 6) {
      return new double[] {0.0, 0.0, 0.0, 0.0, 1.0, 0.0};
    }
    int len = source.length - (source.length % 3);
    double[] copy = new double[len];
    System.arraycopy(source, 0, copy, 0, len);
    return copy;
  }

  private static double[] copyRadii(double[] source) {
    if (source == null || source.length == 0) {
      return new double[] {0.1};
    }
    double[] copy = new double[source.length];
    for (int i = 0; i < source.length; i++) {
      copy[i] = Math.max(0.001, Math.abs(source[i]));
    }
    return copy;
  }

  public double[] getPoints() {
    return copyPoints(points);
  }

  public void setPoints(double[] points) {
    this.points = copyPoints(points);
    rebuild();
  }

  public double[] getRadii() {
    return copyRadii(radii);
  }

  public void setRadii(double[] radii) {
    this.radii = copyRadii(radii);
    rebuild();
  }

  public boolean isSmooth() {
    return this.smooth;
  }

  public void setSmooth(boolean smooth) {
    this.smooth = smooth;
    rebuild();
  }

  /** Builds the path samples, the segment bounds and the bounding sphere. */
  private void rebuild() {
    int pc = points.length / 3;
    int sub = (smooth && pc >= 3) ? 20 : 1;
    pn = (pc - 1) * sub + 1;
    px = new double[pn];
    py = new double[pn];
    pz = new double[pn];
    pr = new double[pn];
    boolean closed =
        pc > 3
            && Math.abs(points[0] - points[(pc - 1) * 3]) < 1.0e-9
            && Math.abs(points[1] - points[(pc - 1) * 3 + 1]) < 1.0e-9
            && Math.abs(points[2] - points[(pc - 1) * 3 + 2]) < 1.0e-9;

    for (int k = 0; k < pn; k++) {
      int i = Math.min(pc - 2, k / sub);
      double t = (k - i * sub) / (double) sub;
      int i0 = i > 0 ? i - 1 : (closed ? pc - 2 : 0);
      int i3 = i + 2 < pc ? i + 2 : (closed ? 1 : pc - 1);
      px[k] = sample(i0, i, i3, 0, t);
      py[k] = sample(i0, i, i3, 1, t);
      pz[k] = sample(i0, i, i3, 2, t);

      double u = (k / (double) (pn - 1)) * (radii.length - 1);
      int r0 = (int) u;
      int r1 = Math.min(radii.length - 1, r0 + 1);
      pr[k] = radii[r0] + (radii[r1] - radii[r0]) * (u - r0);
    }

    int sn = pn - 1;
    segX = new double[sn];
    segY = new double[sn];
    segZ = new double[sn];
    segBound = new double[sn];
    double maxSlope = 0.0;
    for (int i = 0; i < sn; i++) {
      segX[i] = 0.5 * (px[i] + px[i + 1]);
      segY[i] = 0.5 * (py[i] + py[i + 1]);
      segZ[i] = 0.5 * (pz[i] + pz[i + 1]);
      double dx = px[i + 1] - px[i];
      double dy = py[i + 1] - py[i];
      double dz = pz[i + 1] - pz[i];
      double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
      segBound[i] = 0.5 * len + Math.max(pr[i], pr[i + 1]);
      if (len > 1.0e-9) {
        maxSlope = Math.max(maxSlope, Math.abs(pr[i + 1] - pr[i]) / len);
      }
    }
    // Tapered parts change the distance faster, so the march takes shorter steps there
    stepSafety = STEP_SAFETY / Math.sqrt(1.0 + maxSlope * maxSlope);

    double minX = Double.POSITIVE_INFINITY;
    double minY = Double.POSITIVE_INFINITY;
    double minZ = Double.POSITIVE_INFINITY;
    double maxX = Double.NEGATIVE_INFINITY;
    double maxY = Double.NEGATIVE_INFINITY;
    double maxZ = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < pn; i++) {
      minX = Math.min(minX, px[i] - pr[i]);
      minY = Math.min(minY, py[i] - pr[i]);
      minZ = Math.min(minZ, pz[i] - pr[i]);
      maxX = Math.max(maxX, px[i] + pr[i]);
      maxY = Math.max(maxY, py[i] + pr[i]);
      maxZ = Math.max(maxZ, pz[i] + pr[i]);
    }
    boundCenterX = 0.5 * (minX + maxX);
    boundCenterY = 0.5 * (minY + maxY);
    boundCenterZ = 0.5 * (minZ + maxZ);
    double hx = 0.5 * (maxX - minX);
    double hy = 0.5 * (maxY - minY);
    double hz = 0.5 * (maxZ - minZ);
    boundRadius = Math.sqrt(hx * hx + hy * hy + hz * hz) + 0.01;
    cachedTriangles = null;
  }

  private double sample(int i0, int i, int i3, int axis, double t) {
    double p1 = points[i * 3 + axis];
    double p2 = points[i * 3 + 3 + axis];
    if (!smooth) {
      return p1 + (p2 - p1) * t;
    }
    double t2 = t * t;
    return catmull(points[i0 * 3 + axis], p1, p2, points[i3 * 3 + axis], t, t2, t2 * t);
  }

  private static double catmull(
      double p0, double p1, double p2, double p3, double t, double t2, double t3) {
    return 0.5
        * ((2.0 * p1)
            + (-p0 + p2) * t
            + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
            + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
  }

  /** Signed distance to the solid: negative inside. */
  private double sdf(double x, double y, double z) {
    double best = Double.POSITIVE_INFINITY;
    for (int i = 0; i < pn - 1; i++) {
      double cx = x - segX[i];
      double cy = y - segY[i];
      double cz = z - segZ[i];
      double limit = best + segBound[i];
      if (limit <= 0.0 || cx * cx + cy * cy + cz * cz >= limit * limit) {
        continue;
      }
      double ex = px[i + 1] - px[i];
      double ey = py[i + 1] - py[i];
      double ez = pz[i + 1] - pz[i];
      double ax = x - px[i];
      double ay = y - py[i];
      double az = z - pz[i];
      double len2 = ex * ex + ey * ey + ez * ez;
      double h = len2 > 0.0 ? (ax * ex + ay * ey + az * ez) / len2 : 0.0;
      h = h < 0.0 ? 0.0 : (h > 1.0 ? 1.0 : h);
      double dx = ax - ex * h;
      double dy = ay - ey * h;
      double dz = az - ez * h;
      double d = Math.sqrt(dx * dx + dy * dy + dz * dz) - (pr[i] + (pr[i + 1] - pr[i]) * h);
      if (d < best) {
        best = d;
      }
    }
    return best;
  }

  // =========================================================================
  // SPHERE TRACING - GC-FREE
  // =========================================================================

  /** Clips the local ray against the bounding sphere, result in clipA / clipB. */
  private boolean clipToBound(Point3 o, Vector3 d) {
    double ox = o.x - boundCenterX;
    double oy = o.y - boundCenterY;
    double oz = o.z - boundCenterZ;
    double a = d.x * d.x + d.y * d.y + d.z * d.z;
    if (a < 1.0e-18) {
      return false;
    }
    double b = ox * d.x + oy * d.y + oz * d.z;
    double c = ox * ox + oy * oy + oz * oz - boundRadius * boundRadius;
    double disc = b * b - a * c;
    if (disc < 0.0) {
      return false;
    }
    double sq = Math.sqrt(disc);
    clipA = Math.max(0.0, (-b - sq) / a);
    clipB = (-b + sq) / a;
    return clipB > clipA;
  }

  /**
   * Finds surface crossings along the local ray between tStart and tEnd. Crossings before minT are
   * ignored. Returns the number of crossings stored in crossT / crossEnter.
   */
  private int march(Point3 o, Vector3 d, double tStart, double tEnd, int maxCross, double minT) {
    double len = Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
    double invLen = 1.0 / len;
    double minStep = MIN_STEP * invLen;

    double t = tStart;
    double s = sdf(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t);
    boolean inside = s < 0.0;
    int n = 0;

    for (int i = 0; i < MAX_STEPS && t < tEnd; i++) {
      double step = Math.abs(s) * invLen * stepSafety;
      if (step < minStep) {
        step = minStep;
      }
      double tn = t + step;
      if (tn > tEnd) {
        tn = tEnd;
      }
      double sn = sdf(o.x + d.x * tn, o.y + d.y * tn, o.z + d.z * tn);
      boolean insideNext = sn < 0.0;

      if (insideNext != inside) {
        double lo = t;
        double hi = tn;
        for (int k = 0; k < BISECTIONS; k++) {
          double mid = 0.5 * (lo + hi);
          double sm = sdf(o.x + d.x * mid, o.y + d.y * mid, o.z + d.z * mid);
          if ((sm < 0.0) == inside) {
            lo = mid;
          } else {
            hi = mid;
          }
        }
        double tc = 0.5 * (lo + hi);
        if (tc >= minT) {
          crossT[n] = tc;
          crossEnter[n] = insideNext;
          n++;
          if (n >= maxCross) {
            return n;
          }
        }
        inside = insideNext;
      }
      t = tn;
      s = sn;
    }
    return n;
  }

  private boolean prepareRay(Ray ray) {
    if (inverseTransform == null) {
      return false;
    }
    inverseTransform.transformPoint(ray.getOrigin(), tempOrigin);
    inverseTransform.transformDirection(ray.getDirection(), tempDirLocal);
    return clipToBound(tempOrigin, tempDirLocal);
  }

  @Override
  public boolean intersect(Ray ray, Intersection hit) {
    if (!prepareRay(ray)) {
      return false;
    }
    int n = march(tempOrigin, tempDirLocal, clipA, clipB, 1, MIN_HIT_T);
    if (n == 0) {
      return false;
    }
    double t = crossT[0];
    ray.pointAtParameter(t, tempWorldPoint);
    hit.set(tempWorldPoint, getNormalAt(tempWorldPoint), t, this);
    return true;
  }

  @Override
  public List<IntersectionInterval> intersectAll(Ray ray) {
    if (!prepareRay(ray)) {
      return EMPTY_INTERVAL_LIST;
    }
    int n = march(tempOrigin, tempDirLocal, clipA, clipB, 2 * MAX_INTERVALS, 0.0);
    resultList.clear();
    int k = 0;
    for (int i = 0; i + 1 < n && k < MAX_INTERVALS; i++) {
      if (crossEnter[i] && !crossEnter[i + 1]) {
        double tIn = crossT[i];
        double tOut = crossT[i + 1];
        ray.pointAtParameter(tIn, tempWorldPoint);
        inHits[k].set(tempWorldPoint, getNormalAt(tempWorldPoint), tIn, this);
        ray.pointAtParameter(tOut, tempWorldPoint);
        outHits[k].set(tempWorldPoint, getNormalAt(tempWorldPoint), tOut, this);
        intervals[k].set(tIn, tOut, inHits[k], outHits[k]);
        resultList.add(intervals[k]);
        k++;
        i++;
      }
    }
    return resultList.isEmpty() ? EMPTY_INTERVAL_LIST : resultList;
  }

  /** Surface normal from the gradient of the distance field, in world space. */
  @Override
  public Vector3 getNormalAt(Point3 worldPoint) {
    if (inverseTransform == null) {
      return FALLBACK_NORMAL;
    }
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);
    final double h = 0.0002;
    double x = tempLocalPoint.x;
    double y = tempLocalPoint.y;
    double z = tempLocalPoint.z;
    tempLocalNormal.set(
        sdf(x + h, y, z) - sdf(x - h, y, z),
        sdf(x, y + h, z) - sdf(x, y - h, z),
        sdf(x, y, z + h) - sdf(x, y, z - h));
    tempLocalNormal.normalize();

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
    this.inverseTransposeTransformForNormal = this.inverseTransform.inverseTransposeForNormal();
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
    return ("Tube: " + getTransform().toString());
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

  @Override
  public List<Triangle> generateMesh() {
    if (cachedTriangles != null) {
      return cachedTriangles;
    }
    List<Triangle> triangles = new ArrayList<Triangle>();
    final int segments = 16;
    Point3[] previous = null;
    double nx = 1.0;
    double ny = 0.0;
    double nz = 0.0;
    for (int i = 0; i < pn; i++) {
      int a = Math.max(0, i - 1);
      int b = Math.min(pn - 1, i + 1);
      double tx = px[b] - px[a];
      double ty = py[b] - py[a];
      double tz = pz[b] - pz[a];
      double tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
      if (tl < 1.0e-9) {
        tx = 0.0;
        ty = 1.0;
        tz = 0.0;
        tl = 1.0;
      }
      tx /= tl;
      ty /= tl;
      tz /= tl;
      // Carry the previous side vector along the path so the rings do not twist
      double dot = nx * tx + ny * ty + nz * tz;
      nx -= dot * tx;
      ny -= dot * ty;
      nz -= dot * tz;
      double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
      if (nl < 1.0e-6) {
        nx = -ty;
        ny = tx;
        nz = 0.0;
        nl = Math.sqrt(nx * nx + ny * ny);
        if (nl < 1.0e-6) {
          nx = 1.0;
          ny = 0.0;
          nl = 1.0;
        }
      }
      nx /= nl;
      ny /= nl;
      nz /= nl;
      double bx = ty * nz - tz * ny;
      double by = tz * nx - tx * nz;
      double bz = tx * ny - ty * nx;

      Point3[] ring = new Point3[segments];
      for (int s = 0; s < segments; s++) {
        double angle = 2.0 * Math.PI * s / segments;
        double c = Math.cos(angle) * pr[i];
        double d = Math.sin(angle) * pr[i];
        ring[s] =
            new Point3(
                px[i] + nx * c + bx * d, py[i] + ny * c + by * d, pz[i] + nz * c + bz * d);
      }
      if (previous != null) {
        for (int s = 0; s < segments; s++) {
          int n = (s + 1) % segments;
          triangles.add(new Triangle(previous[s], previous[n], ring[s]));
          triangles.add(new Triangle(previous[n], ring[n], ring[s]));
        }
      }
      if (i == 0 || i == pn - 1) {
        Point3 center = new Point3(px[i], py[i], pz[i]);
        for (int s = 0; s < segments; s++) {
          int n = (s + 1) % segments;
          if (i == 0) {
            triangles.add(new Triangle(center, ring[n], ring[s]));
          } else {
            triangles.add(new Triangle(center, ring[s], ring[n]));
          }
        }
      }
      previous = ring;
    }
    cachedTriangles = triangles;
    return triangles;
  }

  @Override
  public List<Triangle> getTriangles() {
    return cachedTriangles;
  }

  @Override
  public String toObjString() {
    StringBuilder sb = new StringBuilder();
    sb.append("# Murat Ray Tracer Mesh File\n");
    sb.append("# Shape: Tube\n");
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

  private static void appendArray(StringBuilder sb, String key, double[] values) {
    sb.append("    " + key + " = [");
    for (int i = 0; i < values.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(values[i]);
    }
    sb.append("];\n");
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("Tube " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    appendArray(sb, "points", points);
    appendArray(sb, "radii", radii);
    sb.append("    smooth = " + smooth + ";\n");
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
