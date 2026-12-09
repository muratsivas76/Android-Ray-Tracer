package net.murat.shape;

import java.util.Collections;
import java.util.List;

import net.murat.material.Material;
import net.murat.math.Intersection;
import net.murat.math.IntersectionInterval;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Ray;
import net.murat.math.Vector3;
import net.murat.util.ColorUtil;

/**
 * Letter - an uppercase English letter (A-Z) built from {@link Cylinder} strokes.
 *
 * <p>The letter is drawn in the local XY plane (z = 0), centered at the origin. All strokes
 * share the same radius; their lengths differ because each stroke is as long as the line it
 * draws. Strokes are placed on a unit grid and may be vertical, horizontal or diagonal.
 *
 * <p>Notes:
 *
 * <ul>
 *   <li>Use {@code width}, {@code height} and {@code radius} to size the letter. A scale inside
 *       the transform is not recommended, because {@link Cylinder} measures ray distances in
 *       normalized local units.
 *   <li>CSG is not supported: {@link #intersectAll(Ray)} always returns an empty list.
 *   <li>Mesh generation is not available on the mobile ray tracer version. The mesh interface
 *       methods return a single placeholder triangle or a short "not supported" text so that
 *       the {@link EMShape} contract is never broken.
 *   <li>The material, the shadow settings and the flags belong to the letter itself. The stroke
 *       cylinders are only used for the intersection tests.
 * </ul>
 */
public class Letter implements EMShape {

  // =========================================================================
  // CONSTANTS
  // =========================================================================

  private static final double DEFAULT_WIDTH = 1.0;
  private static final double DEFAULT_HEIGHT = 1.6;
  private static final double DEFAULT_RADIUS = 0.12;

  /** Upper bound for the stroke radius relative to the smaller box dimension. */
  private static final double MAX_RADIUS_RATIO = 0.45;

  /** Default extra extension of every stroke beyond its endpoints, in radius units. */
  private static final double DEFAULT_CAP_FACTOR = 1.0;

  /** Fraction of the box that is kept free on the sides so strokes stay inside the box. */
  private static final double DEFAULT_STROKE_SPACING = 0.0;

  private static final List<IntersectionInterval> EMPTY_INTERVAL_LIST =
      Collections.emptyList();

  private static final String MESH_NOT_SUPPORTED_MSG =
      "# Not supported: mesh export is not available on the mobile ray tracer version.\n";

  /**
   * Single placeholder triangle returned by the mesh interface methods on mobile.
   * It is deliberately degenerate so that no renderer tries to draw it.
   */
  private static final Triangle PLACEHOLDER_TRIANGLE =
      new Triangle(new Point3(0, 0, 0), new Point3(0, 0, 0), new Point3(0, 0, 0));

  private static final List<Triangle> PLACEHOLDER_TRIANGLES =
      Collections.singletonList(PLACEHOLDER_TRIANGLE);

  // Stroke = {x1, y1, x2, y2} on a unit grid. Strokes may be vertical, horizontal or diagonal.
  private static final double[] TOP = {0, 1, 1, 1};
  private static final double[] MID = {0, 0.5, 1, 0.5};
  private static final double[] BOT = {0, 0, 1, 0};
  private static final double[] LU = {0, 0.5, 0, 1};
  private static final double[] LL = {0, 0, 0, 0.5};
  private static final double[] RU = {1, 0.5, 1, 1};
  private static final double[] RL = {1, 0, 1, 0.5};
  private static final double[] LF = {0, 0, 0, 1};
  private static final double[] RF = {1, 0, 1, 1};
  private static final double[] CU = {0.5, 0.5, 0.5, 1};
  private static final double[] CL = {0.5, 0, 0.5, 0.5};
  private static final double[] CF = {0.5, 0, 0.5, 1};
  private static final double[] MR = {0.5, 0.5, 1, 0.5};

  // =========================================================================
  // LETTER PROPERTIES
  // =========================================================================

  private final char letter;
  private final double width;
  private final double height;
  private final double radius;

  private final Cylinder[] cylinders;
  private final Matrix4[] childLocal;

  private Material material;
  private Matrix4 transform;
  private Matrix4 inverseTransform;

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

  private String name = "letter";

  /** Extra stroke extension beyond the endpoints, expressed in radius units. */
  private double capFactor = DEFAULT_CAP_FACTOR;

  /** Fraction of the box kept free on the sides, in [0, 0.4]. */
  private double strokeSpacing = DEFAULT_STROKE_SPACING;

  // =========================================================================
  // GC-FREE SCRATCH POOL
  // =========================================================================

  /** Receives the hit of one stroke during intersect. */
  private final Intersection candidateHit = new Intersection();

  /** Keeps the closest stroke hit found so far during intersect. */
  private final Intersection bestHit = new Intersection();

  /**
   * Per-thread reference to the last cylinder hit. Using a ThreadLocal keeps {@link #getNormalAt}
   * safe under parallel rendering while preserving the original single-threaded behavior.
   */
  private final ThreadLocal<Cylinder> lastHit = new ThreadLocal<Cylinder>();

  // =========================================================================
  // CONSTRUCTORS
  // =========================================================================

  public Letter(char letter) {
    this(letter, DEFAULT_WIDTH, DEFAULT_HEIGHT, DEFAULT_RADIUS);
  }

  /**
   * @param letter A-Z (lowercase is accepted and converted)
   * @param width width of the letter box in local units
   * @param height height of the letter box in local units
   * @param radius radius of every stroke cylinder
   * @throws IllegalArgumentException if the character is not a letter from A to Z
   */
  public Letter(char letter, double width, double height, double radius) {
    this.letter = Character.toUpperCase(letter);
    this.width = Math.max(1e-6, width);
    this.height = Math.max(1e-6, height);

    double maxRadius = Math.min(this.width, this.height) * MAX_RADIUS_RATIO;
    double safeRadius = Math.max(1e-6, radius);
    if (maxRadius > 1e-6 && safeRadius > maxRadius) {
      safeRadius = maxRadius;
    }
    this.radius = safeRadius;

    double[][] strokes = strokesFor(this.letter);
    if (strokes == null) {
      throw new IllegalArgumentException("Unsupported letter: " + letter);
    }

    this.cylinders = new Cylinder[strokes.length];
    this.childLocal = new Matrix4[strokes.length];
    for (int i = 0; i < strokes.length; i++) {
      buildStroke(i, strokes[i]);
    }

    setTransform(Matrix4.identity());
  }

  /**
   * Creates the cylinder and its local matrix for one stroke of the unit grid.
   * Handles vertical, horizontal and diagonal strokes.
   */
  private void buildStroke(int index, double[] s) {
    double x1 = mapX(s[0]);
    double y1 = mapY(s[1]);
    double x2 = mapX(s[2]);
    double y2 = mapY(s[3]);

    double dx = x2 - x1;
    double dy = y2 - y1;
    double len = Math.sqrt(dx * dx + dy * dy);
    if (len < 1e-9) {
      // Degenerate stroke: use a tiny vertical cylinder to keep the array consistent.
      len = 1e-6;
      dx = 0;
      dy = len;
    }

    double extension = 2.0 * radius * capFactor;
    double length = len + extension;

    double midX = (x1 + x2) * 0.5;
    double midY = (y1 + y2) * 0.5;

    // Cylinder axis is local +Y. Build a rotation that maps +Y onto the unit stroke
    // direction (ux, uy), then translate so the cylinder spans the stroke plus caps.
    double ux = dx / len;
    double uy = dy / len;

    // R maps (0,1) to (ux, uy). Second column is (ux, uy); first column is (uy, -ux).
    double m00 = uy;
    double m01 = ux;
    double m10 = -ux;
    double m11 = uy;

    Matrix4 rot =
        new Matrix4(
            m00, m01, 0, 0,
            m10, m11, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1);

    double startX = midX - ux * (length * 0.5);
    double startY = midY - uy * (length * 0.5);

    Matrix4 local = Matrix4.translate(startX, startY, 0).multiply(rot);

    cylinders[index] = new Cylinder(radius, length);
    childLocal[index] = local;
  }

  /** Maps a unit-grid x coordinate into the letter box, honoring the stroke spacing. */
  private double mapX(double unitX) {
    double span = 1.0 - 2.0 * strokeSpacing;
    if (span < 1e-6) {
      span = 1e-6;
    }
    double u = (unitX - 0.5) * span + 0.5;
    return (u - 0.5) * width;
  }

  /** Maps a unit-grid y coordinate into the letter box. */
  private double mapY(double unitY) {
    return (unitY - 0.5) * height;
  }

  // =========================================================================
  // LETTER TABLE
  // =========================================================================

  private static double[][] strokesFor(char c) {
    switch (c) {
      case 'A':
        return new double[][] {
          {0.15, 0, 0.5, 1}, {0.85, 0, 0.5, 1}, {0.3, 0.5, 0.7, 0.5}
        };
      case 'B':
        return new double[][] {LF, {0, 1, 0.75, 1}, {0, 0.5, 0.75, 0.5},
                               {0, 0, 0.75, 0}, {0.75, 0.5, 1, 0.75},
                               {0.75, 0.5, 1, 0.25}, {1, 0.25, 1, 0.75}};
      case 'C':
        return new double[][] {
          {0.85, 1, 0.15, 1}, {0.15, 1, 0, 0.85}, {0, 0.85, 0, 0.15},
          {0, 0.15, 0.15, 0}, {0.15, 0, 0.85, 0}
        };
      case 'D':
        return new double[][] {
          LF, {0, 1, 0.7, 1}, {0, 0, 0.7, 0}, {0.7, 1, 1, 0.75},
          {1, 0.75, 1, 0.25}, {1, 0.25, 0.7, 0}
        };
      case 'E':
        return new double[][] {LF, TOP, MID, BOT};
      case 'F':
        return new double[][] {LF, TOP, MID};
      case 'G':
        return new double[][] {
          {0.85, 1, 0.15, 1}, {0.15, 1, 0, 0.85}, {0, 0.85, 0, 0.15},
          {0, 0.15, 0.15, 0}, {0.15, 0, 0.85, 0}, {0.85, 0, 1, 0.15},
          {1, 0.15, 1, 0.5}, {1, 0.5, 0.6, 0.5}
        };
      case 'H':
        return new double[][] {LF, RF, MID};
      case 'I':
        return new double[][] {TOP, BOT, CF};
      case 'J':
        return new double[][] {RF, {1, 0, 0.15, 0}, {0.15, 0, 0, 0.15}};
      case 'K':
        return new double[][] {LF, {0, 0.5, 1, 1}, {0, 0.5, 1, 0}};
      case 'L':
        return new double[][] {LF, BOT};
      case 'M':
        return new double[][] {
          LF, RF, {0, 1, 0.5, 0.5}, {1, 1, 0.5, 0.5}
        };
      case 'N':
        return new double[][] {LF, RF, {0, 1, 1, 0}};
      case 'O':
        return new double[][] {
          {0.15, 1, 0.85, 1}, {0.85, 1, 1, 0.85}, {1, 0.85, 1, 0.15},
          {1, 0.15, 0.85, 0}, {0.85, 0, 0.15, 0}, {0.15, 0, 0, 0.15},
          {0, 0.15, 0, 0.85}, {0, 0.85, 0.15, 1}
        };
      case 'P':
        return new double[][] {LF, {0, 1, 0.75, 1}, {0, 0.5, 0.75, 0.5},
                               {0.75, 1, 1, 0.75}, {0.75, 0.5, 1, 0.75}};
      case 'Q':
        return new double[][] {
          {0.15, 1, 0.85, 1}, {0.85, 1, 1, 0.85}, {1, 0.85, 1, 0.15},
          {1, 0.15, 0.85, 0}, {0.85, 0, 0.15, 0}, {0.15, 0, 0, 0.15},
          {0, 0.15, 0, 0.85}, {0, 0.85, 0.15, 1}, {0.6, 0.4, 1, -0.1}
        };
      case 'R':
        return new double[][] {LF, {0, 1, 0.75, 1}, {0, 0.5, 0.75, 0.5},
                               {0.75, 1, 1, 0.75}, {0.75, 0.5, 1, 0.75},
                               {0, 0.5, 1, 0}};
      case 'S':
        return new double[][] {
          {0.85, 1, 0.15, 1}, {0.15, 1, 0, 0.85}, {0, 0.75, 0, 0.6},
          {0, 0.6, 0.15, 0.5}, {0.15, 0.5, 0.85, 0.5}, {0.85, 0.5, 1, 0.4},
          {1, 0.4, 1, 0.15}, {1, 0.15, 0.85, 0}, {0.85, 0, 0.15, 0}
        };
      case 'T':
        return new double[][] {TOP, CF};
      case 'U':
        return new double[][] {
          {0, 1, 0, 0.15}, {0, 0.15, 0.15, 0}, {0.15, 0, 0.85, 0},
          {0.85, 0, 1, 0.15}, {1, 0.15, 1, 1}
        };
      case 'V':
        return new double[][] {{0, 1, 0.5, 0}, {1, 1, 0.5, 0}};
      case 'W':
        return new double[][] {
          {0, 1, 0.25, 0}, {1, 1, 0.75, 0}, {0.25, 0, 0.5, 0.5},
          {0.75, 0, 0.5, 0.5}
        };
      case 'X':
        return new double[][] {{0, 1, 1, 0}, {1, 1, 0, 0}};
      case 'Y':
        return new double[][] {{0, 1, 0.5, 0.5}, {1, 1, 0.5, 0.5},
                               {0.5, 0.5, 0.5, 0}};
      case 'Z':
        return new double[][] {TOP, {1, 1, 0, 0}, BOT};
      default:
        return null;
    }
  }

  // =========================================================================
  // EMShape INTERFACE METHODS
  // =========================================================================

  @Override
  public void setMaterial(Material material) {
    this.material = material;
  }

  @Override
  public Material getMaterial() {
    return this.material;
  }

  @Override
  public void setTransform(Matrix4 transform) {
    this.transform = new Matrix4(transform);
    this.inverseTransform = this.transform.inverse();
    for (int i = 0; i < cylinders.length; i++) {
      // Matrix4.multiply changes its own matrix, so it is called on a fresh copy
      cylinders[i].setTransform(new Matrix4(this.transform).multiply(childLocal[i]));
    }
  }

  @Override
  public Matrix4 getTransform() {
    return this.transform;
  }

  @Override
  public Matrix4 getInverseTransform() {
    return this.inverseTransform;
  }

  // =========================================================================
  // INTERSECTION METHODS
  // =========================================================================

  /** Finds the closest stroke hit and reports it as a hit of this letter. */
  @Override
  public boolean intersect(Ray ray, Intersection target) {
    double bestT = Double.POSITIVE_INFINITY;
    boolean found = false;
    Cylinder bestCylinder = null;
    for (int i = 0; i < cylinders.length; i++) {
      if (cylinders[i].intersect(ray, candidateHit) && candidateHit.getT() < bestT) {
        bestT = candidateHit.getT();
        bestHit.set(candidateHit);
        bestCylinder = cylinders[i];
        found = true;
      }
    }
    if (!found) {
      return false;
    }
    lastHit.set(bestCylinder);
    target.set(bestHit.getPoint(), bestHit.getNormal(), bestT, this);
    return true;
  }

  /** CSG is not supported for letters. */
  @Override
  public List<IntersectionInterval> intersectAll(Ray ray) {
    return EMPTY_INTERVAL_LIST;
  }

  /**
   * Returns the normal at the given world point. Uses the per-thread last hit when available,
   * otherwise falls back to the first stroke.
   */
  @Override
  public Vector3 getNormalAt(Point3 point) {
    Cylinder hit = lastHit.get();
    if (hit == null) {
      hit = cylinders[0];
    }
    return hit.getNormalAt(point);
  }

  // =========================================================================
  // GETTERS/SETTERS
  // =========================================================================

  public char getLetter() {
    return letter;
  }

  public double getWidth() {
    return width;
  }

  public double getHeight() {
    return height;
  }

  public double getRadius() {
    return radius;
  }

  /** Number of stroke cylinders used by this letter. */
  public int getStrokeCount() {
    return cylinders.length;
  }

  public double getCapFactor() {
    return capFactor;
  }

  /**
   * Sets how far each stroke extends beyond its endpoints, in radius units.
   * Values below 1.0 pull the caps in and tighten the joints.
   */
  public void setCapFactor(double capFactor) {
    this.capFactor = Math.max(0.0, capFactor);
    rebuildStrokes();
  }

  public double getStrokeSpacing() {
    return strokeSpacing;
  }

  /**
   * Sets the fraction of the box kept free on the sides, in [0, 0.4].
   * Larger values pull the strokes inward.
   */
  public void setStrokeSpacing(double strokeSpacing) {
    double clamped = Math.max(0.0, Math.min(0.4, strokeSpacing));
    if (Math.abs(clamped - this.strokeSpacing) < 1e-12) {
      return;
    }
    this.strokeSpacing = clamped;
    rebuildStrokes();
  }

  /** Rebuilds every stroke cylinder and its local matrix with the current settings. */
  private void rebuildStrokes() {
    double[][] strokes = strokesFor(this.letter);
    if (strokes == null) {
      return;
    }
    for (int i = 0; i < strokes.length && i < cylinders.length; i++) {
      buildStroke(i, strokes[i]);
    }
    if (transform != null) {
      setTransform(this.transform);
    }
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
    return ("Letter: " + getTransform().toString());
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
  // MESH METHODS - Mobile version returns placeholders only
  // =========================================================================

  /**
   * Mesh generation is not available on the mobile ray tracer version.
   * Returns a single placeholder triangle so the interface never returns null.
   */
  @Override
  public List<Triangle> generateMesh() {
    return PLACEHOLDER_TRIANGLES;
  }

  /**
   * Mesh generation is not available on the mobile ray tracer version.
   * Returns a single placeholder triangle so the interface never returns null.
   */
  @Override
  public List<Triangle> getTriangles() {
    return PLACEHOLDER_TRIANGLES;
  }

  /**
   * Mesh export is not available on the mobile ray tracer version.
   * Returns a short human-readable note instead of an OBJ file.
   */
  @Override
  public String toObjString() {
    return MESH_NOT_SUPPORTED_MSG;
  }

  // =========================================================================
  // TO STRING
  // =========================================================================

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("Letter " + name + " {\n");
    sb.append("    name = " + name + ";\n");
    sb.append("    letter = " + letter + ";\n");
    sb.append("    width = " + width + ";\n");
    sb.append("    height = " + height + ";\n");
    sb.append("    radius = " + radius + ";\n");
    sb.append("    capFactor = " + capFactor + ";\n");
    sb.append("    strokeSpacing = " + strokeSpacing + ";\n");
    sb.append("\n");
    sb.append("    " + getTransform().toString() + "\n");
    sb.append("\n");
    for (int i = 0; i < animTransforms.length; i++) {
      sb.append("    anim_" + i + "_" + animTransforms[i].toString() + "\n");
    }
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