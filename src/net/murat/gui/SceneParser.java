package net.murat.gui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.util.Log;
import java.io.*;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.murat.light.*;
import net.murat.lovert.*;
import net.murat.material.*;
import net.murat.math.*;
import net.murat.shape.*;
import net.murat.tool.*;
import net.murat.util.*;

public class SceneParser {

  private static final String TAG = "SceneParser";

  private final java.util.Map<String, EMShape> shapes =
      new java.util.LinkedHashMap<String, EMShape>();
  private final java.util.Map<String, Light> lights = new java.util.LinkedHashMap<String, Light>();
  private final java.util.List<EMShape> sceneShapes = new java.util.ArrayList<EMShape>();
  private final java.util.List<Light> sceneLights = new java.util.ArrayList<Light>();
  protected final java.util.List<Overlay> overlays = new ArrayList<Overlay>();

  /** Matches "key=value" at the start of a line, with any spacing around '='. */
  private static Pattern ASSIGN_PATTERN =
      Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)\\s*=(?!=)\\s*");

  private Camera camera = new Camera();
  private int bgColor = 0xFF0000FF;

  // Default dimensions (overridable via Renderer Settings block, clamped to limits)
  private int width = 640;
  private int height = 480;

  // Configurable limits. The defaults match settings.txt defaults.
  private int maxWidth = 640;
  private int maxHeight = 480;
  private int maxDepth = 4;
  private int maxSampling = 2;

  // Set to true when camera depth/sampling or renderer dimensions exceed limits
  private boolean limitExceeded = false;

  // Render timing measurement, exposed via getLastRenderTimeMs().
  private long lastRenderTimeMs = 0L;

  private int shapeCounter = 0;

  // Source of the last parsed scene. Extra render threads parse their own copy of it, because
  // shapes, lights and materials keep scratch objects and cannot be shared between threads.
  private String sourceText = null;
  private File sourceFile = null;

  /**
   * Highest render thread count a scene may ask for (maxRenderThreads from settings.txt). A scene
   * that asks for more is aborted, like with maxDepth and maxSampling. Max 8, use with care!
   */
  private int maxRenderThreads = Camera.MAX_RENDER_THREADS;

  // ---- Problem tracking and cancel -------------------------------------------------------
  // The parsers drop blank and comment lines, so a parallel list keeps the original (1-based)
  // line number of every kept line. The first problem found is remembered with the line of the
  // block that holds it.

  /** Original 1-based line numbers of the lines returned by readTextLines/readFileLines. */
  private java.util.List<Integer> keptLineNumbers = new java.util.ArrayList<Integer>();

  /** Original line of the block that is being parsed right now (0 when unknown). */
  private int currentSectionLine = 0;

  private int problemLine = 0;
  private String problemMessage = null;

  /** Set by cancelRender() from any thread. */
  private volatile boolean cancelRequested = false;

  /** The tracer of the single-thread render that is running now, so it can be stopped. */
  private volatile MuratRayTracer activeTracer = null;

  /** Rows handed to a render thread at a time. */
  private static final int RENDER_BAND_ROWS = 8;

  /** Images with fewer pixels than this are always rendered by one thread. */
  private static final int MIN_PIXELS_FOR_THREADS = 20000;

  /** Base directory for resolving relative asset paths (textures, fonts). */
  private static File sBaseDir;

  private final int materlen = "Material".length();

  /** Default constructor. Uses built-in limits: 640x480, depth 4, sampling 2. */
  public SceneParser() {
    this(640, 480, 4, 2);
  }

  /**
   * Constructor with explicit limits, driven by settings.txt values. Values are validated:
   * non-positive inputs fall back to the defaults.
   *
   * @param maxWidth Maximum allowed render width in pixels.
   * @param maxHeight Maximum allowed render height in pixels.
   * @param maxDepth Maximum allowed recursion depth.
   * @param maxSampling Maximum allowed supersampling grid size.
   */
  public SceneParser(int maxWidth, int maxHeight, int maxDepth, int maxSampling) {
    this(maxWidth, maxHeight, maxDepth, maxSampling, Camera.MAX_RENDER_THREADS);
  }

  /**
   * Constructor with explicit limits including the render thread limit, driven by settings.txt
   * values. Non-positive inputs fall back to the defaults; maxRenderThreads is never larger than
   * Camera.MAX_RENDER_THREADS.
   *
   * @param maxWidth Maximum allowed render width in pixels.
   * @param maxHeight Maximum allowed render height in pixels.
   * @param maxDepth Maximum allowed recursion depth.
   * @param maxSampling Maximum allowed supersampling grid size.
   * @param maxRenderThreads Maximum renderThreads value a scene may ask for.
   */
  public SceneParser(
      int maxWidth, int maxHeight, int maxDepth, int maxSampling, int maxRenderThreads) {
    this.maxRenderThreads =
        (maxRenderThreads > 0)
            ? Math.min(maxRenderThreads, Camera.MAX_RENDER_THREADS)
            : Camera.MAX_RENDER_THREADS;
    this.maxWidth = (maxWidth > 0) ? maxWidth : 640;
    this.maxHeight = (maxHeight > 0) ? maxHeight : 480;
    this.maxDepth = (maxDepth > 0) ? maxDepth : 4;
    this.maxSampling = (maxSampling > 0) ? maxSampling : 2;

    camera.setCameraPosition(new Point3(0, 0, 5));
    camera.setLookAt(new Point3(0, 0, 0));
    camera.setUpVector(new Vector3(0, 1, 0));
    camera.setFov(60.0);
    camera.setOrthographic(false);
    camera.setReflective(true);
    camera.setRefractive(true);
    camera.setShadowsEnabled(true);
    camera.setMaxRecursionDepth(3);
    camera.setSupersamplingGrid(1);
    camera.setAnimationPoints(new Point3[] {new Point3(0, 0, 0), new Point3(0, 0, 0)});
  }

  public static void setBaseDir(File dir) {
    sBaseDir = dir;
  }

  public static void setBaseDir(String path) {
    sBaseDir = (path == null) ? null : new File(path);
  }

  // =====================================================================
  // PROBLEM LINE AND CANCEL
  // =====================================================================

  /** Original 1-based line of the first problem found while parsing, or 0 when there was none. */
  public int getProblemLine() {
    return problemLine;
  }

  /** Short description of the first problem found while parsing, or null when there was none. */
  public String getProblemMessage() {
    return problemMessage;
  }

  /**
   * Asks a running render to stop as soon as possible. Safe to call from any thread. The render
   * then returns null and {@link #wasCancelled()} is true.
   */
  public void cancelRender() {
    cancelRequested = true;
    MuratRayTracer t = activeTracer;
    if (t != null) {
      t.cancel();
    }
  }

  /** True when {@link #cancelRender()} was called. */
  public boolean wasCancelled() {
    return cancelRequested;
  }

  /** Remembers the first problem only; later ones are usually follow-up errors. */
  private void noteProblem(String message) {
    if (problemMessage == null) {
      problemMessage = message;
      problemLine = currentSectionLine;
    }
  }

  private static String describeProblem(Exception e) {
    String m = e.getMessage();
    if (m == null || m.isEmpty()) {
      return e.getClass().getSimpleName();
    }
    return m.length() > 120 ? m.substring(0, 120) + "..." : m;
  }

  // =====================================================================
  // ANDROID ENTRY POINTS
  // =====================================================================
  // The desktop version took a File or filename. Android version takes
  // a String (the scene text from MEditor) so it works without filesystem
  // plumbing. A File-based variant is kept for convenience.

  /** Renders scene from a text string (Android primary entry point). */
  public Bitmap renderScene(String text, boolean unusedMarker) throws IOException {
    parseSceneText(text);
    return render(true);
  }

  /** Renders scene from a text string. Returns null on parse/render failure. */
  public Bitmap renderSceneFromText(String text) {
    try {
      parseSceneText(text);
      return render(true);
    } catch (Exception e) {
      Log.e(TAG, "renderSceneFromText error", e);
      return null;
    }
  }

  /** Renders scene from a file path. Kept for completeness. */
  public Bitmap renderScene(String filename) throws IOException {
    parseSceneFile(filename);
    return render(true);
  }

  /** Renders scene from a File. Kept for completeness. */
  public Bitmap renderScene(File file) throws IOException {
    parseSceneFile(file);
    return render(true);
  }

  private void parseSceneFile(String filename) throws IOException {
    parseSceneFile(new File(filename));
  }

  private void parseSceneFile(File file) throws IOException {
    sourceText = null;
    sourceFile = file;
    shapes.clear();
    lights.clear();
    sceneShapes.clear();
    sceneLights.clear();
    overlays.clear();
    shapeCounter = 0;
    limitExceeded = false;
    problemLine = 0;
    problemMessage = null;
    currentSectionLine = 0;

    java.util.List<String> lines = readFileLines(file);
    parseSections(lines);
    buildScene();
  }

  private void parseSceneText(String text) throws IOException {
    sourceText = text;
    sourceFile = null;
    shapes.clear();
    lights.clear();
    sceneShapes.clear();
    sceneLights.clear();
    overlays.clear();
    shapeCounter = 0;
    limitExceeded = false;
    problemLine = 0;
    problemMessage = null;
    currentSectionLine = 0;

    java.util.List<String> lines = readTextLines(text);
    parseSections(lines);
    buildScene();
  }

  private java.util.List<String> readFileLines(File file) throws IOException {
    java.util.List<String> lines = new java.util.ArrayList<String>();
    keptLineNumbers = new java.util.ArrayList<Integer>();
    try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
      String line;
      int lineNo = 0;
      while ((line = reader.readLine()) != null) {
        lineNo++;
        line = line.trim();
        if (!line.isEmpty() && !line.startsWith("//") && !line.startsWith("#")) {
          // lines.add(line);
          lines.add(normalizeAssignment(line));
          keptLineNumbers.add(Integer.valueOf(lineNo));
        }
      }
    }
    return lines;
  }

  private java.util.List<String> readTextLines(String text) throws IOException {
    java.util.List<String> lines = new java.util.ArrayList<String>();
    keptLineNumbers = new java.util.ArrayList<Integer>();
    try (BufferedReader reader = new BufferedReader(new StringReader(text))) {
      String line;
      int lineNo = 0;
      while ((line = reader.readLine()) != null) {
        lineNo++;
        line = line.trim();
        if (!line.isEmpty() && !line.startsWith("//") && !line.startsWith("#")) {
          // lines.add(line);
          lines.add(normalizeAssignment(line));
          keptLineNumbers.add(Integer.valueOf(lineNo));
        }
      }
    }
    return lines;
  }

  /** Normalizes "key=value" to "key = value" so the parsers accept any spacing around '='. */
  private static String normalizeAssignment(String line) {
    Matcher m = ASSIGN_PATTERN.matcher(line);
    if (m.find()) {
      return m.group(1) + " = " + line.substring(m.end());
    }
    return line;
  }

  // =====================================================================
  // SECTION DETECTION
  // =====================================================================

  private boolean isSectionStart(String line) {
    if (line.startsWith("Camera")) return true;
    if (line.startsWith("Renderer Settings")) return true;
    if (line.contains("Light") && line.endsWith("{")) return true;
    if (Utilities.isShapeLine(line)) return true;
    if (Utilities.isOverlayLine(line)) return true;
    return false;
  }

  private void parseSection(String content) {
    String firstLine = content.split("\n")[0].trim();

    if (firstLine.startsWith("Camera")) {
      parseCamera(content);
    } else if (firstLine.startsWith("Renderer Settings")) {
      parseRenderer(content);
    } else if (firstLine.contains("Light")) {
      parseLight(content);
    } else if (Utilities.isShapeLine(firstLine)) {
      parseShape(content);
    } else if (firstLine.startsWith("Overlay")) {
      parseOverlay(content);
    }
  }

  // =====================================================================
  // CAMERA PARSER
  // =====================================================================

  private void parseCamera(String content) {
    try {
      Point3 position = Utilities.parsePoint3(content, "position");
      Point3 lookAt = Utilities.parsePoint3(content, "lookAt");
      Vector3 upVector = Utilities.parseVector3(content, "upVector");
      double fov = Utilities.parseDouble(content, "fov");
      boolean orthographic = Utilities.parseBoolean(content, "orthographic");
      int maxRecursionDepth = Utilities.parseInt(content, "maxRecursionDepth");
      int ssg = Utilities.parseInt(content, "ssGridCount");
      Point3 a1p = Utilities.parsePoint3(content, "firstAnimationPoint");
      Point3 a2p = Utilities.parsePoint3(content, "secondAnimationPoint");
      boolean reflective = Utilities.parseBoolean(content, "reflective");
      boolean refractive = Utilities.parseBoolean(content, "refractive");
      boolean shadowsEnabled = Utilities.parseBoolean(content, "shadowsEnabled");
      boolean selfShadowsEnabled = Utilities.parseBoolean(content, "selfShadowsEnabled");
      boolean useBackgroundColor = Utilities.parseBoolean(content, "useBackgroundColor");

      // Abort render if depth or sampling exceeds the configured limits.
      if (maxRecursionDepth > maxDepth) {
        Log.e(
            TAG,
            "maxRecursionDepth "
                + maxRecursionDepth
                + " exceeds limit "
                + maxDepth
                + ". Render aborted.");
        limitExceeded = true;
        width = 0;
        height = 0;
        return;
      }
      if (ssg > maxSampling) {
        Log.e(TAG, "ssGridCount " + ssg + " exceeds limit " + maxSampling + ". Render aborted.");
        limitExceeded = true;
        width = 0;
        height = 0;
        return;
      }

      // A missing renderThreads line parses as 0 and means one thread.
      int sceneThreads = Utilities.parseInt(content, "renderThreads");
      if (sceneThreads > maxRenderThreads) {
        Log.e(
            TAG,
            "renderThreads "
                + sceneThreads
                + " exceeds limit "
                + maxRenderThreads
                + ". Render aborted.");
        limitExceeded = true;
        width = 0;
        height = 0;
        return;
      }

      camera.setCameraPosition(position);
      camera.setLookAt(lookAt);
      camera.setUpVector(upVector);
      camera.setFov(fov);
      camera.setOrthographic(orthographic);
      camera.setMaxRecursionDepth(maxRecursionDepth);
      camera.setSupersamplingGrid(ssg);
      camera.setExtraDepth(Utilities.parseInt(content, "extraDepth"));
      camera.setExtraSampling(Utilities.parseInt(content, "extraSampling"));
      camera.setRenderThreads(sceneThreads);
      camera.setAnimationPoints(new Point3[] {a1p, a2p});
      camera.setReflective(reflective);
      camera.setRefractive(refractive);
      camera.setShadowsEnabled(shadowsEnabled);
      camera.setSelfShadowsEnabled(selfShadowsEnabled);
      camera.setUseBackgroundColor(useBackgroundColor);

    } catch (Exception e) {
      Log.e(TAG, "Camera parse error: " + e.getMessage(), e);
      noteProblem("Camera: " + describeProblem(e));
    }
  }

  // =====================================================================
  // RENDERER PARSER
  // =====================================================================

  private void parseRenderer(String content) {
    try {
      if (limitExceeded) {
        width = 0;
        height = 0;
        return;
      }

      int parsedWidth = Utilities.parseInt(content, "width");
      int parsedHeight = Utilities.parseInt(content, "height");

      // Reject oversized renders: mark as invalid so render() returns null
      // and the caller can surface a Toast notification.
      if (parsedWidth > maxWidth || parsedHeight > maxHeight) {
        Log.e(
            TAG,
            "Renderer size "
                + parsedWidth
                + "x"
                + parsedHeight
                + " exceeds limit "
                + maxWidth
                + "x"
                + maxHeight
                + ". Render aborted.");
        limitExceeded = true;
        width = 0;
        height = 0;
      } else if (parsedWidth <= 0 || parsedHeight <= 0) {
        Log.e(
            TAG, "Invalid renderer size " + parsedWidth + "x" + parsedHeight + ". Render aborted.");
        width = 0;
        height = 0;
      } else {
        width = parsedWidth;
        height = parsedHeight;
      }

      bgColor = Utilities.parseColor(content, "backgroundColor");

      Log.d(TAG, "Renderer parsed: " + width + "x" + height);
    } catch (Exception e) {
      Log.e(TAG, "Renderer parse error: " + e.getMessage(), e);
      noteProblem("Renderer: " + describeProblem(e));
    }
  }

  /**
   * Renders the CURRENT in-memory scene with one thread. The animation code changes shapes,
   * lights and camera between frames, so it must keep using this single-threaded path.
   */
  private Bitmap render() {
    return render(false);
  }

  /**
   * Renders the current scene.
   *
   * @param allowParallel true to let the number of threads asked by the scene camera
   *     (renderThreads) render different bands of rows. The extra threads work on their own copy
   *     of the scene parsed from the same text, so this must only be used when the in-memory scene
   *     still equals the parsed text.
   */
  private Bitmap render(boolean allowParallel) {
    // Render is aborted when the requested size is invalid or exceeds the
    // configured limits. Returning null lets the caller surface a Toast.
    if (width <= 0 || height <= 0 || limitExceeded) {
      Log.e(TAG, "Render aborted: invalid size " + width + "x" + height + " or limit exceeded.");
      lastRenderTimeMs = 0L;
      return null;
    }

    try {
      long startTime = System.currentTimeMillis();

      Bitmap result = null;

      final int threads = allowParallel ? effectiveRenderThreads() : 1;
      if (threads > 1) {
        try {
          result = renderParallel(threads);
          if (cancelRequested) {
            Log.d(TAG, "Render cancelled.");
            lastRenderTimeMs = 0L;
            return null;
          }
        } catch (Exception e) {
          if (cancelRequested) {
            lastRenderTimeMs = 0L;
            return null;
          }
          Log.e(TAG, "Parallel render failed, using one thread: " + e.getMessage(), e);
          result = null;
        } catch (OutOfMemoryError e) {
          Log.e(TAG, "Parallel render ran out of memory, using one thread.");
          result = null;
        }
      }

      if (result == null) {
        Scene scene = new Scene();

        Log.d(TAG, "Adding " + sceneShapes.size() + " shapes to scene");
        for (EMShape shape : sceneShapes) {
          scene.addShape(shape);
          Log.d(TAG, "Added to scene: " + shape.getClass().getSimpleName());
        }

        Log.d(TAG, "Adding " + sceneLights.size() + " lights to scene");
        for (Light light : sceneLights) {
          scene.addLight(light);
        }

        MuratRayTracer tracer = new MuratRayTracer(scene, width, height, bgColor);
        tracer.recreateStacks(maxDepth);
        tracer.setCamera(camera);

        Log.d(TAG, "Starting render...");
        activeTracer = tracer;
        if (cancelRequested) {
          tracer.cancel();
        }
        try {
          result = tracer.render();
        } finally {
          activeTracer = null;
        }
        if (cancelRequested) {
          Log.d(TAG, "Render cancelled.");
          lastRenderTimeMs = 0L;
          return null;
        }
      }

      final int osize = overlays.size();
      if (osize > 0) {
        Canvas overlayCanvas = new Canvas(result);
        for (int i = 0; i < osize; i++) {
          Overlay o = overlays.get(i);
          if (o == null) continue;
          o.draw(overlayCanvas, width, height);
        }
      }

      lastRenderTimeMs = System.currentTimeMillis() - startTime;
      Log.d(TAG, "Render completed in " + lastRenderTimeMs + " ms");

      return result;
    } catch (Exception e) {
      Log.e(TAG, "Render error: " + e.getMessage(), e);
      lastRenderTimeMs = 0L;
      return null;
    }
  }

  // =====================================================================
  // MULTI-THREADED RENDERING
  // =====================================================================
  // Shapes, lights and materials keep scratch objects (GC-free design), so one scene object
  // graph can never be shared between threads. Every extra thread therefore parses its own copy
  // of the scene text and renders with its own tracer. Threads take bands of rows from a shared
  // counter and write them into one pixel array, so the picture is identical to a
  // single-threaded render.

  /** Returns the highest renderThreads value a scene may ask for. */
  public int getMaxRenderThreads() {
    return maxRenderThreads;
  }

  /**
   * Number of threads for the renderScene methods: the renderThreads value of the scene camera
   * (default 1), limited by maxRenderThreads. Small images are always rendered by one thread.
   */
  private int effectiveRenderThreads() {
    int t = Math.min(camera.getRenderThreads(), maxRenderThreads);
    if (height < 2 * RENDER_BAND_ROWS || (long) width * height < MIN_PIXELS_FOR_THREADS) {
      t = 1;
    }
    return Math.max(1, Math.min(t, Camera.MAX_RENDER_THREADS));
  }

  /**
   * Renders the scene with the given number of threads. The calling thread is worker 0 and uses
   * the scene of this parser; every other worker parses its own copy first.
   *
   * @return the finished bitmap (without overlays), or null when the scene text is not available
   * @throws Exception when a worker failed while rendering, so the caller can render again with
   *     one thread
   */
  private Bitmap renderParallel(int threads) throws Exception {
    if (sourceText == null && sourceFile == null) {
      return null;
    }

    final int w = width;
    final int h = height;
    final int[] pixels = new int[w * h];
    final java.util.concurrent.atomic.AtomicInteger nextRow =
        new java.util.concurrent.atomic.AtomicInteger(0);
    final Throwable[] failure = new Throwable[1];
    final SceneParser owner = this;

    Thread[] workers = new Thread[threads];
    for (int i = 1; i < threads; i++) {
      workers[i] =
          new Thread() {
            @Override
            public void run() {
              try {
                SceneParser copy =
                    new SceneParser(maxWidth, maxHeight, maxDepth, maxSampling, maxRenderThreads);
                try {
                  if (sourceText != null) {
                    copy.parseSceneText(sourceText);
                  } else {
                    copy.parseSceneFile(sourceFile);
                  }
                } catch (Throwable t) {
                  // No copy, no work: the other workers will take over the rows.
                  Log.e(TAG, "Render thread could not parse its scene copy: " + t.getMessage());
                  return;
                }
                if (copy.width != w || copy.height != h) {
                  return;
                }
                renderBands(copy, w, h, pixels, nextRow, owner);
              } catch (Throwable t) {
                synchronized (failure) {
                  failure[0] = t;
                }
              }
            }
          };
      workers[i].setDaemon(true);
      workers[i].start();
    }

    try {
      renderBands(this, w, h, pixels, nextRow, this);
    } catch (Throwable t) {
      synchronized (failure) {
        failure[0] = t;
      }
    }

    for (int i = 1; i < threads; i++) {
      workers[i].join();
    }

    synchronized (failure) {
      if (failure[0] != null) {
        throw new RuntimeException("Render thread failed", failure[0]);
      }
    }

    Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    result.setPixels(pixels, 0, w, 0, 0, w, h);
    return result;
  }

  /** Renders bands of rows taken from the shared counter until the image is complete. */
  private static void renderBands(
      SceneParser source,
      int w,
      int h,
      int[] pixels,
      java.util.concurrent.atomic.AtomicInteger nextRow,
      SceneParser owner) {
    Scene scene = new Scene();
    for (EMShape shape : source.sceneShapes) {
      scene.addShape(shape);
    }
    for (Light light : source.sceneLights) {
      scene.addLight(light);
    }

    MuratRayTracer tracer = new MuratRayTracer(scene, w, h, source.bgColor);
    tracer.recreateStacks(source.maxDepth);
    tracer.setCamera(source.camera);

    while (true) {
      if (owner.cancelRequested) {
        break;
      }
      int y0 = nextRow.getAndAdd(RENDER_BAND_ROWS);
      if (y0 >= h) {
        break;
      }
      tracer.renderRows(y0, Math.min(h, y0 + RENDER_BAND_ROWS), pixels);
    }
  }

  // =====================================================================
  // LIGHT PARSER
  // =====================================================================

  private void parseLight(String content) {
    try {
      String[] lines = content.split("\n");
      String firstLine = lines[0].trim();
      String[] header = firstLine.split("\\s+");

      if (header.length < 2) {
        Log.e(TAG, "Light parse error: malformed header -> " + firstLine);
        noteProblem("Light: malformed header");
        return;
      }

      String lightType = header[0];
      String lightName = header[1];

      final String LIGHT_SUFFIX = "Light";
      if (lightType.endsWith(LIGHT_SUFFIX)) {
        lightType = lightType.substring(0, lightType.length() - LIGHT_SUFFIX.length());
      }

      Light light = Utilities.createLightFromText(lightType, content);
      if (light != null) {
        String uniqueName = lightName + "_" + lights.size();
        lights.put(uniqueName, light);
      } else {
        Log.e(
            TAG,
            "Light parse error: createLightFromText returned null for type '" + lightType + "'");
        noteProblem("Light: unknown type '" + lightType + "'");
      }
    } catch (Exception e) {
      Log.e(TAG, "Light parse error: " + e.getMessage(), e);
      noteProblem("Light: " + describeProblem(e));
    }
  }

  // =====================================================================
  // SHAPE PARSER
  // =====================================================================

  private void parseShape(String content) {
    try {
      EMShape shape = null;
      String shapeType = "";
      String originalName = "";

      String[] lines = content.split("\n");
      if (lines.length > 0) {
        String firstLine = lines[0].trim();
        String[] parts = firstLine.split("\\s+");
        if (parts.length >= 2) {
          shapeType = parts[0];
          originalName = parts[1];
        }
      }

      boolean isCSG = shapeType.contains("CSG");
      if (shapeType.equalsIgnoreCase("Mesh")) {
        shape = parseMeshShape(content);
        if (shape == null) return;

        String uniqueName = originalName + "_" + (shapeCounter++);
        shapes.put(uniqueName, shape);
      } else if (isCSG) {
        shape = parseCSGShape(content);
        if (shape == null) return;

        String uniqueName = originalName + "_" + (shapeCounter++);
        shapes.put(uniqueName, shape);
      } else {
        shape = Utilities.createShapeFromText(shapeType, content);
        if (shape != null) {
          Matrix4 transform = parseTransformFromContent(content);
          shape.setTransform(transform);

          Material material = extractMaterialFromShape(content);
          if (material != null) {
            material.setObjectTransform(transform.inverse());
            shape.setMaterial(material);
          }

          String uniqueName = originalName + "_" + (shapeCounter++);
          shapes.put(uniqueName, shape);
        }
      }

    } catch (Exception e) {
      Log.e(TAG, "Shape parse error: " + e.getMessage(), e);
      noteProblem("Shape: " + describeProblem(e));
    }
  }

  /** Parse Mesh shape from content */
  private Mesh parseMeshShape(String content) {
    try {
      java.util.List<Point3> vertices = new java.util.ArrayList<>();
      java.util.List<Triangle> triangles = new java.util.ArrayList<>();
      String meshName = "mesh";
      Matrix4 transform = Matrix4.identity();
      Matrix4 firstAnim = Matrix4.identity();
      Matrix4 secondAnim = Matrix4.identity();
      String otherAnimationInfo = "veofr,0e0fr,veofr";
      int shadowColor = 0xFF000000;
      double shadowBias = 0.001;
      boolean isVisibleSpecial = true;
      boolean isVisible = true;
      boolean isShadowEnable = true;
      boolean isShadowOnly = false;
      boolean isReflective = true;
      boolean isRefractive = true;
      Material material = null;

      String[] lines = content.split("\n");
      final int linesLength = lines.length;

      for (int i = 0; i < linesLength; i++) {
        String line = lines[i].trim();

        if (line.startsWith("v ")) {
          String[] parts = line.split("\\s+");
          if (parts.length >= 4) {
            try {
              double x = Double.parseDouble(parts[1]);
              double y = Double.parseDouble(parts[2]);
              double z = Double.parseDouble(parts[3]);
              vertices.add(new Point3(x, y, z));
            } catch (NumberFormatException ex) {
            }
          }
        } else if (line.startsWith("f ")) {
          String[] parts = line.split("\\s+");
          if (parts.length >= 4) {
            try {
              int i1 = Integer.parseInt(parts[1]) - 1;
              int i2 = Integer.parseInt(parts[2]) - 1;
              int i3 = Integer.parseInt(parts[3]) - 1;
              if (i1 >= 0
                  && i1 < vertices.size()
                  && i2 >= 0
                  && i2 < vertices.size()
                  && i3 >= 0
                  && i3 < vertices.size()) {
                triangles.add(new Triangle(vertices.get(i1), vertices.get(i2), vertices.get(i3)));
              }
            } catch (NumberFormatException ex) {
            }
          }
        } else if (line.startsWith("name = ")) {
          meshName = line.substring("name = ".length()).replace(";", "").trim();
        } else if (line.startsWith("transform = ")) {
          String transformStr = line.substring("transform = ".length()).replace(";", "").trim();
          try {
            transform = Matrix4.createMatrixFromString(transformStr);
          } catch (Exception ex) {
          }
        } else if (line.startsWith("firstAnim_")) {
          String animStr = line.substring(line.indexOf("=") + 1).replace(";", "").trim();
          try {
            firstAnim = Matrix4.createMatrixFromString(animStr);
          } catch (Exception ex) {
          }
        } else if (line.startsWith("secondAnim_")) {
          String animStr = line.substring(line.indexOf("=") + 1).replace(";", "").trim();
          try {
            secondAnim = Matrix4.createMatrixFromString(animStr);
          } catch (Exception ex) {
          }
        } else if (line.startsWith("otherAnimationInfo = ")) {
          otherAnimationInfo =
              line.substring("otherAnimationInfo = ".length()).replace(";", "").trim();
        } else if (line.startsWith("shadowColor = ")) {
          String colorStr = line.substring("shadowColor = ".length()).replace(";", "").trim();
          try {
            shadowColor = Utilities.parseColor("shadowColor = " + colorStr);
          } catch (Exception ex) {
          }
        } else if (line.startsWith("shadowBias = ")) {
          String biasStr = line.substring("shadowBias = ".length()).replace(";", "").trim();
          try {
            shadowBias = Double.parseDouble(biasStr);
          } catch (NumberFormatException ex) {
          }
        } else if (line.startsWith("isVisibleSpecial = ")) {
          isVisibleSpecial =
              Boolean.parseBoolean(
                  line.substring("isVisibleSpecial = ".length()).replace(";", "").trim());
        } else if (line.startsWith("isVisible = ")) {
          isVisible =
              Boolean.parseBoolean(line.substring("isVisible = ".length()).replace(";", "").trim());
        } else if (line.startsWith("isShadowEnable = ")) {
          isShadowEnable =
              Boolean.parseBoolean(
                  line.substring("isShadowEnable = ".length()).replace(";", "").trim());
        } else if (line.startsWith("isShadowOnly = ")) {
          isShadowOnly =
              Boolean.parseBoolean(
                  line.substring("isShadowOnly = ".length()).replace(";", "").trim());
        } else if (line.startsWith("isReflective = ")) {
          isReflective =
              Boolean.parseBoolean(
                  line.substring("isReflective = ".length()).replace(";", "").trim());
        } else if (line.startsWith("isRefractive = ")) {
          isRefractive =
              Boolean.parseBoolean(
                  line.substring("isRefractive = ".length()).replace(";", "").trim());
        }
      }

      if (triangles.isEmpty()) {
        Log.e(TAG, "No triangles found in Mesh");
        return null;
      }

      Mesh mesh = new Mesh(triangles);
      mesh.setName(meshName);
      mesh.setTransform(transform);
      mesh.setAnimationTransforms(new Matrix4[] {firstAnim, secondAnim});
      mesh.setOtherAnimationInfo(otherAnimationInfo);
      mesh.setShadowColor(shadowColor);
      mesh.setShadowBias(shadowBias);
      mesh.setVisibleSpecial(isVisibleSpecial);
      mesh.setVisible(isVisible);
      mesh.setShadowEnable(isShadowEnable);
      mesh.setShadowOnly(isShadowOnly);
      mesh.setReflective(isReflective);
      mesh.setRefractive(isRefractive);

      material = extractMaterialFromShape(content);
      if (material != null) {
        material.setObjectTransform(transform.inverse());
        mesh.setMaterial(material);
      }

      return mesh;

    } catch (Exception e) {
      Log.e(TAG, "Mesh parse error: " + e.getMessage(), e);
      noteProblem("Mesh: " + describeProblem(e));
      return null;
    }
  }

  // =====================================================================
  // SECTION SCANNER
  // =====================================================================

  private void parseSections(java.util.List<String> lines) {
    StringBuilder currentSection = new StringBuilder();
    int braceCount = 0;
    boolean inSection = false;
    int sectionStartLine = 0;

    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.equals("-END-")) break;

      if (!inSection && isSectionStart(line)) {
        inSection = true;
        currentSection = new StringBuilder();
        braceCount = 0;
        sectionStartLine = originalLineOf(i);
      }

      if (inSection) {
        currentSection.append(line).append("\n");
        for (char c : line.toCharArray()) {
          if (c == '{') braceCount++;
          if (c == '}') braceCount--;
        }

        if (braceCount == 0 && currentSection.length() > 0) {
          currentSectionLine = sectionStartLine;
          parseSection(currentSection.toString());
          inSection = false;
        }
      }
    }

    if (inSection) {
      // The last block never got its closing brace.
      currentSectionLine = sectionStartLine;
      noteProblem("Block is not closed: missing '}'");
    }
  }

  /** Original 1-based line of the kept line with the given index (0 when unknown). */
  private int originalLineOf(int keptIndex) {
    if (keptIndex >= 0 && keptIndex < keptLineNumbers.size()) {
      return keptLineNumbers.get(keptIndex).intValue();
    }
    return 0;
  }

  // =====================================================================
  // CSG DELEGATION
  // =====================================================================

  private EMShape parseCSGShape(String content) {
    return Utilities.parseCSGShape(content);
  }

  // =====================================================================
  // TRANSFORM PARSING
  // =====================================================================

  private Matrix4 parseTransformFromContent(String content) {
    try {
      String transformStr = Utilities.extractValue(content, "transform");
      if (transformStr == null) return Matrix4.identity();

      return Matrix4.createMatrixFromString(transformStr);

    } catch (Exception e) {
      Log.e(TAG, "Transform parse error: " + e.getMessage(), e);
      noteProblem("Transform: " + describeProblem(e));
      return Matrix4.identity();
    }
  }

  // Overlay
  /**
   * Parses a custom toString() output for an overlay block and reconstructs either an OverlayText
   * or an OverlayImage, then adds it to the overlay list.
   *
   * <p>Supported prefixes: "OverlayText", "OverlayImage". Common fields (base Overlay): anchor,
   * marginX, marginY, alpha, rotateXY, flipX, flipY. OverlayText fields: text, fontFace, fontStyle,
   * size, color. OverlayImage fields: file, width.
   *
   * @param content The string content generated by toString().
   */
  private void parseOverlay(String content) {
    if (content == null) return;
    String trimmed = content.trim();

    // Detect the overlay kind from the block header.
    boolean isText;
    if (trimmed.startsWith("OverlayText")) {
      isText = true;
    } else if (trimmed.startsWith("OverlayImage")) {
      isText = false;
    } else {
      return; // Not an overlay block, ignore.
    }

    // Common fields (Overlay base class).
    String anchor = "BOTTOM_RIGHT";
    float marginX = 0.02f;
    float marginY = 0.02f;
    float alpha = 1f;
    float rotateX = 0f;
    float rotateY = 0f;
    boolean flipX = false;
    boolean flipY = false;

    // OverlayText-specific fields.
    String text = "";
    String fontFace = "sans-serif";
    String fontStyle = "NORMAL";
    float size = 0.04f;
    int color = 0xFFFFFFFF;

    // OverlayImage-specific fields.
    String file = null;
    float width = 0.15f;

    String[] lines = content.split("\n");
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();

      // Skip empty lines, the block header, and the closing brace.
      if (line.isEmpty()
          || line.startsWith("OverlayText")
          || line.startsWith("OverlayImage")
          || line.equals("}")) {
        continue;
      }

      int eqIndex = line.indexOf('=');
      if (eqIndex == -1) continue;

      String key = line.substring(0, eqIndex).trim();
      String value = line.substring(eqIndex + 1).trim();

      if (value.endsWith(";")) {
        value = value.substring(0, value.length() - 1).trim();
      }

      try {
        // Common fields.
        if ("anchor".equals(key)) {
          anchor = value;
        } else if ("marginX".equals(key)) {
          marginX = Float.parseFloat(value);
        } else if ("marginY".equals(key)) {
          marginY = Float.parseFloat(value);
        } else if ("alpha".equals(key)) {
          alpha = Float.parseFloat(value);
        } else if ("rotateXY".equals(key)) {
          if (value.contains(":")) {
            String[] parts = value.split(":");
            if (parts.length >= 2) {
              rotateX = Float.parseFloat(parts[0].trim());
              rotateY = Float.parseFloat(parts[1].trim());
            }
          }
        } else if ("flipX".equals(key)) {
          flipX = Boolean.parseBoolean(value);
        } else if ("flipY".equals(key)) {
          flipY = Boolean.parseBoolean(value);
        }
        // OverlayText fields.
        else if (isText && "text".equals(key)) {
          text = value;
        } else if (isText && "fontFace".equals(key)) {
          fontFace = value;
        } else if (isText && "fontStyle".equals(key)) {
          fontStyle = value;
        } else if (isText && "size".equals(key)) {
          size = Float.parseFloat(value);
        } else if (isText && "color".equals(key)) {
          if (!"null".equals(value) && value.startsWith("0x")) {
            // Parse unsigned hex for ARGB (Java 6 compatible).
            long argb = Long.parseLong(value.substring(2), 16);
            color = (int) argb;
          }
        }
        // OverlayImage fields.
        else if (!isText && "file".equals(key)) {
          file = value;
        } else if (!isText && "width".equals(key)) {
          width = Float.parseFloat(value);
        }
      } catch (NumberFormatException e) {
        // Bad numeric value on a line: skip that field, keep the rest.
        e.printStackTrace();
      }
    }

    Overlay overlay;
    if (isText) {
      String val = LatinTool.adjustedText(text);
      text = val;

      OverlayText t = new OverlayText(text);
      t.fontFace = fontFace;
      t.fontStyle = fontStyle;
      t.size = size;
      t.color = color;
      t.ttfDir = (sBaseDir != null) ? new File(sBaseDir, "ttf") : null;
      overlay = t;
    } else {
      OverlayImage img = new OverlayImage();
      img.image = loadBitmap(file);
      img.width = width;
      overlay = img;
    }

    // Apply common fields.
    overlay.anchor = anchor;
    overlay.marginX = marginX;
    overlay.marginY = marginY;
    overlay.alpha = alpha;
    overlay.rotateX = rotateX;
    overlay.rotateY = rotateY;
    overlay.flipX = flipX;
    overlay.flipY = flipY;

    overlays.add(overlay);
  }

  private Bitmap loadBitmap(String path) {
    // if (path == null) return null;
    // String p = path.trim();
    // if (p.length() == 0) return null;
    if (path == null) return null;
    // Remove syntax quotes first, like Utilities.loadImage does.
    String p = path.trim().replace("\"", "").replace("'", "").trim();
    if (p.length() == 0) return null;

    // Emoji spec such as "[u+1f1f9]" is drawn instead of reading a file.
    if (Utilities.isEmojiSpec(p)) {
      Bitmap emojiBmp = Utilities.renderEmojiBitmap(p);
      if (emojiBmp != null) return emojiBmp;
    }

    File f = new File(p);
    if (!f.isAbsolute()) {
      if (sBaseDir == null) {
        Log.w(TAG, "loadBitmap: baseDir not set, cannot resolve \"" + path + "\"");
        return null;
      }
      String rel = p;
      while (rel.startsWith("/") || rel.startsWith("\\")) rel = rel.substring(1);
      f = new File(sBaseDir, rel);
    }

    if (!f.isFile()) {
      Log.w(TAG, "loadBitmap: file not found: " + f.getAbsolutePath());
      return null;
    }

    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
    if (bmp == null) {
      Log.w(TAG, "loadBitmap: could not decode: " + f.getAbsolutePath());
    }
    return bmp;
  }

  // =====================================================================
  // MATERIAL EXTRACTION FROM SHAPE
  // =====================================================================

  private Material extractMaterialFromShape(String shapeContent) {
    try {
      int materialStart = shapeContent.indexOf("material = ");
      if (materialStart < 0) return null;

      String remaining = shapeContent.substring(materialStart + "material = ".length());
      int braceStart = remaining.indexOf("{");
      if (braceStart < 0) return null;

      int braceCount = 1;
      int currentPos = braceStart + 1;

      while (currentPos < remaining.length() && braceCount > 0) {
        char c = remaining.charAt(currentPos);
        if (c == '{') braceCount++;
        if (c == '}') braceCount--;
        currentPos++;
      }

      if (braceCount == 0) {
        String materialBlock = "material = " + remaining.substring(0, currentPos);
        return parseMaterialContent(materialBlock);
      }
    } catch (Exception e) {
      Log.e(TAG, "Material extraction error: " + e.getMessage(), e);
    }
    return null;
  }

  private Material parseMaterialContent(String content) {
    try {
      String cleanContent = content.replace("material = ", "").trim();
      String[] lines = cleanContent.split("\n");
      if (lines.length == 0) return new AmberMaterial();

      String firstLine = lines[0].trim();
      String materialType = firstLine.split(" ")[0];

      if (materialType.endsWith("Material")) {
        materialType = materialType.substring(0, materialType.length() - "Material".length());
      }

      return Utilities.createMaterialFromText(materialType, cleanContent);

    } catch (Exception e) {
      Log.e(TAG, "Material parse error: " + e.getMessage(), e);
      noteProblem("Material: " + describeProblem(e));
    }

    return new AmberMaterial();
  }

  // =====================================================================
  // BUILD & RENDER
  // =====================================================================

  private void buildScene() {
    sceneLights.addAll(lights.values());
    sceneShapes.addAll(shapes.values());

    Log.d(
        TAG,
        "Scene built with " + sceneShapes.size() + " shapes and " + sceneLights.size() + " lights");

    for (EMShape shape : sceneShapes) {
      Log.d(TAG, "Scene shape: " + shape.getClass().getSimpleName());
    }
  }

  // =====================================================================
  // GETTERS
  // =====================================================================

  public Camera getCamera() {
    return camera;
  }

  public int getBackgroundColor() {
    return bgColor;
  }

  public int getWidth() {
    return width;
  }

  public int getHeight() {
    return height;
  }

  public java.util.Map<String, EMShape> getShapes() {
    return shapes;
  }

  public java.util.Map<String, Light> getLights() {
    return lights;
  }

  public java.util.List<EMShape> getSceneShapes() {
    return sceneShapes;
  }

  public java.util.List<Light> getSceneLights() {
    return sceneLights;
  }

  public java.util.List<Overlay> getOverlays() {
    return overlays;
  }

  /** Parses the scene text only (no render). Used by animation. */
  public void loadScene(String text) throws IOException {
    parseSceneText(text);
  }

  /** Renders the CURRENT in-memory shapes/lights/camera without re-parsing. */
  public Bitmap renderCurrentScene() {
    return render();
  }

  /** Returns the elapsed time of the last render in milliseconds, or 0 if none. */
  public long getLastRenderTimeMs() {
    return lastRenderTimeMs;
  }
}
