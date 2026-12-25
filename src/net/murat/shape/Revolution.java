package net.murat.shape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.murat.material.Material;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Revolution - a solid of revolution (lathe shape). A 2D profile of (radius, y) pairs is turned
 * around the Y axis, so a single class gives tea glasses, plates, vases, jugs, minarets, chess
 * pieces and spinning tops.
 *
 * <p>The profile is a path: it starts on the axis or gets joined to it, and it is closed along the
 * axis automatically. A hollow object is described by going up the outside and back down the
 * inside, for example a tea glass: 0,0, 0.45,0, 0.30,0.55, 0.50,1.2, 0.46,1.2, 0.27,0.57, 0,0.08.
 * With smooth = true the corners of the path are rounded with a Catmull-Rom curve.
 *
 * <p>Intersection is found by sphere tracing in object space with sign change detection and
 * bisection refinement, so rays that start inside the solid (refraction) and CSG intervals work.
 * All t values stay in the parametrization of the incoming ray, which keeps scaled transforms
 * valid for CSG. Garbage free during rendering.
 */
public class Revolution implements EMShape {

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

  private double[] profile;
  private boolean smooth = false;

  // Expanded polygon in (radius, y), edges lying on the axis are not surfaces
  private double[] vr;
  private double[] vy;
  private boolean[] skipEdge;
  private int vn;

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

  private String name = "revolution";

  private List<Triangle> cachedTriangles;

  // Bounding sphere in object space
  private double boundCenterY;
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

  /** Default shape: a tea glass. */
  public Revolution() {
    this(
        new double[] {
          0.0, 0.0, 0.45, 0.0, 0.30, 0.55, 0.50, 1.20, 0.46, 1.20, 0.27, 0.57, 0.0, 0.08
        },
        false);
  }

  public Revolution(double[] profile) {
    this(profile, false);
  }

  public Revolution(double[] profile, boolean smooth) {
    this.profile = copyProfile(profile);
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
  // PROFILE
  // =========================================================================

  private static double[] copyProfile(double[] source) {
    if (source == null || source.length < 4) {
      return new double[] {0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0};
    }
    int len = source.length - (source.length % 2);
    double[] copy = new double[len];
    System.arraycopy(source, 0, copy, 0, len);
    return copy;
  }

  public double[] getProfile() {
    double[] copy = new double[profile.length];
    System.arraycopy(profile, 0, copy, 0, profile.length);
    return copy;
  }

  public void setProfile(double[] profile) {
    this.profile = copyProfile(profile);
    rebuild();
  }

  public boolean isSmooth() {
    return this.smooth;
  }

  public void setSmooth(boolean smooth) {
    this.smooth = smooth;
    rebuild();
  }

  /** Builds the polygon, the edge flags and the bounding sphere. */
  private void rebuild() {
    final int sub = 16;
    int pc = profile.length / 2;
    int cap = smooth ? pc * sub + 4 : pc + 2;
    double[] tr = new double[cap];
    double[] ty = new double[cap];
    int n = 0;

    if (smooth && pc >= 3) {
      for (int i = 0; i < pc - 1; i++) {
        int i0 = Math.max(0, i - 1);
        int i3 = Math.min(pc - 1, i + 2);
        for (int s = 0; s < sub; s++) {
          double t = s / (double) sub;
          double t2 = t * t;
          double t3 = t2 * t;
          tr[n] = Math.abs(catmull(profile[i0 * 2], profile[i * 2], profile[i * 2 + 2],
              profile[i3 * 2], t, t2, t3));
          ty[n] = catmull(profile[i0 * 2 + 1], profile[i * 2 + 1], profile[i * 2 + 3],
              profile[i3 * 2 + 1], t, t2, t3);
          n++;
        }
      }
      tr[n] = Math.abs(profile[(pc - 1) * 2]);
      ty[n] = profile[(pc - 1) * 2 + 1];
      n++;
    } else {
      for (int i = 0; i < pc; i++) {
        tr[n] = Math.abs(profile[i * 2]);
        ty[n] = profile[i * 2 + 1];
        n++;
      }
    }

    // Join both ends to the axis
    boolean addFirst = tr[0] > 1.0e-9;
    boolean addLast = tr[n - 1] > 1.0e-9;
    vn = n + (addFirst ? 1 : 0) + (addLast ? 1 : 0);
    vr = new double[vn];
    vy = new double[vn];
    int k = 0;
    if (addFirst) {
      vr[k] = 0.0;
      vy[k] = ty[0];
      k++;
    }
    for (int i = 0; i < n; i++) {
      vr[k] = tr[i];
      vy[k] = ty[i];
      k++;
    }
    if (addLast) {
      vr[k] = 0.0;
      vy[k] = ty[n - 1];
    }

    skipEdge = new boolean[vn];
    double maxR = 0.0;
    double minY = Double.POSITIVE_INFINITY;
    double maxY = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < vn; i++) {
      maxR = Math.max(maxR, vr[i]);
      minY = Math.min(minY, vy[i]);
      maxY = Math.max(maxY, vy[i]);
      int j = (i + 1) % vn;
      skipEdge[i] = vr[i] <= 1.0e-9 && vr[j] <= 1.0e-9;
    }
    boundCenterY = 0.5 * (minY + maxY);
    double halfH = 0.5 * (maxY - minY);
    boundRadius = Math.sqrt(maxR * maxR + halfH * halfH) + 0.01;
    cachedTriangles = null;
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
    double rho = Math.sqrt(x * x + z * z);
    double best = Double.POSITIVE_INFINITY;
    boolean inside = false;
    for (int i = 0; i < vn - 1; i++) {
      if (skipEdge[i]) {
        continue;
      }
      double ax = vr[i];
      double ay = vy[i];
      double bx = vr[i + 1];
      double by = vy[i + 1];

      if ((ay > y) != (by > y)) {
        double xc = ax + (y - ay) * (bx - ax) / (by - ay);
        if (xc > rho) {
          inside = !inside;
        }
      }

      double ex = bx - ax;
      double ey = by - ay;
      double px = rho - ax;
      double py = y - ay;
      double len2 = ex * ex + ey * ey;
      double h = len2 > 0.0 ? (px * ex + py * ey) / len2 : 0.0;
      h = h < 0.0 ? 0.0 : (h > 1.0 ? 1.0 : h);
      double dx = px - ex * h;
      double dy = py - ey * h;
      double d2 = dx * dx + dy * dy;
      if (d2 < best) {
        best = d2;
      }
    }
    double d = Math.sqrt(best);
    return inside ? -d : d;
  }

  // =========================================================================
  // SPHERE TRACING - GC-FREE
  // =========================================================================

  /** Clips the local ray against the bounding sphere, result in clipA / clipB. */
  private boolean clipToBound(Point3 o, Vector3 d) {
    double ox = o.x;
    double oy = o.y - boundCenterY;
    double oz = o.z;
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
      double step = Math.abs(s) * invLen * STEP_SAFETY;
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
    return ("Revolution: " + getTransform().toString());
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
    final int segments = 48;
    for (int i = 0; i < vn - 1; i++) {
      if (skipEdge[i]) {
        continue;
      }
      for (int s = 0; s < segments; s++) {
        double a0 = 2.0 * Math.PI * s / segments;
        double a1 = 2.0 * Math.PI * (s + 1) / segments;
        Point3 p00 = new Point3(vr[i] * Math.cos(a0), vy[i], vr[i] * Math.sin(a0));
        Point3 p01 = new Point3(vr[i] * Math.cos(a1), vy[i], vr[i] * Math.sin(a1));
        Point3 p10 = new Point3(vr[i + 1] * Math.cos(a0), vy[i + 1], vr[i + 1] * Math.sin(a0));
        Point3 p11 = new Point3(vr[i + 1] * Math.cos(a1), vy[i + 1], vr[i + 1] * Math.sin(a1));
        if (vr[i] > 1.0e-9) {
          triangles.add(new Triangle(p00, p10, p01));
        }
        if (vr[i + 1] > 1.0e-9) {
          triangles.add(new Triangle(p01, p10, p11));
        }
      }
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
    sb.append("# Shape: Revolution\n");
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
    sb.append("Revolution " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    sb.append("    profile = [");
    for (int i = 0; i < profile.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(profile[i]);
    }
    sb.append("];\n");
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
