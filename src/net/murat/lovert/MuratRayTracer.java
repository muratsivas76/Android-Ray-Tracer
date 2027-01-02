package net.murat.lovert;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import net.murat.light.*;
import net.murat.material.*;
import net.murat.math.*;
import net.murat.shape.*;
import net.murat.util.*;

/**
 * <h1>MuratRayTracer - Complete Ray Tracing Demo</h1>
 *
 * <p>Full demonstration of the ray tracing engine including all setup steps.
 *
 * <h2>Core Engine Features</h2>
 *
 * <p>This ray tracing engine is fully redesigned to be <b>100% garbage-free</b> during render()
 * execution: every Point3/Vector3/Ray/Intersection instance that is needed during pixel tracing is
 * pre-allocated once in the constructor and reused for every single pixel and every recursion
 * depth.
 *
 * @author Murat iNAN, muratsivas76@gmail.com
 * @version 3.0
 * @since 2026-06-17
 */
public class MuratRayTracer {

  // =========================================================================
  // CONSTANTS
  // =========================================================================

  /**
   * Maximum supported recursion depth for the pre-allocated stacks. This value is hard-coded to 8
   * to balance quality and performance. Higher values would require recompilation with larger
   * arrays.
   */
  private int maxDepth = 4;

  /** Fully opaque black color as packed ARGB integer. Format: 0xff000000 */
  private static final int BLACK = 0xFF000000;

  // =========================================================================
  // SCENE & RENDER SETTINGS
  // =========================================================================

  /** The scene to render containing shapes and lights. */
  private Scene scene;

  /** Output image width in pixels. */
  private int width;

  /** Output image height in pixels. */
  private int height;

  /** Background color as packed ARGB (0xAARRGGBB). */
  private int backgroundColorPacked;

  /** Largest extra depth the camera can add (extraDepth); the scratch stacks are sized for it. */
  private static final int CAMERA_EXTRA_DEPTH = Camera.MAX_EXTRA_DEPTH;

  /** Maximum recursion depth for reflection/refraction rays, clamped to MAX_DEPTH. */
  private int maxRecursionDepth = 2;

  /** Camera configuration object containing view parameters. */
  private Camera camera = new Camera();

  // Camera parameters cached for API compatibility and quick access.

  /** Camera position in world space. */
  private Point3 cameraPosition;

  /** Point the camera is looking at. */
  private Point3 lookAt;

  /** Up vector defining camera orientation. */
  private Vector3 upVector;

  /** Field of view in degrees. */
  private double fov;

  /** Flag indicating orthographic projection mode. */
  private boolean isOrthographic;

  /** Flag enabling/disabling reflections. */
  private boolean isReflective;

  /** Scale factor for orthographic projection. */
  private double orthographicScale = 2.0;

  // =========================================================================
  // LIGHTING
  // =========================================================================

  /**
   * Synthetic full-intensity ambient light used only to probe a material's alpha/transparency
   * channel. This light is not used for actual lighting calculations, only for determining how
   * transparent a material appears.
   */
  private final Light TRANSPARENCY_LIGHT = new MuratAmbientLight(0xFFFFFFFF, 1.0);

  private final Material DIFMAT = new DiffuseMaterial(0xFF0000FF);

  // =========================================================================
  // GC-FREE SCRATCH POOL - CAMERA RAY GENERATION
  // =========================================================================

  /** Camera Z axis (view direction) from camera to lookAt. */
  private final Vector3 camZAxis = new Vector3();

  /** Camera X axis (right vector) perpendicular to view direction. */
  private final Vector3 camXAxis = new Vector3();

  /** Camera Y axis (up vector) perpendicular to view and right. */
  private final Vector3 camYAxis = new Vector3();

  /** Temporary up vector used for cross product calculations. */
  private final Vector3 camUpScratch = new Vector3();

  /** Temporary direction vector for ray construction. */
  private final Vector3 camDirScratch = new Vector3();

  /** Scaled X axis for orthographic projection calculations. */
  private final Vector3 camScaledX = new Vector3();

  /** Scaled Y axis for orthographic projection calculations. */
  private final Vector3 camScaledY = new Vector3();

  /** Camera origin scratch point for ray construction. */
  private final Point3 camOriginScratch = new Point3();

  /** Light properties scratch object reused across all light calculations. */
  private final LightProperties lightPropsScratch = new LightProperties();

  private final EMShape[] opaqueCasterHolder = new EMShape[1];

  private final Ray primaryRayScratch = new Ray(new Point3(), new Vector3(), 1.0);

  private final Ray volumeExitRayScratch = new Ray(new Point3(), new Vector3(), 1.0);
  private final Vector3 volumeOffsetScratch = new Vector3();
  private final Point3 volumeExitOriginScratch = new Point3();
  private final Intersection volumeExitIntersectionScratch = new Intersection();

  /** Temporarily ignored shape to prevent self-intersection on hemisphere-mirrored reflections. */
  private EMShape ignoredSelfShape = null;

  // Scratch objects of the stylized glass ball path (traceGlassArt). It only runs at depth 0.
  private final Vector3 artDir = new Vector3();
  private final Point3 artOrigin = new Point3();
  private final Point3 artCenter = new Point3();
  private final Point3 artPoint = new Point3();
  private final LightProperties artLightProps = new LightProperties();

  // Scratch objects of the inner overlay of a GlassTextMaterial ball (traceInnerOverlay).
  private final Point3 innerPoint = new Point3();
  private final Vector3 innerNormal = new Vector3();
  private final Point3 innerOrigin = new Point3();
  private final Vector3 innerDir = new Vector3();

  // Geometry of the ball being shaded by traceGlassArt, used by artSeeDirection().
  // 0-2 ray origin, 3-5 ball center, 6 radius, 7-9 forward, 10-12 right, 13-15 up,
  // 16-18 see-through forward, 19-21 see-through up
  private final double[] artGeo = new double[22];
  private final Vector3 artDirA = new Vector3();
  private final Vector3 artDirB = new Vector3();
  private final Vector3 artDirC = new Vector3();
  private final Vector3 artDirD = new Vector3();
  private final Vector3 artDiffX = new Vector3();
  private final Vector3 artDiffY = new Vector3();

  // Glass balls that cast a caustic shadow (GlassMaterial with causticStrength > 0). They are
  // collected once per renderRows call. Center and radius are in world units.
  private EMShape[] glassCasters = new EMShape[0];
  private GlassMaterial[] glassCasterMaterials = new GlassMaterial[0];
  private double[] glassCasterGeo = new double[0]; // cx, cy, cz, radius per caster
  private int glassCasterCount = 0;
  private final LightProperties causticLightProps = new LightProperties();

  // =========================================================================
  // GC-FREE SCRATCH POOL - DEPTH-INDEXED (must survive across recursive calls)
  // =========================================================================

  /** World-space hit point at each recursion depth. */
  private Point3[] hitPointStack = new Point3[maxDepth];

  /** Mirrored hit point at each depth (upperHemisphereColor glass only). */
  private Point3[] mirrorPointStack = new Point3[maxDepth];

  /** Copy of the incoming ray at each depth, used when one glass hit is shaded twice. */
  private Ray[] glassRayCopyStack = new Ray[maxDepth];

  /** Raw geometric surface normal (as returned by the shape) at each depth. */
  private Vector3[] rawNormalStack = new Vector3[maxDepth];

  /** Direction-corrected normal (flipped to face the incoming ray) at each depth. */
  private Vector3[] correctedNormalStack = new Vector3[maxDepth];

  /** Reflection direction at each depth, computed once and reused. */
  private Vector3[] reflectDirStack = new Vector3[maxDepth];

  /** Refraction direction at each depth, computed once and reused. */
  private Vector3[] refractDirStack = new Vector3[maxDepth];

  /** Intersection result object at each depth. */
  private Intersection[] intersectionStack = new Intersection[maxDepth];

  /** Outgoing ray object at each depth (camera ray at depth 0, secondary rays beyond). */
  private Ray[] rayStack = new Ray[maxDepth];

  /** Generic scratch vector at each depth for various calculations. */
  private Vector3[] scratchVec = new Vector3[maxDepth];

  /** Generic per-depth scratch vector for offset calculations. */
  private Vector3[] offsetVectorStack = new Vector3[maxDepth];

  /** Generic per-depth scratch point for offset calculations. */
  private Point3[] offsetPointStack = new Point3[maxDepth];

  /** Temporary intersection objects for shadow and intersection tests. */
  private Intersection[] tempIntersectionStack = new Intersection[maxDepth];

  // =========================================================================
  // GC-FREE SCRATCH POOL - SHADOW / DIRECT LIGHTING
  // =========================================================================

  /** Light direction vector scratch for lighting calculations. */
  private final Vector3 lightDirScratch = new Vector3();

  /** Shadow offset vector for bias calculations. */
  private final Vector3 shadowOffsetScratch = new Vector3();

  /** Shadow origin point for shadow ray testing. */
  private final Point3 shadowOriginScratch = new Point3();

  /** Reusable shadow test ray object. */
  private final Ray shadowTestRay = new Ray(new Point3(), new Vector3(), 1.0);

  /** Distance of the closest shadow caster found by the last findShadowCaster call. */
  private double lastShadowCasterDistance = 0.0;

  /** World position where the shadow ray meets the closest shadow caster (stained glass tint). */
  private final Point3 shadowHitScratch = new Point3();

  // =========================================================================
  // CONSTRUCTOR
  // =========================================================================

  /**
   * Creates a new ray tracer bound to the given scene and output resolution. All scratch objects
   * are pre-allocated here to ensure zero allocations during the render() method.
   *
   * @param scene the scene to render
   * @param width output image width in pixels
   * @param height output image height in pixels
   * @param backgroundColor packed ARGB color used wherever no geometry is hit
   */
  public MuratRayTracer(Scene scene, int width, int height, int backgroundColor) {
    this.scene = scene;
    this.width = width;
    this.height = height;
    this.backgroundColorPacked = backgroundColor;
    this.cameraPosition = new Point3(0, 1, 5);
    this.lookAt = new Point3(0, 0, -5);
    this.upVector = new Vector3(0, 1, 0);
    this.fov = 60.0;
    this.isOrthographic = false;
    this.isReflective = true;

    recreateStacks(maxDepth);
  } // End of constructor

  /**
   * Recreates all pre-allocated scratch stacks based on the maxDepth limit from settings.txt.
   * Allocates (settingsMaxDepth + 1) slots so depth == settingsMaxDepth never overflows, plus
   * CAMERA_EXTRA_DEPTH slots for the camera's extraDepth.
   */
  public void recreateStacks(int settingsMaxDepth) {
    this.maxDepth = Math.max(1, settingsMaxDepth) + 1;

    hitPointStack = new Point3[maxDepth + CAMERA_EXTRA_DEPTH];
    mirrorPointStack = new Point3[maxDepth + CAMERA_EXTRA_DEPTH];
    glassRayCopyStack = new Ray[maxDepth + CAMERA_EXTRA_DEPTH];
    rawNormalStack = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    correctedNormalStack = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    reflectDirStack = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    refractDirStack = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    scratchVec = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    intersectionStack = new Intersection[maxDepth + CAMERA_EXTRA_DEPTH];
    rayStack = new Ray[maxDepth + CAMERA_EXTRA_DEPTH];
    offsetVectorStack = new Vector3[maxDepth + CAMERA_EXTRA_DEPTH];
    offsetPointStack = new Point3[maxDepth + CAMERA_EXTRA_DEPTH];
    tempIntersectionStack = new Intersection[maxDepth + CAMERA_EXTRA_DEPTH];

    for (int i = 0; i < maxDepth + CAMERA_EXTRA_DEPTH; i++) {
      hitPointStack[i] = new Point3();
      mirrorPointStack[i] = new Point3();
      glassRayCopyStack[i] = new Ray(new Point3(), new Vector3(), 1.0);
      rawNormalStack[i] = new Vector3();
      correctedNormalStack[i] = new Vector3();
      reflectDirStack[i] = new Vector3();
      refractDirStack[i] = new Vector3();
      scratchVec[i] = new Vector3();
      intersectionStack[i] = new Intersection();
      rayStack[i] = new Ray(new Point3(), new Vector3(), 1.0);
      offsetVectorStack[i] = new Vector3();
      offsetPointStack[i] = new Point3();
      tempIntersectionStack[i] = new Intersection();
    }
  }

  // =========================================================================
  // PUBLIC METHODS (Setters/Getters)
  // =========================================================================

  /**
   * Sets the maximum recursion depth for reflection and refraction rays. Value is clamped between 1
   * and MAX_DEPTH.
   *
   * @param depth the maximum recursion depth
   */
  public void setMaxRecursionDepth(int depth) {
    this.maxRecursionDepth = Math.max(1, Math.min(maxDepth, depth));
    camera.setMaxRecursionDepth(this.maxRecursionDepth);
  }

  /**
   * Sets the camera position in world space.
   *
   * @param position the new camera position
   */
  public void setCameraPosition(Point3 position) {
    this.cameraPosition = position;
    camera.setCameraPosition(this.cameraPosition);
  }

  /**
   * Sets the point the camera is looking at.
   *
   * @param lookAt the new look-at point
   */
  public void setLookAt(Point3 lookAt) {
    this.lookAt = lookAt;
    camera.setLookAt(this.lookAt);
  }

  /**
   * Sets the up vector defining camera orientation.
   *
   * @param upVector the new up vector
   */
  public void setUpVector(Vector3 upVector) {
    this.upVector = upVector;
    camera.setUpVector(this.upVector);
  }

  /**
   * Enables or disables reflection calculations.
   *
   * @param isrf true to enable reflections, false to disable
   */
  public void setReflective(boolean isrf) {
    this.isReflective = isrf;
    camera.setReflective(this.isReflective);
  }

  /**
   * Sets the field of view angle in degrees.
   *
   * @param fov the new field of view
   */
  public void setFov(double fov) {
    this.fov = fov;
    camera.setFov(this.fov);
  }

  /**
   * Enables or disables orthographic projection.
   *
   * @param ortho true for orthographic, false for perspective
   */
  public void setOrthographic(boolean ortho) {
    this.isOrthographic = ortho;
    camera.setOrthographic(this.isOrthographic);
  }

  /**
   * Sets the scale factor for orthographic projection.
   *
   * @param scale the orthographic scale
   */
  public void setOrthographicScale(double scale) {
    this.orthographicScale = scale;
    camera.setOrthographicScale(this.orthographicScale);
  }

  /**
   * Returns the current maximum recursion depth.
   *
   * @return the maximum recursion depth
   */
  public int getMaxRecursionDepth() {
    if (camera == null) {
      return maxRecursionDepth;
    }
    return camera.getEffectiveMaxRecursionDepth();
  }

  /**
   * Returns the current camera configuration.
   *
   * @return the camera object
   */
  public Camera getCamera() {
    return this.camera;
  }

  /**
   * Sets the camera configuration.
   *
   * @param cmr the new camera object
   */
  public void setCamera(Camera cmr) {
    if (cmr == null) {
      cmr = new Camera();
    }
    this.camera = cmr;
  }

  // =========================================================================
  // CAMERA RAY GENERATION (garbage-free)
  // =========================================================================

  /**
   * Builds the primary camera ray for the given normalized screen coordinates (range roughly [-1,
   * 1]) and stores it in rayStack[0]. No object is allocated here; every intermediate vector is a
   * pre-allocated scratch field.
   *
   * @param screenX normalized screen X coordinate in [-1, 1]
   * @param screenY normalized screen Y coordinate in [-1, 1]
   * @return the generated camera ray (stored in rayStack[0])
   */
  private Ray generateCameraRay(double screenX, double screenY) {
    // Camera basis vectors (right-handed: z points from lookAt toward the camera).
    camZAxis.set(camera.getCameraPosition()).subtract(camera.getLookAt()).normalize();

    camUpScratch.set(camera.getUpVector());
    camUpScratch.cross(camZAxis, camXAxis);
    camXAxis.normalize();

    camZAxis.cross(camXAxis, camYAxis);
    camYAxis.normalize();

    if (camera.isOrthographic()) {
      double worldScreenWidth = camera.getOrthographicScale();
      double worldScreenHeight = worldScreenWidth / ((double) width / height);

      camOriginScratch.set(camera.getCameraPosition());

      camScaledX.set(camXAxis).multiply(screenX * worldScreenWidth / 2.0);
      camOriginScratch.add(camScaledX);

      camScaledY.set(camYAxis).multiply(screenY * worldScreenHeight / 2.0);
      camOriginScratch.add(camScaledY);

      camDirScratch.set(camZAxis).negate();

      return primaryRayScratch.set(camOriginScratch, camDirScratch, 1.0);
    } else {
      double aspectRatio = (double) width / height;
      double tanHalfFov = Math.tan(Math.toRadians(camera.getFov()) / 2);

      camScaledX.set(camXAxis).multiply(screenX * aspectRatio * tanHalfFov);
      camScaledY.set(camYAxis).multiply(screenY * tanHalfFov);

      camDirScratch.set(camScaledX).add(camScaledY).subtract(camZAxis).normalize();

      return primaryRayScratch.set(camera.getCameraPosition(), camDirScratch, 1.0);
    }
  }

  // =========================================================================
  // RENDER
  // =========================================================================

  /** Set by {@link #cancel()}; checked once per row by {@link #renderRows(int, int, int[])}. */
  private volatile boolean cancelled = false;

  /**
   * Asks a running render of this tracer to stop. Safe to call from any thread. The rows that are
   * not finished stay black. A cancelled tracer stays cancelled.
   */
  public void cancel() {
    cancelled = true;
  }

  /** True after {@link #cancel()} was called. */
  public boolean isCancelled() {
    return cancelled;
  }

  /**
   * Renders the bound scene and returns the resulting image. Uses stratified jittered supersampling
   * (ssGrid x ssGrid per pixel) to eliminate aliasing/moire on high-frequency textures viewed
   * through refractive/reflective curved geometry (e.g. checkerboard through a glass sphere). No
   * allocation happens inside the per-pixel loop except the Bitmap itself, which is created once.
   *
   * @return the rendered Bitmap
   */
  public Bitmap render() {
    Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    int[] pixels = new int[width * height];

    renderRows(0, height, pixels);

    bitmap.setPixels(pixels, 0, width, 0, 0, width, height);

    final java.util.List<Overlay> overlays = scene.getOverlays();
    final int tsize = overlays.size();
    if (tsize > 0) {
      Canvas overlayCanvas = new Canvas(bitmap);
      for (int i = 0; i < tsize; i++) {
        Overlay o = overlays.get(i);
        if (o == null) continue;
        o.draw(overlayCanvas, width, height);
      }
    }

    return bitmap;
  }

  /**
   * Renders the rows [yStart, yEnd) into the given pixel array (width * height packed ARGB ints,
   * row major) using the same stratified supersampling as {@link #render()}. Nothing is allocated
   * inside the loops.
   *
   * <p>A tracer keeps its scratch objects in instance fields, so one tracer must only be used by
   * one thread at a time. Several tracers, each bound to its own scene copy, may render different
   * row ranges into the same array at the same time.
   *
   * @param yStart first row to render (inclusive)
   * @param yEnd last row to render (exclusive)
   * @param pixels destination array of width * height ints
   */
  public void renderRows(int yStart, int yEnd, int[] pixels) {
    final int grid = (camera != null) ? camera.getEffectiveSupersamplingGrid() : 1;
    final double invGrid = 1.0 / grid;
    final int sampleCount = grid * grid;

    prepareCameraBasis();
    prepareGlassCasters();

    for (int y = yStart; y < yEnd; y++) {
      if (cancelled) {
        return;
      }
      for (int x = 0; x < width; x++) {

        long sumA = 0, sumR = 0, sumG = 0, sumB = 0;

        for (int sy = 0; sy < grid; sy++) {
          for (int sx = 0; sx < grid; sx++) {
            // Stratified jitter: sub-pixel offset within cell (sx, sy) of the
            // grid x grid grid covering this pixel. Avoids the residual
            // aliasing a plain uniform grid (without jitter) would still show.
            double jitterX = (sx + 0.5) * invGrid;
            double jitterY = (sy + 0.5) * invGrid;

            double ndcX = (x + jitterX) / width;
            double ndcY = (y + jitterY) / height;
            double screenX = 2 * ndcX - 1;
            double screenY = 1 - 2 * ndcY;

            Ray cameraRay = generateCameraRayPrepared(screenX, screenY);
            int sampleColor = traceRay(cameraRay, 0, 1.0);

            sumA += (sampleColor >>> 24) & 0xFF;
            sumR += (sampleColor >>> 16) & 0xFF;
            sumG += (sampleColor >>> 8) & 0xFF;
            sumB += sampleColor & 0xFF;
          }
        }

        int avgA = (int) (sumA / sampleCount);
        int avgR = (int) (sumR / sampleCount);
        int avgG = (int) (sumG / sampleCount);
        int avgB = (int) (sumB / sampleCount);

        int finalColor = (avgA << 24) | (avgR << 16) | (avgG << 8) | avgB;
        pixels[y * width + x] = finalColor;
      }
    }
  }

  // Camera values that stay constant for a whole render. They are computed once per renderRows
  // call instead of once per sample.

  /** True when the prepared camera is orthographic. */
  private boolean preparedOrtho;

  /** Orthographic view width in world units. */
  private double preparedOrthoWidth;

  /** Orthographic view height in world units. */
  private double preparedOrthoHeight;

  /** Image aspect ratio (width / height). */
  private double preparedAspect;

  /** Tangent of half the field of view. */
  private double preparedTanHalfFov;

  /**
   * Computes the camera basis vectors and the projection constants once, so that
   * generateCameraRayPrepared only has to scale and add them for every sample.
   */
  private void prepareCameraBasis() {
    // Camera basis vectors (right-handed: z points from lookAt toward the camera).
    camZAxis.set(camera.getCameraPosition()).subtract(camera.getLookAt()).normalize();

    camUpScratch.set(camera.getUpVector());
    camUpScratch.cross(camZAxis, camXAxis);
    camXAxis.normalize();

    camZAxis.cross(camXAxis, camYAxis);
    camYAxis.normalize();

    preparedOrtho = camera.isOrthographic();
    preparedOrthoWidth = camera.getOrthographicScale();
    preparedOrthoHeight = preparedOrthoWidth / ((double) width / height);
    preparedAspect = (double) width / height;
    preparedTanHalfFov = Math.tan(Math.toRadians(camera.getFov()) / 2);
  }

  /**
   * Builds the primary camera ray for the given normalized screen coordinates using the values
   * prepared by prepareCameraBasis. Produces exactly the same ray as generateCameraRay.
   *
   * @param screenX normalized screen X coordinate in [-1, 1]
   * @param screenY normalized screen Y coordinate in [-1, 1]
   * @return the generated camera ray (primaryRayScratch)
   */
  private Ray generateCameraRayPrepared(double screenX, double screenY) {
    if (preparedOrtho) {
      camOriginScratch.set(camera.getCameraPosition());

      camScaledX.set(camXAxis).multiply(screenX * preparedOrthoWidth / 2.0);
      camOriginScratch.add(camScaledX);

      camScaledY.set(camYAxis).multiply(screenY * preparedOrthoHeight / 2.0);
      camOriginScratch.add(camScaledY);

      camDirScratch.set(camZAxis).negate();

      return primaryRayScratch.set(camOriginScratch, camDirScratch, 1.0);
    } else {
      camScaledX.set(camXAxis).multiply(screenX * preparedAspect * preparedTanHalfFov);
      camScaledY.set(camYAxis).multiply(screenY * preparedTanHalfFov);

      camDirScratch.set(camScaledX).add(camScaledY).subtract(camZAxis).normalize();

      return primaryRayScratch.set(camera.getCameraPosition(), camDirScratch, 1.0);
    }
  }

  // For calling from outside
  public int traceRayOutside(Ray ray, int depth, double attenuationFactor) {
    return traceRay(ray, depth, attenuationFactor);
  }

  // End of traceRayOutside

  // =========================================================================
  // TRACE RAY - STACK-BASED, GARBAGE-FREE RECURSION
  // =========================================================================

/**
   * Traces a single ray through the scene, handling direct lighting, shadows, reflection and
   * refraction recursively. All temporary state needed across the recursive call boundary is read
   * from/written to depth-indexed scratch arrays; nothing is allocated here.
   *
   * @param ray the ray to trace (already positioned in world space)
   * @param depth current recursion depth (0 = primary camera ray)
   * @param attenuationFactor accumulated energy attenuation from parent rays
   * @return packed ARGB color contributed by this ray
   */
  private int traceRay(Ray ray, int depth, double attenuationFactor) {
    if (attenuationFactor < Ray.MIN_ATTENUATION) {
      return BLACK;
    }
    // The recursion budget is exactly the camera depth (maxRecursionDepth + extraDepth). The
    // second test only protects the scratch stacks, which are sized for it.
    if (depth > camera.getEffectiveMaxRecursionDepth() || depth >= hitPointStack.length) {
      return camera.isUseBackgroundColor() ? backgroundColorPacked : BLACK;
    }

    Point3 myHitPoint = hitPointStack[depth];
    Vector3 myRawNormal = rawNormalStack[depth];
    Vector3 N = correctedNormalStack[depth];
    Intersection myIntersection = intersectionStack[depth];
    Ray myRay = rayStack[depth];
    Vector3 myOffsetVector = offsetVectorStack[depth];
    Point3 myOffsetPoint = offsetPointStack[depth];

    EMShape shape = null;
    Material material = null;

    boolean hit = findClosestIntersection(ray, myIntersection);

    if (hit) {
      shape = myIntersection.getShape();
      // material = shape.getMaterial();
      material = myIntersection.getMaterial(); // child surface material (CSG)
      if (material == null) {
        material = shape.getMaterial();
      }
      myHitPoint.set(myIntersection.getPoint());
      myRawNormal.set(myIntersection.getNormal()).normalize();
    }

    if (!hit) {
      if (depth > 0 && depth - 1 < intersectionStack.length) {
        EMShape prevShape = intersectionStack[depth - 1].getShape();
        if (prevShape != null) {
          // Material prevMaterial = prevShape.getMaterial();
          Material prevMaterial = intersectionStack[depth - 1].getMaterial();
          if (prevMaterial == null) {
            prevMaterial = prevShape.getMaterial();
          }
          if (prevMaterial instanceof DielectricMaterial) {
            DielectricMaterial dm = (DielectricMaterial) prevMaterial;
            return ColorUtil.multiplyDouble(dm.getBaseColor(), attenuationFactor);
          } else if (prevMaterial instanceof DielectricTextMaterial) {
            DielectricTextMaterial dm = (DielectricTextMaterial) prevMaterial;
            return ColorUtil.multiplyDouble(dm.getBaseColor(), attenuationFactor);
          } else if (prevMaterial instanceof FilteredDielectricMaterial) {
            FilteredDielectricMaterial fdm = (FilteredDielectricMaterial) prevMaterial;
            return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
          }
          
          // A ray leaving pure glass without hitting anything sees the background. The glass tint
          // is already applied by Beer-Lambert absorption in traceGlass.
      //   else if (prevMaterial instanceof PureDielectricMaterial) {
	  //	  PureDielectricMaterial pdm = (PureDielectricMaterial) prevMaterial;
	  // 	  return ColorUtil.multiplyDouble(pdm.getGlassColor(), attenuationFactor);
      //      //return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
      //    }
          
		  else if (prevMaterial instanceof GlassMaterial) {
		    // Stylized glass ball: a ray that leaves it sees the plain background.
		    return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
		  }
		  else if (prevMaterial instanceof PureDielectricMaterial) {
		    PureDielectricMaterial pdm = (PureDielectricMaterial) prevMaterial;
		    int gc = pdm.getGlassColor();
		    int a = (gc >> 24) & 0xFF;
		    if (a == 0) return BLACK;

		    // Alpha = tint intensity: 0x33ffffff light, 0x67ffffff darker
		    int r = (gc >> 16) & 0xFF;
		    int g = (gc >> 8) & 0xFF;
		    int b = gc & 0xFF;

		    int ar = (int) (r * (a / 255.0) * attenuationFactor);
		    int ag = (int) (g * (a / 255.0) * attenuationFactor);
		    int ab = (int) (b * (a / 255.0) * attenuationFactor);

		    return (255 << 24) | (ColorUtil.clamp(ar) << 16) | (ColorUtil.clamp(ag) << 8) | ColorUtil.clamp(ab);
		  }
          
          else if (prevMaterial instanceof GeneratedMaterial
              && prevMaterial.getTransparency() > 0.5) {
            return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
          }  
          else if (prevMaterial instanceof RajaMaterial) {
            return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
          } else {
          }
        }
      }

      if (depth == 0) {
        return backgroundColorPacked;
      } else {
        if (camera.isUseBackgroundColor()) {
          return ColorUtil.multiplyDouble(backgroundColorPacked, attenuationFactor);
        } else {
          return BLACK;
        }
      }
    }

    double reflectionBias = shape.getShadowBias();
    double refractionBias = shape.getShadowBias();

    if (material == null) {
      material = DIFMAT;
    }    
  
    boolean isTrueDielectric =
        (material instanceof DielectricMaterial)
            || (material instanceof DielectricTextMaterial)
            || (material instanceof FilteredDielectricMaterial)
            || (material instanceof RajaMaterial && material.getTransparency() > 0.5)
            || (material instanceof GeneratedMaterial
                && (((GeneratedMaterial) material).getMaterialType() == MaterialType.GLASS
                    || ((GeneratedMaterial) material).getMaterialType() == MaterialType.SNOW_GLOBE
                    || material.getTransparency() > 0.5));

    // Special visibility: shape acts as a "see-through" pass-through surface
    if (!shape.isVisibleSpecial()) {
      int materialColor =
          material.getColorAt(myHitPoint, myRawNormal, TRANSPARENCY_LIGHT, ray.getOrigin());
      int alpha = (materialColor >> 24) & 0xFF;

      if (alpha < 255) {
        myOffsetVector.set(ray.getDirection()).multiply(Ray.BIAS);
        myOffsetPoint.set(myHitPoint).add(myOffsetVector);
        myRay.set(myOffsetPoint, ray.getDirection(), ray.getEnergy());
        return traceRay(myRay, depth, attenuationFactor);
      } else {
        return materialColor;
      }
    }

    // Physically based glass has its own path; all other materials continue unchanged.
    if (material instanceof GlassMaterial) {
      return traceGlassArt(
          ray, depth, attenuationFactor, shape, (GlassMaterial) material);
    }
    if (material instanceof PureDielectricMaterial) {
      return traceGlass(
          ray, depth, attenuationFactor, shape, (PureDielectricMaterial) material);
    }

    // Thin film: light goes straight through, reflection gets interference colors.
    if (material instanceof SoapBubbleMaterial) {
      return traceBubble(ray, depth, attenuationFactor, shape, (SoapBubbleMaterial) material);
    }

    // Transparency / alpha blending against whatever lies behind this shape.
    int materialColor =
        material.getColorAt(myHitPoint, myRawNormal, TRANSPARENCY_LIGHT, ray.getOrigin());
    int alpha = (materialColor >> 24) & 0xFF;

    if (alpha < 255 && !isTrueDielectric) {
      double transparency = material.getTransparency();
      if (transparency > 0.1) {
        myOffsetVector.set(ray.getDirection()).multiply(refractionBias);
        myOffsetPoint.set(myHitPoint).add(myOffsetVector);
        myRay.set(myOffsetPoint, ray.getDirection(), ray.getEnergy());

        int behindColor = traceRay(myRay, depth, attenuationFactor * transparency);

        double alphaFactor = alpha * 0.00392156862745098;
        int r =
            (int)
                (((materialColor >> 16) & 0xFF) * alphaFactor
                    + ((behindColor >> 16) & 0xFF) * (1.0 - alphaFactor));
        int g =
            (int)
                (((materialColor >> 8) & 0xFF) * alphaFactor
                    + ((behindColor >> 8) & 0xFF) * (1.0 - alphaFactor));
        int b =
            (int)
                ((materialColor & 0xFF) * alphaFactor + (behindColor & 0xFF) * (1.0 - alphaFactor));

        return (0xFF000000 | (r << 16) | (g << 8) | b);
      }
    }

    // Normal direction correction
    boolean entering = ray.getDirection().dot(myRawNormal) < 0;
    N.set(myRawNormal);
    if (!entering) {
      N.negate();
    }

    int finalColorPacked = 0xFF000000;
    boolean allowShadows = ((camera.isSelfShadowsEnabled()) || (depth == 0));

    double surfaceFactor = 0.0;

    if (isTrueDielectric) {
      surfaceFactor = 1.0 - material.getReflectivity();
    } else {
      surfaceFactor = (1.0 - material.getReflectivity()) * (1.0 - material.getTransparency());
    }

    // Direct lighting (diffuse + specular from all non-ambient lights)
    int directLightingColor =
        calculateDirectLighting(myHitPoint, N, material, ray, shape, allowShadows);
    directLightingColor = ColorUtil.multiplyDouble(directLightingColor, surfaceFactor);
    finalColorPacked = ColorUtil.addEnergyConserving(finalColorPacked, directLightingColor);

    // Ambient contribution
    java.util.List lights = scene.getLights();
    int lightCount = lights.size();
    for (int i = 0; i < lightCount; i++) {
      Light light = (Light) lights.get(i);
      if (light instanceof MuratAmbientLight) {
        int ambientColor = material.getColorAt(myHitPoint, N, light, ray.getOrigin());
        ambientColor = ColorUtil.multiplyDouble(ambientColor, surfaceFactor);
        finalColorPacked = ColorUtil.addEnergyConserving(finalColorPacked, ambientColor);
      }
    }

    // Caustic and contact shadow of glass balls (diffuse part only, reflections come later)
    if (glassCasterCount > 0 && allowShadows && shouldCalculateShadows()) {
      finalColorPacked =
          scaleBrightness(finalColorPacked, glassCausticFactor(myHitPoint, N, shape));
    }

    // Apply attenuation to final color
    finalColorPacked = ColorUtil.multiplyDouble(finalColorPacked, attenuationFactor);

    // The Fresnel term is only used by the reflection and refraction branches below, so it is
    // not computed for surfaces that spawn neither.
    final boolean wantReflection = shouldCalculateReflections(material, shape);
    final boolean wantRefraction = shouldCalculateRefractions(material, shape);
    double fresnel = 0.0;
    if (wantReflection || wantRefraction) {
      double n1_fresnel = entering ? 1.0 : material.getIndexOfRefraction();
      double n2_fresnel = entering ? material.getIndexOfRefraction() : 1.0;
      fresnel = Vector3.calculateFresnel(ray.getDirection(), N, n1_fresnel, n2_fresnel);
    }

    if (wantReflection) {
      Vector3 D = ray.getDirection();
      double dotDN = D.x * N.x + D.y * N.y + D.z * N.z;

      Vector3 reflectDir = reflectDirStack[depth];
      reflectDir.x = D.x - 2.0 * dotDN * N.x;
      reflectDir.y = D.y - 2.0 * dotDN * N.y;
      reflectDir.z = D.z - 2.0 * dotDN * N.z;

      boolean useUpperHemi =
          (material instanceof DielectricMaterial
                  && ((DielectricMaterial) material).isUpperHemisphereColor())
              || (material instanceof DielectricTextMaterial
                  && ((DielectricTextMaterial) material).isUpperHemisphereColor());

      boolean skipSelfOnce = false;
      if (useUpperHemi && reflectDir.y < 0.0) {
        // Redirect downward reflections upward toward the sky regardless of object translation
        reflectDir.y = -reflectDir.y;
        skipSelfOnce = true;
      }

      reflectDir.normalize();

      double baseReflectivity = material.getReflectivity();

      boolean wantsFresnelBoost =
          isTrueDielectric
              || (material instanceof RajaMaterial && material.getTransparency() > 0.4);

      double effectiveReflectivity =
          wantsFresnelBoost
              ? baseReflectivity + (1.0 - baseReflectivity) * Math.pow(fresnel, 3)
              : baseReflectivity;

      double newReflectedAttenuation = attenuationFactor * effectiveReflectivity;

      myOffsetVector.set(N).multiply(reflectionBias);
      myOffsetPoint.set(myHitPoint).add(myOffsetVector);

      myRay.set(myOffsetPoint, reflectDir, ray.getEnergy());

      // Prevent the redirected ray from self-intersecting the same shape
      EMShape prevIgnored = ignoredSelfShape;
      if (skipSelfOnce) {
        ignoredSelfShape = shape;
      }
      int reflectedColor = traceRay(myRay, depth + 1, newReflectedAttenuation);
      ignoredSelfShape = prevIgnored;

      if (isTrueDielectric) {
        if (material instanceof FilteredDielectricMaterial) {
          FilteredDielectricMaterial fdm = (FilteredDielectricMaterial) material;
          int filterColor = entering ? fdm.getFilterColorInside() : fdm.getFilterColorOutside();

          double rimMask = Math.pow(fresnel, 3.0);
          reflectedColor =
              ColorUtil.blendColors(reflectedColor, filterColor, (float) (rimMask * 0.7));
        } else if (material instanceof RajaMaterial) {
          RajaMaterial rajaMat = (RajaMaterial) material;
          int rawTextureColor = rajaMat.getTexture().sample(myHitPoint, 0.0, 0.0);
          reflectedColor = ColorUtil.tint(reflectedColor, rawTextureColor);
        }
      } else if (material instanceof RajaMaterial) {
        RajaMaterial rajaMat = (RajaMaterial) material;
        if (rajaMat.getReflectivity() > 0.3) {
          int rawTextureColor = rajaMat.getTexture().sample(myHitPoint, 0.0, 0.0);
          reflectedColor = ColorUtil.tint(reflectedColor, rawTextureColor);
        }
      }
      finalColorPacked = ColorUtil.addEnergyConserving(finalColorPacked, reflectedColor);
    }

    // =========================================================================
    // REFRACTION
    // =========================================================================
    // Advanced materials use the corrected ray offset side; others keep the old behaviour
    boolean fixedBias =
        material instanceof GeneratedMaterial && ((GeneratedMaterial) material).isAdvancedShading();

    if (wantRefraction) {
      Vector3 refractedDir = refractDirStack[depth];
      double n1 = entering ? 1.0 : material.getIndexOfRefraction();
      double n2 = entering ? material.getIndexOfRefraction() : 1.0;

      if (ray.getDirection().refract(N, n1, n2, refractedDir)) {
        // double biasSign = entering ? -1.0 : 1.0;
        double biasSign = (entering || fixedBias) ? -1.0 : 1.0;
        myOffsetVector.set(N).multiply(refractionBias * biasSign);
        myOffsetPoint.set(myHitPoint).add(myOffsetVector);

        double newRefractedAttenuation =
            attenuationFactor * material.getTransparency() * (1.0 - fresnel);

        myRay.set(myOffsetPoint, refractedDir, ray.getEnergy());
        int refractedColor = traceRay(myRay, depth + 1, newRefractedAttenuation);

        if (material instanceof FilteredDielectricMaterial) {
          FilteredDielectricMaterial fdm = (FilteredDielectricMaterial) material;
          int filterColor = entering ? fdm.getFilterColorInside() : fdm.getFilterColorOutside();
          float blend = (float) (fresnel * 0.4);
          refractedColor = ColorUtil.blendColors(refractedColor, filterColor, blend);
        } else if (material instanceof DielectricMaterial) {
          if (entering) {
            int glassColor = ((DielectricMaterial) material).getBaseColor();
            refractedColor = ColorUtil.tint(refractedColor, glassColor);
          }
        } else if (material instanceof DielectricTextMaterial) {
          if (entering) {
            int glassColor = ((DielectricTextMaterial) material).getBaseColor();
            refractedColor = ColorUtil.tint(refractedColor, glassColor);
          }
        } else if (material instanceof RajaMaterial) {
          RajaMaterial rajaMat = (RajaMaterial) material;

          int rawTextureColor = rajaMat.getTexture().sample(myHitPoint, 0.0, 0.0);
          refractedColor = ColorUtil.tint(refractedColor, rawTextureColor);

          if (rajaMat.hasVolume()) {
            Ray refractedProbeRay = volumeExitRayScratch;
            refractedProbeRay.set(myHitPoint, refractedDir, ray.getEnergy());

            Vector3 innerNormal = scratchVec[depth];

            boolean useEnteringNormal =
                rajaMat.getVolume().getEnteringHasPriority() ? entering : !entering;

            if (useEnteringNormal) {
              innerNormal.set(N).negate();
            } else {
              innerNormal.set(N);
            }

            double insideDistance =
                calculateVolumeDistance(refractedProbeRay, innerNormal, myHitPoint, shape);
            if (insideDistance > 0.0) {
              refractedColor = rajaMat.applyVolume(refractedColor, insideDistance);
            }
          }
        } else if (material instanceof GeneratedMaterial) {
          if (entering) {
            int glassColor = ((GeneratedMaterial) material).getColor1();
            refractedColor = ColorUtil.tint(refractedColor, glassColor);
          }
        } else {
          // refractedColor = ColorUtil.tint(refractedColor, materialColor);
        }

        // refractedColor = ColorUtil.multiplyDouble(refractedColor, (1.0 - fresnel));
        finalColorPacked = ColorUtil.addEnergyConserving(finalColorPacked, refractedColor);
      } else {
        // Total internal reflection
        Vector3 D = ray.getDirection();
        double dotDN = D.x * N.x + D.y * N.y + D.z * N.z;
        Vector3 tirReflectDir = reflectDirStack[depth];
        tirReflectDir.x = D.x - 2.0 * dotDN * N.x;
        tirReflectDir.y = D.y - 2.0 * dotDN * N.y;
        tirReflectDir.z = D.z - 2.0 * dotDN * N.z;
        tirReflectDir.normalize();

        // double biasSign = entering ? -1.0 : 1.0;
        // myOffsetVector.set(N).multiply(refractionBias * -biasSign);
        double biasSign = (entering && !fixedBias) ? -1.0 : (fixedBias ? -1.0 : 1.0);
        myOffsetVector.set(N).multiply(refractionBias * -biasSign);

        myOffsetPoint.set(myHitPoint).add(myOffsetVector);

        double tirAttenuation = attenuationFactor * material.getTransparency();
        myRay.set(myOffsetPoint, tirReflectDir, ray.getEnergy());
        int tirColor = traceRay(myRay, depth + 1, tirAttenuation);

        finalColorPacked = ColorUtil.addEnergyConserving(finalColorPacked, tirColor);
      }
    }

    return ColorUtil.clampColor(finalColorPacked);
  } // End of traceRay

  // =========================================================================
  // PURE DIELECTRIC (GLASS) - GARBAGE-FREE
  // =========================================================================

  /**
   * Shades a pure glass hit. With upperHemisphereColor the lower half of the outer surface is
   * shaded like the upper half. Without it, the glass alpha decides how much of that happens: the
   * lower half is a blend of the plain shading (weight alpha) and the mirrored shading (weight
   * 1 - alpha), so alpha 0xFF is the plain glass and alpha 0x00 looks like upperHemisphereColor.
   */
  private int traceGlass(
      Ray ray, int depth, double attenuationFactor, EMShape shape, PureDielectricMaterial glass) {

    if (glass.isUpperHemisphereColor()) {
      return traceGlassShade(ray, depth, attenuationFactor, shape, glass, true);
    }

    int glassAlpha = (glass.getGlassColor() >>> 24) & 0xFF;
    Vector3 rawNormal = rawNormalStack[depth];
    Vector3 dir = ray.getDirection();
    boolean entering = dir.dot(rawNormal) < 0;
    double ny = entering ? rawNormal.y : -rawNormal.y;
    if (glassAlpha == 255 || !entering || ny >= 0.0) {
      return traceGlassShade(ray, depth, attenuationFactor, shape, glass, false);
    }

    // Both shadings read the same incoming ray, so keep an untouched copy of it.
    Ray saved = glassRayCopyStack[depth];
    saved.set(ray);

    int plain = traceGlassShade(saved, depth, attenuationFactor, shape, glass, false);
    int mirrored = traceGlassShade(saved, depth, attenuationFactor, shape, glass, true);

    double w = glassAlpha / 255.0;
    int color = 0xFF000000;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double value = ((plain >> shift) & 0xFF) * w + ((mirrored >> shift) & 0xFF) * (1.0 - w);
      color |= ((int) Math.min(255.0, value + 0.5)) << shift;
    }
    return color;
  }

  /**
   * Shades one glass interface: exact Fresnel split between reflection and refraction, total
   * internal reflection, light source highlights and Beer-Lambert absorption. The hit data of this
   * depth must already be stored in the depth-indexed stacks. Child colors come back already
   * multiplied by their attenuation, so they are only added together here.
   */
  private int traceGlassShade(
      Ray ray,
      int depth,
      double attenuationFactor,
      EMShape shape,
      PureDielectricMaterial glass,
      boolean mirrorLower) {

    Point3 hitPoint = hitPointStack[depth];
    Vector3 rawNormal = rawNormalStack[depth];
    Vector3 N = correctedNormalStack[depth];
    Ray childRay = rayStack[depth];

    // Read everything from the incoming ray first: it may be the same object as childRay.
    Vector3 D = ray.getDirection();
    double dx = D.x;
    double dy = D.y;
    double dz = D.z;
    double energy = ray.getEnergy();

    boolean entering = D.dot(rawNormal) < 0;
    N.set(rawNormal);
    if (!entering) {
      N.negate();
    }

    // Path length travelled inside the glass before reaching this surface.
    double insideDistance = entering ? 0.0 : hitPoint.distance(ray.getOrigin());

    // upperHemisphereColor: a hit on the lower half of the outer surface is replaced by its mirror
    // image across the horizontal plane through the shape center. Highlight, reflection and
    // refraction then behave exactly like the upper half, so the whole ball looks the same.
    // Only the overlay (text, image) keeps the true hit point. Without the flag, P and Nn are
    // simply hitPoint and N.
    Point3 P = hitPoint;
    Vector3 Nn = N;
    if (entering && mirrorLower && N.y < 0.0) {
      Vector3 mn = scratchVec[depth];
      mn.set(N);
      mn.y = -mn.y;
      // The mirrored hit must still face the incoming ray, otherwise keep the true hit.
      if (dx * mn.x + dy * mn.y + dz * mn.z < 0.0) {
        // Translation row of the shape transform = world y of the shape center.
        double centerY = shape.getTransform().get(1, 3);
        Point3 mp = mirrorPointStack[depth];
        mp.set(hitPoint);
        mp.y = 2.0 * centerY - hitPoint.y;
        P = mp;
        Nn = mn;
      }
    }

    int highlightColor =
        entering ? calculateDirectLighting(P, Nn, glass, ray, shape, false) : BLACK;

    double n1 = entering ? 1.0 : glass.getIndexOfRefraction();
    double n2 = entering ? glass.getIndexOfRefraction() : 1.0;
    double eta = n1 / n2;
    double cosI = Math.min(1.0, -(dx * Nn.x + dy * Nn.y + dz * Nn.z));
    double sin2T = eta * eta * (1.0 - cosI * cosI);

    double reflectance = 1.0; // total internal reflection
    double cosT = 0.0;
    if (sin2T < 1.0) {
      cosT = Math.sqrt(1.0 - sin2T);
      double rs = (n1 * cosI - n2 * cosT) / (n1 * cosI + n2 * cosT);
      double rp = (n2 * cosI - n1 * cosT) / (n2 * cosI + n1 * cosT);
      reflectance = 0.5 * (rs * rs + rp * rp);
    }

    Vector3 reflectDir = reflectDirStack[depth];
    reflectDir.x = dx + 2.0 * cosI * Nn.x;
    reflectDir.y = dy + 2.0 * cosI * Nn.y;
    reflectDir.z = dz + 2.0 * cosI * Nn.z;
    reflectDir.normalize();

    Vector3 refractDir = refractDirStack[depth];
    double k = eta * cosI - cosT;
    refractDir.x = eta * dx + k * Nn.x;
    refractDir.y = eta * dy + k * Nn.y;
    refractDir.z = eta * dz + k * Nn.z;
    refractDir.normalize();

    double bias = shape.getShadowBias();

    // Painted overlay (text, emoji, image) lying on the glass surface.
    int overlayColor = shadeOverlay(glass, hitPoint, N);
    double overlayAlpha = (overlayColor >>> 24) / 255.0;
    //boolean covered = overlayAlpha >= 1.0; // nothing to trace behind an opaque overlay
    boolean covered =
        overlayAlpha >= 1.0
            && !(glass instanceof PureDielectricTextMaterial)
            && !(glass instanceof GlassTextMaterial);
    
    int reflected = BLACK;
    if (!covered && camera.isReflective() && shape.isReflective()) {
      offsetVectorStack[depth].set(Nn).multiply(bias);
      offsetPointStack[depth].set(P).add(offsetVectorStack[depth]);
      childRay.set(offsetPointStack[depth], reflectDir, energy);
      reflected = traceGlassChild(childRay, depth, attenuationFactor * reflectance, glass);
    }

    int refracted = BLACK;
    if (!covered && reflectance < 1.0 && camera.isRefractive() && shape.isRefractive()) {
      offsetVectorStack[depth].set(Nn).multiply(-bias);
      offsetPointStack[depth].set(P).add(offsetVectorStack[depth]);
      childRay.set(offsetPointStack[depth], refractDir, energy);
      refracted =
          traceGlassChild(
              childRay,
              depth,
              attenuationFactor * (1.0 - reflectance) * glass.getTransparency(),
              glass);

      // Stained glass: the light that enters through a pane takes the color of that pane.
      if (entering && glass instanceof StainedGlassMaterial) {
        refracted = ColorUtil.tint(refracted, ((StainedGlassMaterial) glass).getTintAt(hitPoint));
      }
    }

    int color = 0xFF000000;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double value =
          (((reflected >> shift) & 0xFF) + ((refracted >> shift) & 0xFF)) * (1.0 - overlayAlpha)
              + ((overlayColor >> shift) & 0xFF) * overlayAlpha * attenuationFactor
              + ((highlightColor >> shift) & 0xFF) * attenuationFactor;
      if (!entering) {
        value *= glass.getTransmittance(shift, insideDistance);
      }
      color |= ((int) Math.min(255.0, value + 0.5)) << shift;
    }
    return color;
  }

  // =========================================================================
  // GLASS MATERIAL (STYLIZED GLASS BALL)
  // =========================================================================

  private static double smooth01(double x) {
    if (x <= 0.0) return 0.0;
    if (x >= 1.0) return 1.0;
    return x * x * (3.0 - 2.0 * x);
  }

  private static double clamp01(double x) {
    return x < 0.0 ? 0.0 : (x > 1.0 ? 1.0 : x);
  }

  /**
   * Shades a GlassMaterial hit. Only the camera ray that enters the ball (depth 0) gets the
   * stylized composite: a magnified see-through view, a faint ghost image, haze, a rim band and
   * star glints. Every other ray (inside the ball, exit, secondary hits) uses the exact glass path,
   * so the ball still behaves correctly when other objects see it.
   *
   * <p>The sphere center is the translation of the shape transform, the radius is the distance
   * from that center to the hit point.
   */
  private int traceGlassArt(
      Ray ray, int depth, double attenuationFactor, EMShape shape, GlassMaterial glass) {

    Vector3 inDir = ray.getDirection();
    if (depth != 0 || inDir.dot(rawNormalStack[depth]) >= 0.0) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }

    // ---- read the incoming ray first: its object is reused for the child rays below ----
    double dx = inDir.x;
    double dy = inDir.y;
    double dz = inDir.z;
    double dl = Math.sqrt(dx * dx + dy * dy + dz * dz);
    if (dl < 1e-12) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }
    dx /= dl;
    dy /= dl;
    dz /= dl;
    double energy = ray.getEnergy();
    artOrigin.set(ray.getOrigin());
    final double ox = artOrigin.x;
    final double oy = artOrigin.y;
    final double oz = artOrigin.z;

    Point3 hitPoint = hitPointStack[depth];
    Vector3 N = correctedNormalStack[depth];
    N.set(rawNormalStack[depth]);

    // ---- sphere geometry ----
    Matrix4 tm = shape.getTransform();
    final double cx = tm.get(0, 3);
    final double cy = tm.get(1, 3);
    final double cz = tm.get(2, 3);
    double px = hitPoint.x - cx;
    double py = hitPoint.y - cy;
    double pz = hitPoint.z - cz;
    final double radius = Math.sqrt(px * px + py * py + pz * pz);
    if (radius < 1e-9) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }
    final double nx = px / radius;
    final double ny = py / radius;
    final double nz = pz / radius;
    final double cosI = clamp01(-(dx * nx + dy * ny + dz * nz));
    if (cosI <= 1e-6) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }

    // ---- screen basis around the direction to the sphere center ----
    double fx = cx - ox;
    double fy = cy - oy;
    double fz = cz - oz;
    double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
    if (fl < 1e-9) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }
    fx /= fl;
    fy /= fl;
    fz /= fl;
    double rx = -fz;
    double ry = 0.0;
    double rz = fx;
    double rl = Math.sqrt(rx * rx + rz * rz);
    if (rl < 1e-6) {
      rx = camXAxis.x;
      ry = camXAxis.y;
      rz = camXAxis.z;
    } else {
      rx /= rl;
      rz /= rl;
    }
    double ux = ry * fz - rz * fy;
    double uy = rz * fx - rx * fz;
    double uz = rx * fy - ry * fx;

    double dForward = dx * fx + dy * fy + dz * fz;
    if (dForward < 1e-6) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }
    final double sx = (dx * rx + dy * ry + dz * rz) / dForward;
    final double sy = (dx * ux + dy * uy + dz * uz) / dForward;

    // Hit point in screen units of the radius, and its height above the sphere center
    final double qx = (nx * rx + ny * ry + nz * rz);
    final double qy = (nx * ux + ny * uy + nz * uz);
    final double h = ny;
    final double r2 = qx * qx + qy * qy;
    final double nx2 = qx * qx;
    final double lh = h < 0.0 ? -h : 0.0;
    final double ws = Math.sqrt(lh);

    // ---- background color, haze color ----
    final double bgR = (backgroundColorPacked >> 16) & 0xFF;
    final double bgG = (backgroundColorPacked >> 8) & 0xFF;
    final double bgB = backgroundColorPacked & 0xFF;
    double hzR;
    double hzG;
    double hzB;
    int hc = glass.getHazeColor();
    if ((hc >>> 24) != 0) {
      hzR = (hc >> 16) & 0xFF;
      hzG = (hc >> 8) & 0xFF;
      hzB = hc & 0xFF;
    } else {
      // Horizon haze is a pale blue-grey. The background color only tints it, and a strongly
      // saturated background is tinted less, so it does not color the inside of the glass.
      double top = Math.max(1.0, Math.max(bgR, Math.max(bgG, bgB)));
      double low = Math.min(bgR, Math.min(bgG, bgB));
      double sat = (top - low) / top;
      // A pale blue-grey tinted by the background, at most 15% saturated
      double tint = Math.min(0.35, 0.15 / Math.max(sat, 0.15));
      hzR = 223.0 * ((1.0 - tint) + tint * bgR / top);
      hzG = 223.0 * ((1.0 - tint) + tint * bgG / top);
      hzB = 223.0 * ((1.0 - tint) + tint * bgB / top);
    }
    hzR *= attenuationFactor;
    hzG *= attenuationFactor;
    hzB *= attenuationFactor;

    final double bias = shape.getShadowBias();

    // Clarity (0..1) takes away the milky look: less veil and haze, a stronger and less grey
    // ghost image, a smaller darkening of the top. Clarity 0 is the earlier look.
    final double clarity = glass.getClarity();
    final double skyVeilEff = glass.getSkyVeil() * (1.0 - 0.8 * clarity);
    final double hazeStrengthEff = glass.getHazeStrength() * (1.0 - 0.6 * clarity);
    final double ghostAmountEff = Math.min(1.0, glass.getGhostAmount() * (1.0 + 1.4 * clarity));
    final double ghostGreyMix = 0.70 * (1.0 - 0.8 * clarity);
    final double topDarkening = 0.32 * (1.0 - 0.75 * clarity);

    // ---- light used for the rim glint and the star glints ----
    double glintX = -0.62;
    double glintY = 0.78;
    boolean haveLight = false;
    java.util.List lights = scene.getLights();
    int lightCount = lights.size();
    artCenter.set(cx, cy, cz);
    for (int i = 0; i < lightCount && !haveLight; i++) {
      Light light = (Light) lights.get(i);
      if (light instanceof MuratAmbientLight) continue;
      LightProperties.getLightProperties(light, artCenter, artLightProps);
      double lx = artLightProps.direction.x;
      double ly = artLightProps.direction.y;
      double lz = artLightProps.direction.z;
      double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
      if (ll < 1e-12) continue;
      double gx = (lx * rx + ly * ry + lz * rz) / ll;
      double gy = (lx * ux + ly * uy + lz * uz) / ll;
      double gl = Math.sqrt(gx * gx + gy * gy);
      if (gl > 1e-6) {
        glintX = gx / gl;
        glintY = gy / gl;
        haveLight = true;
      }
    }

    // ---- plain highlight when star glints are off (must run before the child rays) ----
    int highlightColor = BLACK;
    final double starAmount = glass.getGlintStar();
    if (starAmount <= 0.0) {
      highlightColor = calculateDirectLighting(hitPoint, N, glass, ray, shape, false);
    }

    // ---- Fresnel reflection, rim band ----
    double eta0 = 1.0 / glass.getReflectionIor();
    double sin2T0 = eta0 * eta0 * (1.0 - cosI * cosI);
    double f0 = 1.0;
    if (sin2T0 < 1.0) {
      double cosT0 = Math.sqrt(1.0 - sin2T0);
      double n2 = glass.getReflectionIor();
      double rs = (cosI - n2 * cosT0) / (cosI + n2 * cosT0);
      double rp = (n2 * cosI - cosT0) / (n2 * cosI + cosT0);
      f0 = 0.5 * (rs * rs + rp * rp);
    }
    final double rimw =
        glass.getRimStrength() * smooth01((0.60 - cosI) / 0.48);
    boolean doReflect = camera.isReflective() && shape.isReflective();
    double fres = doReflect ? f0 + (1.0 - f0) * rimw : 0.0;

    // ---- reflected layer ----
    double reflR = 0.0;
    double reflG = 0.0;
    double reflB = 0.0;
    Ray childRay = rayStack[depth];
    if (doReflect) {
      double rdx = dx + 2.0 * cosI * nx;
      double rdy = dy + 2.0 * cosI * ny;
      double rdz = dz + 2.0 * cosI * nz;
      if (rdy > -0.30) {
        // Stylized: grazing mirror rays on the lower half are lifted toward the near floor
        double ty = -0.30 + 0.30 * (rdy + 0.30);
        double lw = smooth01((0.15 - h) / 0.30);
        rdy = rdy + lw * (ty - rdy);
      }
      double rdl = Math.sqrt(rdx * rdx + rdy * rdy + rdz * rdz);
      artDir.set(rdx / rdl, rdy / rdl, rdz / rdl);
      artPoint.set(hitPoint.x + nx * bias, hitPoint.y + ny * bias, hitPoint.z + nz * bias);
      childRay.set(artPoint, artDir, energy);
      int refl = traceGlassChild(childRay, depth, attenuationFactor, glass);
      reflR = (refl >> 16) & 0xFF;
      reflG = (refl >> 8) & 0xFF;
      reflB = refl & 0xFF;
      if (rdy > 0.0) {
        // A reflected sky is veiled like the sky seen through the glass, a little weaker
        double rv = 0.7 * skyVeilEff;
        reflR += (hzR - reflR) * rv;
        reflG += (hzG - reflG) * rv;
        reflB += (hzB - reflB) * rv;
      }
    }

    // ---- see-through layer: a magnifier that pulls the view toward the ball center ----
    // The see-through view is built around the horizontal direction to the ball, so the horizon
    // stays at the equator of the ball whatever the pitch of the camera is.
    double gx = fx;
    double gy = fy;
    double gz = fz;
    double wx = ux;
    double wy = uy;
    double wz = uz;
    double hlen = Math.sqrt(fx * fx + fz * fz);
    if (rl >= 1e-6 && hlen >= 1e-6) {
      gx = fx / hlen;
      gy = 0.0;
      gz = fz / hlen;
      wx = 0.0;
      wy = 1.0;
      wz = 0.0;
    }
    artGeo[0] = ox;
    artGeo[1] = oy;
    artGeo[2] = oz;
    artGeo[3] = cx;
    artGeo[4] = cy;
    artGeo[5] = cz;
    artGeo[6] = radius;
    artGeo[7] = fx;
    artGeo[8] = fy;
    artGeo[9] = fz;
    artGeo[10] = rx;
    artGeo[11] = ry;
    artGeo[12] = rz;
    artGeo[13] = ux;
    artGeo[14] = uy;
    artGeo[15] = uz;
    artGeo[16] = gx;
    artGeo[17] = gy;
    artGeo[18] = gz;
    artGeo[19] = wx;
    artGeo[20] = wy;
    artGeo[21] = wz;

    Vector3 seeDir = artDirA;
    if (!artSeeDirection(dx, dy, dz, glass, seeDir)) {
      return traceGlass(ray, depth, attenuationFactor, shape, glass);
    }
    final double sdy = seeDir.y;

    artDir.set(seeDir);
    childRay.set(artOrigin, artDir, energy);
    EMShape previousIgnored = ignoredSelfShape;
    ignoredSelfShape = shape;
    int seen = traceGlassChild(childRay, depth, attenuationFactor);
    double aR = (seen >> 16) & 0xFF;
    double aG = (seen >> 8) & 0xFF;
    double aB = seen & 0xFF;

    // Footprint antialiasing: near the rim and the horizon one pixel covers a long strip of the
    // scene behind the ball, which shows as moire. Where the footprint is much larger than a
    // plain pixel, more rays are traced inside it and averaged.
    final double smoothing = glass.getEdgeSmoothing();
    double floorCells = 0.0; // rough number of floor squares one pixel covers (distant floor)
    if (smoothing > 0.0 && !preparedOrtho) {
      final double pixel = 2.0 * preparedTanHalfFov / height;
      final double half = 0.5 * pixel;
      double footprint = artFootprint(dx, dy, dz, half, glass, seeDir);
      double stretch = footprint / pixel;
      if (sdy < 0.0) {
        double fyy = Math.max(Math.abs(artDiffX.y), Math.abs(artDiffY.y));
        floorCells = 2.5 * fyy / Math.max(sdy * sdy, 1e-5);
      }
      int taps = 0;
      if (stretch > 6.0 || floorCells > 0.6) {
        taps = 16;
      } else if (stretch > 3.0) {
        taps = 8;
      } else if (stretch > 1.8) {
        taps = 4;
      }
      if (taps > 0) {
        double sumR = aR;
        double sumG = aG;
        double sumB = aB;
        int used = 1;
        for (int k = 0; k < taps; k++) {
          double u;
          double v;
          if (taps == 16) {
            // 4 x 4 stratified grid over the footprint, shifted a little every row
            u = ((k & 3) + 0.5 + 0.2 * ((k >> 2) & 1)) * 0.25 - 0.5;
            v = ((k >> 2) + 0.5) * 0.25 - 0.5;
          } else switch (k) {
            case 0:
              u = -0.3;
              v = -0.3;
              break;
            case 1:
              u = 0.3;
              v = -0.3;
              break;
            case 2:
              u = -0.3;
              v = 0.3;
              break;
            case 3:
              u = 0.3;
              v = 0.3;
              break;
            case 4:
              u = -0.45;
              v = 0.0;
              break;
            case 5:
              u = 0.45;
              v = 0.0;
              break;
            case 6:
              u = 0.0;
              v = -0.45;
              break;
            default:
              u = 0.0;
              v = 0.45;
              break;
          }
          artDirD.set(
              seeDir.x + u * artDiffX.x + v * artDiffY.x,
              seeDir.y + u * artDiffX.y + v * artDiffY.y,
              seeDir.z + u * artDiffX.z + v * artDiffY.z);
          double len = Math.sqrt(artDirD.x * artDirD.x + artDirD.y * artDirD.y + artDirD.z * artDirD.z);
          if (len < 1e-9) continue;
          artDir.set(artDirD.x / len, artDirD.y / len, artDirD.z / len);
          childRay.set(artOrigin, artDir, energy);
          int tap = traceGlassChild(childRay, depth, attenuationFactor);
          sumR += (tap >> 16) & 0xFF;
          sumG += (tap >> 8) & 0xFF;
          sumB += tap & 0xFF;
          used++;
        }
        double inv = 1.0 / used;
        aR += (sumR * inv - aR) * smoothing;
        aG += (sumG * inv - aG) * smoothing;
        aB += (sumB * inv - aB) * smoothing;
      }
    }
    ignoredSelfShape = previousIgnored;

    // Glass tint for the path through the ball (relative to the default glass)
    double chord = 2.0 * radius * cosI;
    aR *= glass.getArtTint(16, chord);
    aG *= glass.getArtTint(8, chord);
    aB *= glass.getArtTint(0, chord);

    if (sdy >= 0.0) {
      // Sky near the horizon seen through the glass is a darker haze, not the bright horizon
      double bw = 1.0 - smooth01(sdy / 0.22);
      // Sky seen through the glass is paler and greyer than the open sky
      bw += (1.0 - bw) * skyVeilEff;
      aR += (hzR - aR) * bw;
      aG += (hzG - aG) * bw;
      aB += (hzB - aB) * bw;
    } else {
      // The distant floor dissolves into haze, so there is no band of tiny squares
      double lo = glass.getNearFadeStart();
      double hi = Math.max(lo + 1e-6, glass.getNearFadeEnd());
      double f = smooth01((-sdy - lo) / (hi - lo));
      // Where one pixel covers many floor squares even 16 rays cannot average them: haze
      f *= 1.0 - smooth01((floorCells - 3.0) / 5.0) * smoothing;
      aR = hzR + (aR - hzR) * f;
      aG = hzG + (aG - hzG) * f;
      aB = hzB + (aB - hzB) * f;
    }
    {
      double hmz = hazeStrengthEff * (1.0 - smooth01(Math.abs(h) / 0.20));
      aR += (hzR - aR) * hmz;
      aG += (hzG - aG) * hmz;
      aB += (hzB - aB) * hmz;
    }

    // ---- ghost layer: a faint, pale, inverted image in the upper half ----
    double g = ghostAmountEff * smooth01((h - 0.08) / 0.40) * (0.45 + 0.55 * cosI);
    double trR = aR;
    double trG = aG;
    double trB = aB;
    if (g > 0.001) {
      // Ghost: the ray refracts into the ball with ghostIor, crosses it and leaves it with the same
      // ghostIor. The exit point is computed from the sphere, so the strong lens that turns the
      // image upside down does not depend on the camera depth.
      double eta = 1.0 / glass.getGhostIor();
      double sin2T = eta * eta * (1.0 - cosI * cosI);
      double cosT = Math.sqrt(Math.max(0.0, 1.0 - sin2T));
      double k = eta * cosI - cosT;
      double tdx = eta * dx + k * nx;
      double tdy = eta * dy + k * ny;
      double tdz = eta * dz + k * nz;
      double tdl = Math.sqrt(tdx * tdx + tdy * tdy + tdz * tdz);
      tdx /= tdl;
      tdy /= tdl;
      tdz /= tdl;
      // Second intersection of the inner ray with the sphere
      double along = -2.0 * (tdx * nx + tdy * ny + tdz * nz) * radius;
      double ex = hitPoint.x + tdx * along;
      double ey = hitPoint.y + tdy * along;
      double ez = hitPoint.z + tdz * along;
      double enx = (ex - cx) / radius;
      double eny = (ey - cy) / radius;
      double enz = (ez - cz) / radius;
      double cosE = tdx * enx + tdy * eny + tdz * enz; // > 0 when the ray leaves the ball
      double ghostEta = glass.getGhostIor();
      double sinE2 = ghostEta * ghostEta * (1.0 - cosE * cosE);
      int ghost = BLACK;
      if (cosE > 1e-6 && sinE2 < 1.0) {
        double cosO = Math.sqrt(1.0 - sinE2);
        double ko = ghostEta * cosE - cosO;
        double odx = ghostEta * tdx - ko * enx;
        double ody = ghostEta * tdy - ko * eny;
        double odz = ghostEta * tdz - ko * enz;
        double odl = Math.sqrt(odx * odx + ody * ody + odz * odz);
        artDir.set(odx / odl, ody / odl, odz / odl);
        artPoint.set(ex + enx * bias, ey + eny * bias, ez + enz * bias);
        childRay.set(artPoint, artDir, energy);
        ghost = traceGlassChild(childRay, depth, attenuationFactor, glass);
      } else {
        // Total internal reflection: no ghost image on this ray
        ghost = ((int) Math.min(255.0, aR) << 16) | ((int) Math.min(255.0, aG) << 8) | (int) Math.min(255.0, aB);
      }
      double bR = (ghost >> 16) & 0xFF;
      double bG = (ghost >> 8) & 0xFF;
      double bB = ghost & 0xFF;
      // The ghost is pale grey-white, not colored
      double lum = 0.3 * bR + 0.59 * bG + 0.11 * bB;
      bR = bR * (1.0 - ghostGreyMix) + lum * 0.97 * ghostGreyMix;
      bG = bG * (1.0 - ghostGreyMix) + lum * 1.00 * ghostGreyMix;
      bB = bB * (1.0 - ghostGreyMix) + lum * 1.04 * ghostGreyMix;
      trR = aR * (1.0 - g) + bR * g;
      trG = aG * (1.0 - g) + bG * g;
      trB = aB * (1.0 - g) + bB * g;
    }

    // ---- inner overlay: text and image painted inside the ball (GlassTextMaterial only) ----
    // It is mixed in after the ghost layer, so the ghost does not wash it out, and before the rim
    // band, so the rim still darkens it near the silhouette.
    if (glass instanceof GlassTextMaterial && ((GlassTextMaterial) glass).hasInnerOverlay()) {
      int inner =
          traceInnerOverlay(
              (GlassTextMaterial) glass, ox, oy, oz, dx, dy, dz, seeDir, hitPoint, radius);
      double innerAlpha = (inner >>> 24) / 255.0;
      if (innerAlpha > 0.0) {
        trR = trR * (1.0 - innerAlpha) + ((inner >> 16) & 0xFF) * innerAlpha * attenuationFactor;
        trG = trG * (1.0 - innerAlpha) + ((inner >> 8) & 0xFF) * innerAlpha * attenuationFactor;
        trB = trB * (1.0 - innerAlpha) + (inner & 0xFF) * innerAlpha * attenuationFactor;
      }
    }

    // ---- rim: darker band plus a glint streak on the lit side ----
    double rimDark = 1.0 - glass.getRimDarkness() * rimw;
    trR *= rimDark;
    trG *= rimDark;
    trB *= rimDark;
    if (glass.getRimGlint() > 0.0) {
      double ang = qx * glintX + qy * glintY;
      double gl = ang > 0.0 ? Math.pow(ang, 7.0) : 0.0;
      double ge = clamp01((0.42 - cosI) / 0.30);
      double gw = glass.getRimGlint() * gl * ge;
      trR += (0.80 * 255.0 * attenuationFactor - trR) * gw;
      trG += (0.97 * 255.0 * attenuationFactor - trG) * gw;
      trB += (0.93 * 255.0 * attenuationFactor - trB) * gw;
    }

    double cR = reflR * fres + trR * (1.0 - fres);
    double cG = reflG * fres + trG * (1.0 - fres);
    double cB = reflB * fres + trB * (1.0 - fres);

    // ---- brightness profile and a slight tint ----
    {
      double su = smooth01((h - 0.62) / 0.38);
      double sl = smooth01((-h - 0.60) / 0.32);
      double sb = smooth01((-h - 0.18) / 0.30);
      double kb =
          (h >= 0.0) ? (0.88 - topDarkening * su) : ((0.88 + 0.12 * sb) * (1.0 - 0.42 * sl));
      double blend = clamp01((h + 0.15) / 0.30);
      cR *= kb * (1.0 - 0.03 * blend);
      cG *= kb * (1.0 - 0.01 * blend);
      cB *= kb * (1.0 + 0.02 * blend);
    }

    // ---- star glints: bright core, soft halo and four spikes at the light reflection ----
    double starR = 0.0;
    double starG = 0.0;
    double starB = 0.0;
    if (starAmount > 0.0) {
      double vx = ox - cx;
      double vy = oy - cy;
      double vz = oz - cz;
      double vl = Math.sqrt(vx * vx + vy * vy + vz * vz);
      vx /= vl;
      vy /= vl;
      vz /= vl;
      for (int i = 0; i < lightCount; i++) {
        Light light = (Light) lights.get(i);
        if (light instanceof MuratAmbientLight) continue;
        LightProperties.getLightProperties(light, artCenter, artLightProps);
        double lx = artLightProps.direction.x;
        double ly = artLightProps.direction.y;
        double lz = artLightProps.direction.z;
        double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
        if (ll < 1e-12) continue;
        lx /= ll;
        ly /= ll;
        lz /= ll;
        double facing = smooth01((lx * vx + ly * vy + lz * vz + 0.5) / 0.5);
        if (facing <= 0.0) continue;
        double hx2 = lx + vx;
        double hy2 = ly + vy;
        double hz2 = lz + vz;
        double hl = Math.sqrt(hx2 * hx2 + hy2 * hy2 + hz2 * hz2);
        if (hl < 1e-9) continue;
        hx2 /= hl;
        hy2 /= hl;
        hz2 /= hl;
        // The main glint sits a little outside the true mirror point, the second one is the
        // fainter reflection on the opposite side of the ball.
        double gx1 = 1.2 * (hx2 * rx + hy2 * ry + hz2 * rz);
        double gy1 = 1.2 * (hx2 * ux + hy2 * uy + hz2 * uz);
        // Distance attenuation only dims the star a little
        double amount =
            starAmount
                * Math.min(1.0, 0.5 + artLightProps.intensity)
                * facing
                * attenuationFactor
                * 255.0;
        double s = starShape(qx - gx1, qy - gy1) + 0.55 * starShape(qx + 0.68 * gx1, qy + 0.68 * gy1);
        if (s > 0.0) {
          int lc = artLightProps.color;
          starR += amount * s * (((lc >> 16) & 0xFF) / 255.0);
          starG += amount * s * (((lc >> 8) & 0xFF) / 255.0);
          starB += amount * s * ((lc & 0xFF) / 255.0);
        }
      }
    }

    // ---- painted overlay (text, emoji, image) lying on the glass surface ----
    int overlayColor = shadeOverlay(glass, hitPoint, N);
    double overlayAlpha = (overlayColor >>> 24) / 255.0;

    int color = 0xFF000000;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double base = shift == 16 ? cR : (shift == 8 ? cG : cB);
      double star = shift == 16 ? starR : (shift == 8 ? starG : starB);
      double value =
          base * (1.0 - overlayAlpha)
              + ((overlayColor >> shift) & 0xFF) * overlayAlpha * attenuationFactor
              + star
              + ((highlightColor >> shift) & 0xFF) * attenuationFactor;
      color |= ((int) Math.min(255.0, Math.max(0.0, value) + 0.5)) << shift;
    }
    return color;
  }

  /**
   * Inner overlay (text, image) of a GlassTextMaterial ball for one camera ray. The layer is a
   * free plane placed by the innerMatrix of the material (see GlassTextMaterial.sampleInnerLayer).
   * The ray that meets it is the camera ray bent toward the see-through direction by innerLens, so
   * the layer is magnified like the view through the glass. The layer may reach beyond the ball,
   * but only the part behind the entry point of the ball is shown, never a part in front of the
   * glass. Lighting and the glass tint are applied here.
   *
   * @param seeDir see-through direction of this ray (normalized)
   * @param hitPoint entry point of the camera ray on the ball
   * @param radius radius of the ball
   * @return 0xAARRGGBB where the alpha is the final weight of the layer; 0 when the ray does not
   *     meet the layer or nothing is painted there
   */
  private int traceInnerOverlay(
      GlassTextMaterial glass,
      double ox,
      double oy,
      double oz,
      double dx,
      double dy,
      double dz,
      Vector3 seeDir,
      Point3 hitPoint,
      double radius) {

    // Ray direction: the camera ray bent toward the see-through direction
    final double lens = glass.getInnerLens();
    double ex = dx + (seeDir.x - dx) * lens;
    double ey = dy + (seeDir.y - dy) * lens;
    double ez = dz + (seeDir.z - dz) * lens;
    double el = Math.sqrt(ex * ex + ey * ey + ez * ez);
    if (el < 1e-9) {
      return 0;
    }
    innerOrigin.set(ox, oy, oz);
    innerDir.set(ex / el, ey / el, ez / el);

    // Distance from the camera to the entry point: the layer is not drawn in front of the glass
    final double entryX = hitPoint.x - ox;
    final double entryY = hitPoint.y - oy;
    final double entryZ = hitPoint.z - oz;
    final double entry = Math.sqrt(entryX * entryX + entryY * entryY + entryZ * entryZ);

    final int raw = glass.sampleInnerLayer(innerOrigin, innerDir, radius, entry, innerPoint);
    if ((raw >>> 24) == 0) {
      return 0;
    }
    glass.getInnerWorldNormal(innerNormal);
    final int lit = lightOverlayColor(raw, glass.getOverlayAmbient(), innerPoint, innerNormal);
    final double weight = (lit >>> 24) / 255.0 * glass.getInnerOpacity();
    if (weight <= 0.0) {
      return 0;
    }

    // Glass tint for the path from the entry point to the layer
    final double px = innerPoint.x - hitPoint.x;
    final double py = innerPoint.y - hitPoint.y;
    final double pz = innerPoint.z - hitPoint.z;
    final double path = Math.sqrt(px * px + py * py + pz * pz);
    final int r = ColorUtil.clamp((int) (((lit >> 16) & 0xFF) * glass.getArtTint(16, path) + 0.5));
    final int g = ColorUtil.clamp((int) (((lit >> 8) & 0xFF) * glass.getArtTint(8, path) + 0.5));
    final int b = ColorUtil.clamp((int) ((lit & 0xFF) * glass.getArtTint(0, path) + 0.5));
    final int a = (int) (Math.min(1.0, weight) * 255.0 + 0.5);
    return (a << 24) | (r << 16) | (g << 8) | b;
  }

  /**
   * Direction of the see-through ray of a glass ball for a primary ray direction (normalized),
   * using the ball geometry stored in artGeo by traceGlassArt. The primary ray is intersected with
   * the ball again, so it also works for a ray next to the one being shaded.
   *
   * @return false when the ray misses the ball or leaves it at a grazing angle
   */
  private boolean artSeeDirection(
      double dx, double dy, double dz, GlassMaterial glass, Vector3 out) {
    final double[] g = artGeo;
    final double radius = g[6];
    final double ocx = g[0] - g[3];
    final double ocy = g[1] - g[4];
    final double ocz = g[2] - g[5];
    final double b = ocx * dx + ocy * dy + ocz * dz;
    final double c = ocx * ocx + ocy * ocy + ocz * ocz - radius * radius;
    final double disc = b * b - c;
    if (disc <= 0.0) return false;
    final double t = -b - Math.sqrt(disc);
    if (t <= 0.0) return false;
    final double nx = (ocx + dx * t) / radius;
    final double ny = (ocy + dy * t) / radius;
    final double nz = (ocz + dz * t) / radius;
    final double cosI = -(dx * nx + dy * ny + dz * nz);
    if (cosI <= 1e-6) return false;
    final double dForward = dx * g[7] + dy * g[8] + dz * g[9];
    if (dForward < 1e-6) return false;
    final double sx = (dx * g[10] + dy * g[11] + dz * g[12]) / dForward;
    final double sy = (dx * g[13] + dy * g[14] + dz * g[15]) / dForward;
    final double qx = nx * g[10] + ny * g[11] + nz * g[12];
    final double qy = nx * g[13] + ny * g[14] + nz * g[15];
    final double h = ny;
    final double r2 = qx * qx + qy * qy;
    final double nx2 = qx * qx;
    final double lh = h < 0.0 ? -h : 0.0;
    final double ws = Math.sqrt(lh);
    double mm = glass.getMagnify();
    final double bl = smooth01(lh / 0.15);
    mm = (mm + (glass.getLowerMagnify() - mm) * bl) * (1.0 - glass.getBarrel() * r2);
    final double hxs = sx * mm * (1.0 + glass.getEdgeSqueeze() * nx2 * ws);
    final double vys = sy * mm - glass.getBowlCurve() * nx2 * ws;
    double sdx = g[16] + g[10] * hxs + g[19] * vys;
    double sdy = g[17] + g[11] * hxs + g[20] * vys;
    double sdz = g[18] + g[12] * hxs + g[21] * vys;
    final double sdl = Math.sqrt(sdx * sdx + sdy * sdy + sdz * sdz);
    out.set(sdx / sdl, sdy / sdl, sdz / sdl);
    return true;
  }

  /**
   * Size of the pixel footprint inside the ball: how far the see-through direction moves when the
   * primary ray moves by one pixel. Fills artDiffX and artDiffY with the change of the see-through
   * direction over one pixel to the right and one pixel up (center is the direction of the pixel).
   * A neighbor that misses the ball is replaced by the other side.
   *
   * @param half half a pixel, in units of the camera ray direction
   * @return the longer of the two changes, 1.0 when the footprint cannot be measured
   */
  private double artFootprint(
      double dx, double dy, double dz, double half, GlassMaterial glass, Vector3 center) {
    double lenX = artFootprintAxis(dx, dy, dz, camXAxis, half, glass, center, artDiffX);
    double lenY = artFootprintAxis(dx, dy, dz, camYAxis, half, glass, center, artDiffY);
    return Math.max(lenX, lenY);
  }

  private double artFootprintAxis(
      double dx,
      double dy,
      double dz,
      Vector3 axis,
      double half,
      GlassMaterial glass,
      Vector3 center,
      Vector3 diff) {
    boolean plus = false;
    boolean minus = false;
    double ex = dx + axis.x * half;
    double ey = dy + axis.y * half;
    double ez = dz + axis.z * half;
    double el = Math.sqrt(ex * ex + ey * ey + ez * ez);
    if (artSeeDirection(ex / el, ey / el, ez / el, glass, artDirB)) plus = true;
    ex = dx - axis.x * half;
    ey = dy - axis.y * half;
    ez = dz - axis.z * half;
    el = Math.sqrt(ex * ex + ey * ey + ez * ez);
    if (artSeeDirection(ex / el, ey / el, ez / el, glass, artDirC)) minus = true;
    if (plus && minus) {
      diff.set(artDirB.x - artDirC.x, artDirB.y - artDirC.y, artDirB.z - artDirC.z);
    } else if (plus) {
      diff.set(
          2.0 * (artDirB.x - center.x), 2.0 * (artDirB.y - center.y), 2.0 * (artDirB.z - center.z));
    } else if (minus) {
      diff.set(
          2.0 * (center.x - artDirC.x), 2.0 * (center.y - artDirC.y), 2.0 * (center.z - artDirC.z));
    } else {
      diff.set(0.0, 0.0, 0.0);
      return 1.0;
    }
    return Math.sqrt(diff.x * diff.x + diff.y * diff.y + diff.z * diff.z);
  }

  /**
   * Brightness (0..1+) of a star glint at an offset from its center, in units of the ball radius:
   * a tight core, a soft halo and four thin spikes (the diagonal ones are weaker).
   */
  private static double starShape(double ox, double oy) {
    double dd = ox * ox + oy * oy;
    if (dd > 0.0144) { // 0.12 radius: beyond the spikes and the halo
      return 0.0;
    }
    double value = 1.2 * Math.exp(-dd / (2.0 * 0.010 * 0.010));
    value += 0.30 * Math.exp(-dd / (2.0 * 0.045 * 0.045));
    final double length = 0.11;
    final double sigma2 = 2.0 * 0.0045 * 0.0045;
    // axis aligned spikes
    double ax = Math.abs(ox);
    double ay = Math.abs(oy);
    if (ax < length) {
      double t = 1.0 - ax / length;
      value += 0.9 * t * t * Math.exp(-(oy * oy) / sigma2);
    }
    if (ay < length) {
      double t = 1.0 - ay / length;
      value += 0.9 * t * t * Math.exp(-(ox * ox) / sigma2);
    }
    // diagonal spikes
    final double inv = 0.70710678118654752;
    double along1 = (ox + oy) * inv;
    double perp1 = (oy - ox) * inv;
    double along2 = (ox - oy) * inv;
    double perp2 = (oy + ox) * inv;
    if (Math.abs(along1) < length) {
      double t = 1.0 - Math.abs(along1) / length;
      value += 0.45 * t * t * Math.exp(-(perp1 * perp1) / sigma2);
    }
    if (Math.abs(along2) < length) {
      double t = 1.0 - Math.abs(along2) / length;
      value += 0.45 * t * t * Math.exp(-(perp2 * perp2) / sigma2);
    }
    return value;
  }

  /**
   * Shades one side of a soap film. Child colors come back multiplied by their average weight, so
   * each channel is rescaled to its own film reflectance.
   */
  private int traceBubble(
      Ray ray, int depth, double attenuationFactor, EMShape shape, SoapBubbleMaterial bubble) {

    Point3 hitPoint = hitPointStack[depth];
    Vector3 N = correctedNormalStack[depth];
    Ray childRay = rayStack[depth];

    // Read everything from the incoming ray first: it may be the same object as childRay.
    Vector3 D = ray.getDirection();
    double dx = D.x;
    double dy = D.y;
    double dz = D.z;
    double energy = ray.getEnergy();

    boolean entering = D.dot(rawNormalStack[depth]) < 0;
    N.set(rawNormalStack[depth]);
    if (!entering) {
      N.negate();
    }

    int highlightColor =
        entering ? calculateDirectLighting(hitPoint, N, bubble, ray, shape, false) : BLACK;

    double cosI = Math.min(1.0, -(dx * N.x + dy * N.y + dz * N.z));
    double film = bubble.getFilmThickness(hitPoint);
    double red = bubble.getFilmReflectance(film, cosI, 16);
    double green = bubble.getFilmReflectance(film, cosI, 8);
    double blue = bubble.getFilmReflectance(film, cosI, 0);
    double average = (red + green + blue) / 3.0;

    Vector3 reflectDir = reflectDirStack[depth];
    reflectDir.x = dx + 2.0 * cosI * N.x;
    reflectDir.y = dy + 2.0 * cosI * N.y;
    reflectDir.z = dz + 2.0 * cosI * N.z;
    reflectDir.normalize();

    Vector3 throughDir = refractDirStack[depth];
    throughDir.x = dx;
    throughDir.y = dy;
    throughDir.z = dz;

    double bias = shape.getShadowBias();

    int reflected = BLACK;
    if (camera.isReflective() && shape.isReflective()) {
      offsetVectorStack[depth].set(N).multiply(bias);
      offsetPointStack[depth].set(hitPoint).add(offsetVectorStack[depth]);
      childRay.set(offsetPointStack[depth], reflectDir, energy);
      reflected = traceGlassChild(childRay, depth, attenuationFactor * average);
    }

    offsetVectorStack[depth].set(N).multiply(-bias);
    offsetPointStack[depth].set(hitPoint).add(offsetVectorStack[depth]);
    childRay.set(offsetPointStack[depth], throughDir, energy);
    int through = traceGlassChild(childRay, depth, attenuationFactor * (1.0 - average));

    int color = 0xFF000000;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double weight = shift == 16 ? red : (shift == 8 ? green : blue);
      double value =
          255.0 * bubble.getGlow() * weight * attenuationFactor
              + ((highlightColor >> shift) & 0xFF) * attenuationFactor;
      if (average > 0.0) {
        value += ((reflected >> shift) & 0xFF) * weight / average;
      }
      if (average < 1.0) {
        value += ((through >> shift) & 0xFF) * (1.0 - weight) / (1.0 - average);
      }
      color |= ((int) Math.min(255.0, value + 0.5)) << shift;
    }
    return color;
  }

  /** Returns the overlay color lit by the scene lights, alpha unchanged. */
  private int shadeOverlay(PureDielectricMaterial glass, Point3 point, Vector3 normal) {
    int color = glass.getOverlayColor(point, normal);
    return lightOverlayColor(color, glass.getOverlayAmbient(), point, normal);
  }

  /**
   * Lights an unlit overlay color: the share of the color that does not depend on the lights is
   * ambient, the rest follows the scene lights. The alpha is unchanged.
   */
  private int lightOverlayColor(int color, double ambient, Point3 point, Vector3 normal) {
    if ((color >>> 24) == 0) {
      return 0;
    }

    double diffuse = 0.0;
    java.util.List lights = scene.getLights();
    int lightCount = lights.size();
    for (int i = 0; i < lightCount; i++) {
      Light light = (Light) lights.get(i);
      if (light instanceof MuratAmbientLight) continue;

      LightProperties.getLightProperties(light, point, lightPropsScratch);
      // Both faces of the glass are lit, so the sign of the normal does not matter.
      diffuse += Math.abs(normal.dot(lightPropsScratch.direction)) * lightPropsScratch.intensity;
    }

    double factor = ambient + (1.0 - ambient) * Math.min(1.0, diffuse);
    return (color & 0xFF000000) | (ColorUtil.multiplyDouble(color, factor) & 0x00FFFFFF);
  }

  /**
   * Pure glass variant of traceGlassChild. A ray that runs out of recursion budget (the camera
   * depth: maxRecursionDepth + extraDepth) while bouncing inside glass is still light that is
   * trapped in the glass, so instead of black it returns a dim version of the glass tint. The
   * tint is clear (white) mixed with glassColor by its alpha, so a faint glass stays faint.
   */
  private int traceGlassChild(
      Ray childRay, int depth, double weight, PureDielectricMaterial glass) {
    if (weight < Ray.MIN_ATTENUATION) {
      return BLACK;
    }
    if (depth >= camera.getEffectiveMaxRecursionDepth() || depth + 1 >= hitPointStack.length) {
      if (camera.isUseBackgroundColor()) {
        return ColorUtil.multiplyDouble(backgroundColorPacked, weight);
      }
      int gc = glass.getGlassColor();
      double strength = ((gc >>> 24) & 0xFF) / 255.0;
      double k = weight * glass.getTrappedLightLevel();
      int r = (int) ((255.0 * (1.0 - strength) + ((gc >> 16) & 0xFF) * strength) * k);
      int g = (int) ((255.0 * (1.0 - strength) + ((gc >> 8) & 0xFF) * strength) * k);
      int b = (int) ((255.0 * (1.0 - strength) + (gc & 0xFF) * strength) * k);
      return 0xFF000000 | (ColorUtil.clamp(r) << 16) | (ColorUtil.clamp(g) << 8) | ColorUtil.clamp(b);
    }
    return traceRay(childRay, depth + 1, weight);
  }

  /** Traces a secondary glass ray without exceeding the recursion limit or the stack size. */
  private int traceGlassChild(Ray childRay, int depth, double weight) {
    if (weight < Ray.MIN_ATTENUATION) {
      return BLACK;
    }
    if (depth >= camera.getEffectiveMaxRecursionDepth() || depth + 1 >= hitPointStack.length) {
      return camera.isUseBackgroundColor()
          ? ColorUtil.multiplyDouble(backgroundColorPacked, weight)
          : BLACK;
    }
    return traceRay(childRay, depth + 1, weight);
  }

  // =========================================================================
  // GLASS BALL CAUSTIC (shadow ring, focused spot, contact shadow)
  // =========================================================================

  /**
   * Collects the shapes whose material is a GlassMaterial with causticStrength above 0, with the
   * center and radius of each ball in world units. Called once per renderRows call, so animated
   * transforms are picked up for every frame. A shape is only used when a ray from far away
   * through its transform center hits it, which is true for spheres.
   */
  private void prepareGlassCasters() {
    glassCasterCount = 0;
    if (scene == null) return;
    java.util.List<EMShape> shapes = scene.getShapes();
    int size = shapes.size();
    int found = 0;
    for (int i = 0; i < size; i++) {
      EMShape sh = shapes.get(i);
      if (sh instanceof Sphere
          && sh.getMaterial() instanceof GlassMaterial
          && ((GlassMaterial) sh.getMaterial()).getCausticStrength() > 0.0
          && sh.isShadowEnable()
          && sh.isVisible()) {
        found++;
      }
    }
    if (found == 0) return;
    if (glassCasters.length < found) {
      glassCasters = new EMShape[found];
      glassCasterMaterials = new GlassMaterial[found];
      glassCasterGeo = new double[found * 4];
    }
    Point3 probeOrigin = new Point3();
    Vector3 probeDir = new Vector3(0.0, 0.0, -1.0);
    Ray probeRay = new Ray();
    Intersection probeHit = new Intersection();
    for (int i = 0; i < size; i++) {
      EMShape sh = shapes.get(i);
      if (!(sh instanceof Sphere) || !(sh.getMaterial() instanceof GlassMaterial)) continue;
      GlassMaterial gm = (GlassMaterial) sh.getMaterial();
      if (gm.getCausticStrength() <= 0.0 || !sh.isShadowEnable() || !sh.isVisible()) continue;
      Matrix4 tm = sh.getTransform();
      double cx = tm.get(0, 3);
      double cy = tm.get(1, 3);
      double cz = tm.get(2, 3);
      probeOrigin.set(cx, cy, cz + 1.0e4);
      probeRay.set(probeOrigin, probeDir, 1.0);
      probeHit.reset();
      if (!sh.intersect(probeRay, probeHit)) continue;
      double radius = 1.0e4 - probeHit.getDistance();
      if (radius <= 1e-6) continue;
      glassCasters[glassCasterCount] = sh;
      glassCasterMaterials[glassCasterCount] = gm;
      glassCasterGeo[glassCasterCount * 4] = cx;
      glassCasterGeo[glassCasterCount * 4 + 1] = cy;
      glassCasterGeo[glassCasterCount * 4 + 2] = cz;
      glassCasterGeo[glassCasterCount * 4 + 3] = radius;
      glassCasterCount++;
    }
  }

  /**
   * Brightness factor for a surface point lying in or near the shadow of a glass ball: a dark ring
   * near the edge of the shadow, a bright focused spot in the middle, a thin light fringe just
   * outside the shadow, and a dark contact shadow close to the ball. The spot is sharpest when
   * the point is about 1.5 radii from the ball center along the light direction (the focus of a
   * glass sphere) and gets wider and weaker away from it. Returns 1.0 when nothing applies.
   *
   * @param p the surface point
   * @param n the surface normal, facing the viewer
   * @param hitShape the shape that was hit, never a glass ball itself
   */
  private double glassCausticFactor(Point3 p, Vector3 n, EMShape hitShape) {
    double total = 1.0;
    for (int ci = 0; ci < glassCasterCount; ci++) {
      if (glassCasters[ci] == hitShape) continue;
      GlassMaterial gm = glassCasterMaterials[ci];
      final double cx = glassCasterGeo[ci * 4];
      final double cy = glassCasterGeo[ci * 4 + 1];
      final double cz = glassCasterGeo[ci * 4 + 2];
      final double radius = glassCasterGeo[ci * 4 + 3];
      final double vx = cx - p.x;
      final double vy = cy - p.y;
      final double vz = cz - p.z;
      final double vv = vx * vx + vy * vy + vz * vz;
      final double centerDist = Math.sqrt(vv);
      if (centerDist <= radius) continue; // inside the ball: not a surface the ball shades
      final double darkness = gm.getShadowDarkness();
      final double strength = gm.getCausticStrength();

      double factor = 1.0;

      // ---- contact shadow: the ball hides part of the sky from nearby surfaces ----
      double gap = (centerDist - radius) / radius;
      if (gap < 0.45 && darkness > 0.0) {
        double facing = (vx * n.x + vy * n.y + vz * n.z) / centerDist;
        if (facing > 0.0) {
          double occ = 1.0 - gap / 0.45;
          occ = occ * occ * Math.min(1.0, facing * 1.5);
          factor *= 1.0 - 0.75 * darkness * occ;
        }
      }

      // ---- shadow ring, focused spot, light fringe: averaged over the lights ----
      java.util.List lights = scene.getLights();
      int lightCount = lights.size();
      double weightSum = 0.0;
      double lightFactor = 0.0;
      for (int li = 0; li < lightCount; li++) {
        Light light = (Light) lights.get(li);
        if (light instanceof MuratAmbientLight) continue;
        LightProperties.getLightProperties(light, p, causticLightProps);
        double intensity = causticLightProps.intensity;
        if (intensity <= 0.0) continue;
        double lx = causticLightProps.direction.x;
        double ly = causticLightProps.direction.y;
        double lz = causticLightProps.direction.z;
        double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
        if (ll < 1e-12) continue;
        lx /= ll;
        ly /= ll;
        lz /= ll;
        weightSum += intensity;
        double along = vx * lx + vy * ly + vz * lz; // distance to the closest approach
        if (along <= 0.0) {
          lightFactor += intensity;
          continue;
        }
        Point3 lightPos = light.getPosition();
        if (lightPos != null && lightPos.distance(p) < along - radius) {
          lightFactor += intensity; // the light sits between the surface and the ball
          continue;
        }
        double b2 = vv - along * along;
        double s = Math.sqrt(Math.max(0.0, b2)) / radius;
        double f;
        if (s < 1.0) {
          double tr = along / radius;
          double defocus = Math.abs(tr - 1.5);
          double w = gm.getCausticSize() * (1.0 + 1.6 * defocus);
          if (w > 0.95) w = 0.95;
          double sharp = gm.getCausticSize() / w;
          double q = s / w;
          double spot = strength * 3.0 * sharp * sharp * Math.exp(-1.2 * q * q);
          double ring = smooth01((s - 0.5) / 0.45);
          double body = 1.0 - darkness * (0.35 + 0.65 * ring);
          f = body + spot;
        } else if (s < 1.08) {
          double t = 1.0 - (s - 1.0) / 0.08;
          f = 1.0 + 0.30 * strength * t * t;
        } else {
          f = 1.0;
        }
        lightFactor += intensity * f;
      }
      if (weightSum > 0.0) {
        factor *= lightFactor / weightSum;
      }
      total *= factor;
    }
    return total;
  }

  /** True when the shape is one of the glass balls collected by prepareGlassCasters(). */
  private boolean isGlassCaster(EMShape shape) {
    for (int i = 0; i < glassCasterCount; i++) {
      if (glassCasters[i] == shape) return true;
    }
    return false;
  }

  /** Scales the RGB channels of a color by any positive factor (also above 1), keeps the alpha. */
  private static int scaleBrightness(int color, double factor) {
    if (factor == 1.0) return color;
    if (factor <= 0.0) return color & 0xFF000000;
    int r = (int) (((color >> 16) & 0xFF) * factor + 0.5);
    int g = (int) (((color >> 8) & 0xFF) * factor + 0.5);
    int b = (int) ((color & 0xFF) * factor + 0.5);
    if (r > 255) r = 255;
    if (g > 255) g = 255;
    if (b > 255) b = 255;
    return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
  }

  // =========================================================================
  // HELPER METHODS
  // =========================================================================

  private double calculateVolumeDistance(
      Ray ray, Vector3 entryNormal, Point3 hitPoint, EMShape shape) {
    volumeOffsetScratch.set(ray.getDirection()).multiply(Ray.BIAS);
    volumeExitOriginScratch.set(hitPoint).add(volumeOffsetScratch);

    volumeOffsetScratch.set(entryNormal).multiply(Ray.BIAS);
    volumeExitOriginScratch.add(volumeOffsetScratch);

    volumeExitRayScratch.set(volumeExitOriginScratch, ray.getDirection(), ray.getEnergy());
    volumeExitIntersectionScratch.reset();

    if (shape.intersect(volumeExitRayScratch, volumeExitIntersectionScratch)) {
      double distance = volumeExitIntersectionScratch.getDistance();

      if (distance > Ray.EPSILON) {
        Vector3 exitHitNormal = volumeExitIntersectionScratch.getNormal();
        double alignment = entryNormal.dot(exitHitNormal);

        if (alignment > 0.95) {
          return 0.5;
        }

        return distance + Ray.BIAS;
      }
    }

    return 0.5; // fallback
  }

  /**
   * Decides whether a reflection ray should be spawned for the given material/shape combination,
   * based on camera/shape reflective flags and the material's reflectivity coefficient.
   */
  private boolean shouldCalculateReflections(Material material, EMShape shape) {
    if (!camera.isReflective() || !shape.isReflective()) {
      return false;
    }
    return material.getReflectivity() > Ray.EPSILON;
  }

  /**
   * Decides whether a refraction ray should be spawned for the given material/shape combination,
   * based on camera/shape refractive flags and the material's transparency coefficient.
   */
  private boolean shouldCalculateRefractions(Material material, EMShape shape) {
    if (!camera.isRefractive() || !shape.isRefractive()) {
      return false;
    }
    return material.getTransparency() > Ray.EPSILON;
  }

  /** Returns whether shadow testing is currently enabled on the camera. */
  private boolean shouldCalculateShadows() {
    return camera.isShadowsEnabled();
  }

  /**
   * Computes the direct lighting contribution (diffuse + specular, per the material's own
   * getColorAt implementation) for every non-ambient light in the scene, applying shadow testing
   * per light.
   */
  private int calculateDirectLighting(
      Point3 point,
      Vector3 normal,
      Material material,
      Ray ray,
      EMShape tracerShape,
      boolean allowShadows) {

    int directLightingColorPacked = 0xFF000000;
    double shadowBias = tracerShape.getShadowBias();

    java.util.List lights = scene.getLights();
    int lightCount = lights.size();

    for (int i = 0; i < lightCount; i++) {
      Light light = (Light) lights.get(i);
      if (light instanceof MuratAmbientLight) continue;

      LightProperties.getLightProperties(light, point, lightPropsScratch);

      if (lightPropsScratch.intensity <= 0.0) continue;

      lightDirScratch.set(lightPropsScratch.direction);

      double distance = Double.POSITIVE_INFINITY;
      Point3 lightPos = light.getPosition();
      if (lightPos != null) {
        distance = lightPos.distance(point);
      }

      shadowOffsetScratch.set(normal).multiply(shadowBias);
      shadowOriginScratch.set(point).add(shadowOffsetScratch);

      int contribution = material.getColorAt(point, normal, light, ray.getOrigin());

      if (!allowShadows || !shouldCalculateShadows()) {
        directLightingColorPacked =
            ColorUtil.addEnergyConserving(directLightingColorPacked, contribution);
      } else {
        EMShape shadowCaster =
            findShadowCaster(shadowOriginScratch, lightDirScratch, distance, tracerShape);

        if (shadowCaster == null) {
          directLightingColorPacked =
              ColorUtil.addEnergyConserving(directLightingColorPacked, contribution);
        } else {
          int shadowedContribution;
          Material casterMaterial = shadowCaster.getMaterial();
          if (casterMaterial instanceof StainedGlassMaterial
              && ((StainedGlassMaterial) casterMaterial).isColoredShadows()) {
            // The light passes through a pane and arrives in the color of that pane. A lead line
            // blocks the light like any other shadow caster.
            StainedGlassMaterial stained = (StainedGlassMaterial) casterMaterial;
            shadowTestRay.pointAtParameter(lastShadowCasterDistance, shadowHitScratch);
            if (stained.isLeadAt(shadowHitScratch)) {
              shadowedContribution =
                  ColorUtil.applyShadowColor(contribution, shadowCaster.getShadowColor());
            } else {
              shadowedContribution =
                  ColorUtil.tint(contribution, stained.getShadowTint(shadowHitScratch));
            }
          } else if (isGlassCaster(shadowCaster)) {
            // The light passes through the glass ball. Its ring, spot and contact shadow are
            // applied to the whole surface color by glassCausticFactor().
            shadowedContribution = contribution;
          } else {
            shadowedContribution =
                ColorUtil.applyShadowColor(contribution, shadowCaster.getShadowColor());
          }
          directLightingColorPacked =
              ColorUtil.addEnergyConserving(directLightingColorPacked, shadowedContribution);
        }
      }
    }
    return directLightingColorPacked;
  }

  /**
   * Finds the closest shape blocking the path from shadowOrigin toward the given light direction,
   * within lightDistance. Returns null if the light is unobstructed.
   */
  private EMShape findShadowCaster(
      Point3 shadowOrigin, Vector3 lightDir, double lightDistance, EMShape currentShape) {
    shadowTestRay.set(shadowOrigin, lightDir, 1.0);

    EMShape closestShape = null;
    double closestDist = Double.POSITIVE_INFINITY;

    java.util.List<EMShape> shapes = scene.getShapes();
    int size = shapes.size();

    for (int i = 0; i < size; i++) {
      EMShape shape = shapes.get(i);

      if (shape == currentShape) continue;
      if (!shape.isShadowOnly() && !shape.isVisible()) continue;
      if (!shape.isShadowEnable()) continue;

      // Use tempIntersectionStack to avoid conflicts with main intersection
      Intersection tempInt = tempIntersectionStack[i % maxDepth];
      tempInt.reset();
      if (shape.intersect(shadowTestRay, tempInt)) {
        double dist = tempInt.getDistance();

        if (dist > Ray.BIAS && dist < closestDist) {
          closestDist = dist;
          closestShape = shape;
        }
      }
    }

    lastShadowCasterDistance = closestDist;
    if (closestShape == null) return null;
    if (lightDistance == Double.POSITIVE_INFINITY) return closestShape;
    if (closestDist < (lightDistance - Ray.BIAS)) return closestShape;

    return null;
  }

  /**
   * Finds the closest shape hit by the given ray across the entire scene.
   *
   * @param ray the ray to test
   * @param outIntersection the intersection result will be stored here
   * @return true if an intersection was found
   */
  private boolean findClosestIntersection(Ray ray, Intersection outIntersection) {
    EMShape closestShape = null;
    double closestDist = Double.POSITIVE_INFINITY;
    boolean found = false;

    java.util.List<EMShape> shapes = scene.getShapes();
    int size = shapes.size();

    for (int i = 0; i < size; i++) {
      EMShape shape = shapes.get(i);
      if (shape == ignoredSelfShape) continue;
      if (!shape.isVisible() && !shape.isShadowOnly()) continue;
      if (shape.isShadowOnly()) continue;

      Intersection tempInt = tempIntersectionStack[i % maxDepth];
      tempInt.reset(); // CRITICAL: Must reset before use
      if (shape.intersect(ray, tempInt)) {
        double dist = tempInt.getDistance();
        if (dist > Ray.EPSILON && dist < closestDist) {
          closestDist = dist;
          closestShape = shape;
          outIntersection.set(tempInt);
          found = true;
        }
      }
    }

    return found;
  }

  /** Returns a string representation of the renderer configuration. */
  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("Renderer Settings {\n");
    sb.append("    width = ").append(width).append(";\n");
    sb.append("    height = ").append(height).append(";\n");
    sb.append("    backgroundColor = ")
        .append(ColorUtil.toColorString(backgroundColorPacked))
        .append(";\n");
    sb.append("}\n");
    return sb.toString();
  }

  // =========================================================================
  // MAIN - EMPTY (not used)
  // =========================================================================

  /**
   * Main method - intentionally left empty. Use TestTracer class for rendering examples.
   *
   * @param args command line arguments (ignored)
   */
  public static void main(String[] args) {
    // This main method is intentionally left empty.
    // Use TestTracer class for rendering examples.
  }
}
