package net.murat.shape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.murat.material.Material;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * Gyroid - a sphere or cube filled with a gyroid: a smooth, endlessly winding sheet that splits
 * space into two interlocking labyrinths. It is the structure of butterfly wings, foam and modern
 * lightweight 3D prints. The sheet is solid, so glass, metal and ebru materials all work, and the
 * shape can be used in CSG.
 *
 * <p>radius is the half size of the bounding sphere or cube, cells is the number of repeats across
 * the diameter, thickness is the half thickness of the sheet (0.05 thin to 1.0 almost filled) and
 * boundShape selects 0 for a sphere or 1 for a cube.
 *
 * <p>Intersection is found by sphere tracing in object space with sign change detection and
 * bisection refinement, so rays that start inside the solid (refraction) and CSG intervals work.
 * All t values stay in the parametrization of the incoming ray, which keeps scaled transforms
 * valid for CSG. Garbage free during rendering.
 */
public class Gyroid implements EMShape {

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

  private double radius;
  private double cells;
  private double thickness;
  private int boundShape;
  private double freq;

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

  private String name = "gyroid";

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

  public Gyroid() {
    this(1.0, 2.0, 0.35, 0);
  }

  public Gyroid(double radius, double cells, double thickness) {
    this(radius, cells, thickness, 0);
  }

  public Gyroid(double radius, double cells, double thickness, int boundShape) {
    this.radius = Math.max(0.01, radius);
    this.cells = Math.max(0.25, cells);
    this.thickness = Math.max(0.01, thickness);
    this.boundShape = boundShape == 1 ? 1 : 0;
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
  // PARAMETERS
  // =========================================================================

  public double getRadius() {
    return this.radius;
  }

  public void setRadius(double radius) {
    this.radius = Math.max(0.01, radius);
    rebuild();
  }

  public double getCells() {
    return this.cells;
  }

  public void setCells(double cells) {
    this.cells = Math.max(0.25, cells);
    rebuild();
  }

  public double getThickness() {
    return this.thickness;
  }

  public void setThickness(double thickness) {
    this.thickness = Math.max(0.01, thickness);
    rebuild();
  }

  public int getBoundShape() {
    return this.boundShape;
  }

  public void setBoundShape(int boundShape) {
    this.boundShape = boundShape == 1 ? 1 : 0;
    rebuild();
  }

  private void rebuild() {
    this.freq = Math.PI * cells / radius;
    this.boundCenterY = 0.0;
    this.boundRadius = radius * (boundShape == 1 ? 1.7321 : 1.0) + 0.01;
    this.cachedTriangles = null;
  }

  /** Distance like value of the solid: negative inside the sheet and inside the bound. */
  private double sdf(double x, double y, double z) {
    double bound;
    if (boundShape == 1) {
      bound = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) - radius;
    } else {
      bound = Math.sqrt(x * x + y * y + z * z) - radius;
    }
    double fx = x * freq;
    double fy = y * freq;
    double fz = z * freq;
    double g =
        Math.sin(fx) * Math.cos(fy) + Math.sin(fy) * Math.cos(fz) + Math.sin(fz) * Math.cos(fx);
    // The gradient of g is at most about 2 * freq, which keeps the steps safe
    double sheet = (Math.abs(g) - thickness) / (2.0 * freq);
    return Math.max(bound, sheet);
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
    return ("Gyroid: " + getTransform().toString());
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
    // Marching tetrahedra over the bounding cube
    final int n = 32;
    final double size = radius * 1.02;
    final double step = 2.0 * size / n;
    final int[][] tets = {
      {0, 5, 1, 6}, {0, 1, 2, 6}, {0, 2, 3, 6}, {0, 3, 7, 6}, {0, 7, 4, 6}, {0, 4, 5, 6}
    };
    final int[][] corner = {
      {0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {0, 1, 0}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}
    };

    List<Triangle> triangles = new ArrayList<Triangle>();
    double[] cx = new double[8];
    double[] cy = new double[8];
    double[] cz = new double[8];
    double[] cv = new double[8];

    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        for (int k = 0; k < n; k++) {
          for (int c = 0; c < 8; c++) {
            cx[c] = -size + (i + corner[c][0]) * step;
            cy[c] = -size + (j + corner[c][1]) * step;
            cz[c] = -size + (k + corner[c][2]) * step;
            cv[c] = sdf(cx[c], cy[c], cz[c]);
          }
          for (int t = 0; t < 6; t++) {
            addTetra(triangles, tets[t], cx, cy, cz, cv);
          }
        }
      }
    }
    cachedTriangles = triangles;
    return triangles;
  }

  private void addTetra(
      List<Triangle> out, int[] tet, double[] cx, double[] cy, double[] cz, double[] cv) {
    int[] ins = new int[4];
    int[] outs = new int[4];
    int ni = 0;
    int no = 0;
    for (int v = 0; v < 4; v++) {
      if (cv[tet[v]] < 0.0) {
        ins[ni++] = tet[v];
      } else {
        outs[no++] = tet[v];
      }
    }
    if (ni == 0 || ni == 4) {
      return;
    }
    if (ni == 1) {
      Point3 a = edge(ins[0], outs[0], cx, cy, cz, cv);
      Point3 b = edge(ins[0], outs[1], cx, cy, cz, cv);
      Point3 c = edge(ins[0], outs[2], cx, cy, cz, cv);
      addOriented(out, a, b, c, new Point3(cx[ins[0]], cy[ins[0]], cz[ins[0]]), true);
    } else if (ni == 3) {
      Point3 a = edge(outs[0], ins[0], cx, cy, cz, cv);
      Point3 b = edge(outs[0], ins[1], cx, cy, cz, cv);
      Point3 c = edge(outs[0], ins[2], cx, cy, cz, cv);
      addOriented(out, a, b, c, new Point3(cx[outs[0]], cy[outs[0]], cz[outs[0]]), false);
    } else {
      Point3 a = edge(ins[0], outs[0], cx, cy, cz, cv);
      Point3 b = edge(ins[0], outs[1], cx, cy, cz, cv);
      Point3 c = edge(ins[1], outs[1], cx, cy, cz, cv);
      Point3 d = edge(ins[1], outs[0], cx, cy, cz, cv);
      Point3 ref =
          new Point3(
              0.5 * (cx[ins[0]] + cx[ins[1]]),
              0.5 * (cy[ins[0]] + cy[ins[1]]),
              0.5 * (cz[ins[0]] + cz[ins[1]]));
      addOriented(out, a, b, c, ref, true);
      addOriented(out, a, c, d, ref, true);
    }
  }

  private Point3 edge(int a, int b, double[] cx, double[] cy, double[] cz, double[] cv) {
    double t = cv[a] / (cv[a] - cv[b]);
    return new Point3(
        cx[a] + (cx[b] - cx[a]) * t, cy[a] + (cy[b] - cy[a]) * t, cz[a] + (cz[b] - cz[a]) * t);
  }

  /** Adds a triangle whose normal points away from the inside reference point. */
  private void addOriented(
      List<Triangle> out, Point3 a, Point3 b, Point3 c, Point3 ref, boolean refIsInside) {
    double ux = b.x - a.x, uy = b.y - a.y, uz = b.z - a.z;
    double vx = c.x - a.x, vy = c.y - a.y, vz = c.z - a.z;
    double nx = uy * vz - uz * vy;
    double ny = uz * vx - ux * vz;
    double nz = ux * vy - uy * vx;
    double dot = nx * (a.x - ref.x) + ny * (a.y - ref.y) + nz * (a.z - ref.z);
    boolean flip = refIsInside ? dot < 0.0 : dot > 0.0;
    out.add(flip ? new Triangle(a, c, b) : new Triangle(a, b, c));
  }

  @Override
  public List<Triangle> getTriangles() {
    return cachedTriangles;
  }

  @Override
  public String toObjString() {
    StringBuilder sb = new StringBuilder();
    sb.append("# Murat Ray Tracer Mesh File\n");
    sb.append("# Shape: Gyroid\n");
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
    sb.append("Gyroid " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    sb.append("    radius = " + radius + ";\n");
    sb.append("    cells = " + cells + ";\n");
    sb.append("    thickness = " + thickness + ";\n");
    sb.append("    boundShape = " + boundShape + ";\n");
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
