package net.murat.material;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * GeneratedMaterial - a fully configurable procedural and physical material created from
 * user-defined parameters via the MaterialGenerator/UI system.
 *
 * <p>Two shading engines live side by side:
 *
 * <ul>
 *   <li>Legacy engine ({@code advancedShading = false}): preserves the original shading behaviour,
 *       extended with new procedural patterns and optional lighting multipliers.
 *   <li>Advanced engine ({@code advancedShading = true}): supports physical {@link MaterialType}
 *       presets (metal, glass, gold, velvet, ceramic, etc.), roughness-driven highlight width,
 *       smooth Fresnel rim lighting, fast 3D value/fBm noise, object-space patterns, procedural
 *       normal perturbation ({@code useNormalMap}), cavity darkening ({@code useDisplacement}), and
 *       user-adjustable {@code ambientCoeff}, {@code diffuseCoeff}, and {@code specularCoeff}
 *       multipliers.
 * </ul>
 *
 * <p>Optional Image Overlay ({@code useImageOverlay = true}): projects a user-supplied {@link
 * Bitmap} onto the surface using spherical UV mapping (matching {@link SphereWordTextureMaterial}).
 * Pixels covered by the image retain their original crisp artwork colors, while transparent areas
 * fall back seamlessly to the underlying procedural pattern and physical shading.
 *
 * <p>Optional Text Overlay ({@code useTextOverlay = true}): writes a user-supplied word onto the
 * surface with the same spherical UV mapping. Font family, style, size, color, optional gradient
 * (horizontal, vertical, radial) and UV offsets are configurable. The text is drawn on top of both
 * the image overlay and the procedural pattern, keeps its own colors (no lighting), and its
 * anti-aliased or semi-transparent pixels are blended with the surface underneath.
 *
 * <p>Multiple overlays: the fields above describe the first image and the first text overlay. Any
 * number of additional layers can be added with {@link #addImageOverlay} / {@link #addTextOverlay}
 * or read from bracketed scene blocks with {@link #applyOverlayBlocks}. Later layers are drawn on
 * top of earlier ones, and every text layer is above every image layer. All layers of one kind
 * share a single texture, so memory use and per-pixel cost do not grow with the layer count.
 *
 * <p>Advanced engine contract: {@link #getColorAt(Point3, Vector3, Light, Point3)} returns the
 * LOCAL surface color only. Reflection and refraction weights ({@code reflectivity}, {@code
 * transparency}) are applied by the ray tracer, so they are not pre-multiplied here.
 *
 * <p>GC-friendly and CPU-optimized: zero heap allocation during {@code getColorAt()}, fast integer
 * floor, rational specular power approximation, and branch-reduced vector normalization.
 */
public class GeneratedMaterial implements Material {
  // ===== BASE PROPERTIES =====
  private int color1;
  private int color2;
  private double reflectivity;
  private double ior;
  private double transparency;
  private double shininess;
  private double roughness;

  // ===== PATTERN PROPERTIES =====
  private PatternType pattern;
  private double patternScale;
  private double patternFrequency;

  // ===== PHYSICAL PROPERTIES =====
  private MaterialType materialType;
  private boolean useFresnel;
  private double fresnelF0;

  // ===== SPECIAL EFFECTS =====
  private boolean useNormalMap;
  private boolean useDisplacement;
  private double displacementScale;

  // ===== LIGHTING MULTIPLIER COEFFICIENTS =====
  private double ambientCoeff = 1.0;
  private double diffuseCoeff = 1.0;
  private double specularCoeff = 1.0;

  // ===== ADVANCED SHADING =====
  private boolean advancedShading = false;

  // ===== IMAGE OVERLAY PROPERTIES =====
  private boolean useImageOverlay = false;
  private String imagePath = "textures/turkeyFlag.png";
  private Bitmap imageObject = null;
  private int imageWidth = 256;
  private int imageHeight = 256;
  private int imageUOffset = 0;
  private int imageVOffset = 0;

  private static final int OVERLAY_TEXTURE_SIZE = 1024;
  private int[] overlayTexturePixels = null;
  private boolean[] overlayImageMask = null;

  // When true: image overlays are sampled bilinearly and keep their soft alpha.
  // Default false keeps the old look (nearest pixel, hard alpha cutoff).
  private boolean smoothSampling = false;

  // When true: image overlays are lit like TransparentPNGMaterial. Default false keeps raw colors.
  private boolean overlayLighting = false;

  // Continuous UV of the last overlay lookup and the result of the last smooth sample
  private double overlayU;
  private double overlayV;
  private int smoothImageAlpha;
  private int smoothImageColor;

  // Planar overlay mapping for flat shapes (local XY plane). Default false keeps spherical mapping.
  private boolean planarOverlay = false;
  private double planeWidth = 1.0;
  private double planeHeight = 1.0;

  // Local plane used by the planar mapping: XY (default, EmojiBillboard) or XZ (Plane with +Y
  // normal)
  private static final int PLANAR_XY = 0;
  private static final int PLANAR_XZ = 1;
  private int planarAxis = PLANAR_XY;

  // Tilt of the first image and text overlay around their own centers, in degrees
  private float imageRotateX = 0f;
  private float imageRotateY = 0f;
  private float textRotateX = 0f;
  private float textRotateY = 0f;

  // ===== TEXT OVERLAY PROPERTIES =====
  private boolean useTextOverlay = false;
  private String word = "elenaRT";
  private int textColor = 0xFFFFFFFF;
  private int gradientColor = 0x00000000; // 0x00000000 = no gradient, use textColor only
  private String gradientType = "horizontal"; // horizontal, vertical, radial
  private String fontFamily = "Arial";
  private int fontStyle = 1; // 0 = normal, 1 = bold, 2 = italic, 3 = bold italic
  private int fontSize = 120; // pixels on the 1024x1024 overlay texture
  private int textUOffset = 0;
  private int textVOffset = 0;

  // ARGB pixels of the rendered text, null when the text overlay is inactive
  private int[] textOverlayPixels = null;

  // ===== ADDITIONAL OVERLAY LAYERS (drawn above the first one, in list order) =====
  private final List<ImageLayer> extraImageLayers = new ArrayList<ImageLayer>();
  private final List<TextLayer> extraTextLayers = new ArrayList<TextLayer>();

  /** Resolves an image path (file or "[u+xxxx]" specification) to a bitmap. */
  public interface ImageLoader {
    Bitmap load(String path);
  }

  /** Parameters of one image overlay. */
  public static class ImageLayer {
    public boolean enabled = true;
    public String imagePath = "textures/turkeyFlag.png";
    public Bitmap imageObject = null;
    public int imageWidth = 256;
    public int imageHeight = 256;
    public int imageUOffset = 0;
    public int imageVOffset = 0;
    public float imageRotateX = 0f;
    public float imageRotateY = 0f;
  }

  /** Parameters of one text overlay. */
  public static class TextLayer {
    public boolean enabled = true;
    public String word = "elenaRT";
    public int textColor = 0xFFFFFFFF;
    public int gradientColor = 0x00000000;
    public String gradientType = "horizontal";
    public String fontFamily = "Arial";
    public int fontStyle = 1;
    public int fontSize = 120;
    public int textUOffset = 0;
    public int textVOffset = 0;
    public float textRotateX = 0f;
    public float textRotateY = 0f;
  }

  // Preset values derived from materialType (see applyPreset)
  private double presetDiffuse = 0.85;
  private double presetSpec = 0.6;
  private double presetSpecTint = 0.0; // 0 = white highlight, 1 = highlight tinted by base color
  private double presetRim = 0.05;
  private double presetRimTint = 0.0;
  private double presetAmbient = 0.12;

  // ===== TRANSFORM =====
  private Matrix4 objectTransform;
  private boolean hasTransform = false;

  // ===== GC-FRIENDLY: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Vector3 tempOverlayDir = new Vector3();
  private final Point3 tempPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  // Matches one "[u+xxxx]" character specification
  private static final Pattern UNICODE_SPEC = Pattern.compile("\\[[uU]\\+([0-9a-fA-F]{1,6})\\]");

  // 2D projection result of project()
  private double projU;
  private double projV;

  private static final String PaMT =
      "\n"
          + "##################\n"
          + "Additional Informations:\n\n"
          + "About generate material patterns and types (case insensitive):\n\n"
          + "#PATTERNS: SOLID, CHECKERBOARD, VERTICAL_GRADIENT, HORIZONTAL_GRADIENT,"
          + " RADIAL_GRADIENT, WOOD_RINGS, MARBLE, BRICK, STRIPES, DOTS, NOISE, FRACTAL, HEXAGON,"
          + " VORONOI, CAMOUFLAGE, WAVES, GRID, ZEBRA, GRANITE, SPIRAL\n\n"
          + "#TYPES: PLASTIC, METAL, GLASS, SNOW_GLOBE, CARPET, WOOD, MARBLE, LEATHER, FABRIC,"
          + " RUBBER, GOLD, COPPER, CHROME, BRUSHED_METAL, CERAMIC, STONE, VELVET, SILK, WAX, JADE,"
          + " ICE, EMISSIVE, CUSTOM\n\n"
          + "If you want to use this material on planar surfaces like Disc or EmojiBillboard,"
          + " please use these arguments:\n"
          + "    planarOverlay = true;\n"
          + "    planeWidth = 10; # According surface width\n"
          + "    planeHeight = 5; # According surface height\n"
          + "    planarAxis = XZ; # Use XZ for Plane (floor), default XY is for Disc /"
          + " EmojiBillboard\n"
          + "###################\n";

  // ===== CONSTRUCTORS =====

  /**
   * Full constructor with both the image overlay and the text overlay parameters.
   *
   * @param useTextOverlay true to write {@code word} onto the surface
   * @param word text to write
   * @param textColor ARGB text color (start color when a gradient is used)
   * @param gradientColor ARGB end color of the gradient, 0x00000000 disables the gradient
   * @param gradientType "horizontal", "vertical" or "radial"
   * @param fontFamily font family name, underscores are treated as spaces
   * @param fontStyle 0 = normal, 1 = bold, 2 = italic, 3 = bold italic
   * @param fontSize text size in overlay texture pixels (texture is 1024x1024)
   * @param textUOffset horizontal text offset in texture pixels
   * @param textVOffset vertical text offset in texture pixels
   */
  public GeneratedMaterial(
      int color1,
      int color2,
      double reflectivity,
      double ior,
      double transparency,
      double shininess,
      double roughness,
      PatternType pattern,
      double patternScale,
      double patternFrequency,
      MaterialType materialType,
      boolean useFresnel,
      double fresnelF0,
      boolean useNormalMap,
      boolean useDisplacement,
      double displacementScale,
      double ambientCoeff,
      double diffuseCoeff,
      double specularCoeff,
      boolean useImageOverlay,
      Bitmap imageObject,
      int imageWidth,
      int imageHeight,
      int imageUOffset,
      int imageVOffset,
      boolean useTextOverlay,
      String word,
      int textColor,
      int gradientColor,
      String gradientType,
      String fontFamily,
      int fontStyle,
      int fontSize,
      int textUOffset,
      int textVOffset) {
    this(
        color1,
        color2,
        reflectivity,
        ior,
        transparency,
        shininess,
        roughness,
        pattern,
        patternScale,
        patternFrequency,
        materialType,
        useFresnel,
        fresnelF0,
        useNormalMap,
        useDisplacement,
        displacementScale,
        ambientCoeff,
        diffuseCoeff,
        specularCoeff,
        useImageOverlay,
        imageObject,
        imageWidth,
        imageHeight,
        imageUOffset,
        imageVOffset);

    this.useTextOverlay = useTextOverlay;
    this.word = (word != null) ? word : "";
    this.textColor = textColor;
    this.gradientColor = gradientColor;
    this.gradientType = (gradientType != null) ? gradientType : "horizontal";
    if (fontFamily != null) {
      this.fontFamily = fontFamily.replace('_', ' ');
    }
    this.fontStyle = fontStyle;
    this.fontSize = Math.max(1, fontSize);
    this.textUOffset = textUOffset;
    this.textVOffset = textVOffset;
    rebuildTextOverlay();
  }

  /**
   * Complete full constructor including lighting multiplier coefficients and optional spherical
   * image overlay parameters.
   */
  public GeneratedMaterial(
      int color1,
      int color2,
      double reflectivity,
      double ior,
      double transparency,
      double shininess,
      double roughness,
      PatternType pattern,
      double patternScale,
      double patternFrequency,
      MaterialType materialType,
      boolean useFresnel,
      double fresnelF0,
      boolean useNormalMap,
      boolean useDisplacement,
      double displacementScale,
      double ambientCoeff,
      double diffuseCoeff,
      double specularCoeff,
      boolean useImageOverlay,
      Bitmap imageObject,
      int imageWidth,
      int imageHeight,
      int imageUOffset,
      int imageVOffset) {

    this.color1 = color1;
    this.color2 = color2;
    this.reflectivity = reflectivity;
    this.ior = ior;
    this.transparency = transparency;
    this.shininess = shininess;
    this.roughness = roughness;
    this.pattern = (pattern != null) ? pattern : PatternType.SOLID;
    this.patternScale = patternScale;
    this.patternFrequency = patternFrequency;
    this.materialType = (materialType != null) ? materialType : MaterialType.PLASTIC;
    this.useFresnel = useFresnel;
    this.fresnelF0 = fresnelF0;
    this.useNormalMap = useNormalMap;
    this.useDisplacement = useDisplacement;
    this.displacementScale = displacementScale;
    this.ambientCoeff = Math.max(0.0, ambientCoeff);
    this.diffuseCoeff = Math.max(0.0, diffuseCoeff);
    this.specularCoeff = Math.max(0.0, specularCoeff);

    this.useImageOverlay = useImageOverlay;
    this.imageObject = imageObject;
    this.imageWidth = imageWidth;
    this.imageHeight = imageHeight;
    this.imageUOffset = imageUOffset;
    this.imageVOffset = imageVOffset;

    this.objectTransform = new Matrix4();
    applyPreset();
    rebuildImageOverlay();
  }

  /**
   * Extended full constructor including lighting multiplier coefficients ({@code ambientCoeff},
   * {@code diffuseCoeff}, {@code specularCoeff}) to brighten dark surfaces or fine-tune shading
   * balance.
   */
  public GeneratedMaterial(
      int color1,
      int color2,
      double reflectivity,
      double ior,
      double transparency,
      double shininess,
      double roughness,
      PatternType pattern,
      double patternScale,
      double patternFrequency,
      MaterialType materialType,
      boolean useFresnel,
      double fresnelF0,
      boolean useNormalMap,
      boolean useDisplacement,
      double displacementScale,
      double ambientCoeff,
      double diffuseCoeff,
      double specularCoeff) {
    this(
        color1,
        color2,
        reflectivity,
        ior,
        transparency,
        shininess,
        roughness,
        pattern,
        patternScale,
        patternFrequency,
        materialType,
        useFresnel,
        fresnelF0,
        useNormalMap,
        useDisplacement,
        displacementScale,
        ambientCoeff,
        diffuseCoeff,
        specularCoeff,
        false,
        null,
        256,
        256,
        0,
        0);
  }

  /** Original full constructor with all core parameters (preserved for compatibility). */
  public GeneratedMaterial(
      int color1,
      int color2,
      double reflectivity,
      double ior,
      double transparency,
      double shininess,
      double roughness,
      PatternType pattern,
      double patternScale,
      double patternFrequency,
      MaterialType materialType,
      boolean useFresnel,
      double fresnelF0,
      boolean useNormalMap,
      boolean useDisplacement,
      double displacementScale) {
    this(
        color1,
        color2,
        reflectivity,
        ior,
        transparency,
        shininess,
        roughness,
        pattern,
        patternScale,
        patternFrequency,
        materialType,
        useFresnel,
        fresnelF0,
        useNormalMap,
        useDisplacement,
        displacementScale,
        1.0,
        1.0,
        1.0);
  }

  /** Simplified constructor with sensible defaults. */
  public GeneratedMaterial(int color1, int color2) {
    this(
        color1,
        color2,
        0.0,
        1.0,
        0.0,
        32.0,
        0.5,
        PatternType.SOLID,
        1.0,
        1.0,
        MaterialType.PLASTIC,
        false,
        0.04,
        false,
        false,
        0.0,
        1.0,
        1.0,
        1.0);
  }

  /** Default constructor - solid white plastic. */
  public GeneratedMaterial() {
    this(ColorUtil.WHITE, ColorUtil.BLACK);
  }

  // ===== IMAGE OVERLAY RENDERING & LOOKUP =====

  /**
   * Builds or clears the 1024x1024 spherical image overlay buffer and alpha mask. All active image
   * layers are drawn into the same buffer. Only allocates memory when at least one layer is active.
   */
  public void rebuildImageOverlay() {
    List<ImageLayer> active = new ArrayList<ImageLayer>();
    for (ImageLayer layer : getImageOverlays()) {
      if (layer.enabled && layer.imageObject != null && !layer.imageObject.isRecycled()) {
        active.add(layer);
      }
    }
    if (active.isEmpty()) {
      this.overlayTexturePixels = null;
      this.overlayImageMask = null;
      return;
    }

    int size = OVERLAY_TEXTURE_SIZE;
    Bitmap imageLayer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    Canvas imgCanvas = new Canvas(imageLayer);
    Paint imgPaint = new Paint();
    imgPaint.setFilterBitmap(true);
    imgPaint.setAntiAlias(true);

    for (ImageLayer layer : active) {
      int drawW = Math.max(1, layer.imageWidth);
      int drawH = Math.max(1, layer.imageHeight);
      int imgX = (size - drawW) / 2 + layer.imageUOffset;
      int imgY = (size - drawH) / 2 + layer.imageVOffset;
      Rect dstRect = new Rect(imgX, imgY, imgX + drawW, imgY + drawH);
      imgCanvas.save();
      applyTilt(
          imgCanvas, layer.imageRotateX, layer.imageRotateY, imgX + drawW / 2f, imgY + drawH / 2f);
      imgCanvas.drawBitmap(layer.imageObject, null, dstRect, imgPaint);
      imgCanvas.restore();
    }

    int[] pixels = new int[size * size];
    imageLayer.getPixels(pixels, 0, size, 0, 0, size, size);
    boolean[] mask = new boolean[size * size];
    for (int i = 0; i < pixels.length; i++) {
      mask[i] = ((pixels[i] >>> 24) & 0xFF) > 10;
    }
    imageLayer.recycle();
    this.overlayTexturePixels = pixels;
    this.overlayImageMask = mask;
  }

  // ===== TEXT OVERLAY RENDERING =====

  /**
   * Builds or clears the 1024x1024 spherical text overlay buffer. All active text layers are drawn
   * into the same buffer. The alpha channel of the buffer serves as the text mask.
   */
  public void rebuildTextOverlay() {
    List<TextLayer> active = new ArrayList<TextLayer>();
    for (TextLayer layer : getTextOverlays()) {
      if (layer.enabled && layer.word != null && layer.word.length() > 0) {
        active.add(layer);
      }
    }
    if (active.isEmpty()) {
      this.textOverlayPixels = null;
      return;
    }

    int size = OVERLAY_TEXTURE_SIZE;
    Bitmap textBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    Canvas textCanvas = new Canvas(textBitmap);

    for (TextLayer layer : active) {
      drawTextLayer(textCanvas, layer);
    }

    int[] pixels = new int[size * size];
    textBitmap.getPixels(pixels, 0, size, 0, 0, size, size);
    textBitmap.recycle();
    this.textOverlayPixels = pixels;
  }

  /** Draws a single text layer onto the shared overlay canvas. */
  private void drawTextLayer(Canvas canvas, TextLayer layer) {
    int size = OVERLAY_TEXTURE_SIZE;
    String text = decodeUnicodeSpecs(layer.word);

    Paint textPaint = new Paint();
    textPaint.setAntiAlias(true);

    int tfStyle = Typeface.NORMAL;
    if ((layer.fontStyle & 1) != 0) tfStyle |= Typeface.BOLD;
    if ((layer.fontStyle & 2) != 0) tfStyle |= Typeface.ITALIC;

    Typeface tf = Typeface.create(OurFontFactory.getFont(layer.fontFamily), tfStyle);
    textPaint.setTypeface(tf);
    textPaint.setTextSize(Math.max(1, layer.fontSize));

    float textWidth = textPaint.measureText(text);
    Paint.FontMetrics fm = textPaint.getFontMetrics();
    float textAscent = -fm.ascent; // positive value
    float textDescent = fm.descent;

    // Centered on the texture, then shifted by the user offsets
    float textX = (size - textWidth) / 2f + layer.textUOffset;
    float textY = (size + textAscent - textDescent) / 2f + layer.textVOffset;

    applyTextPaint(textPaint, layer, textX, textY, textWidth, textAscent, textDescent);
    canvas.save();
    applyTilt(
        canvas,
        layer.textRotateX,
        layer.textRotateY,
        textX + textWidth / 2f,
        textY + (textDescent - textAscent) / 2f);
    canvas.drawText(text, textX, textY, textPaint);
    canvas.restore();
  }

  /** Tilts the following drawing around (cx, cy); angles are in degrees. */
  private static void applyTilt(Canvas canvas, float rotateX, float rotateY, float cx, float cy) {
    if (rotateX == 0f && rotateY == 0f) return;
    // Fully qualified: these are the 2D drawing classes, not the ray tracer ones
    android.graphics.Camera camera = new android.graphics.Camera();
    android.graphics.Matrix matrix = new android.graphics.Matrix();
    camera.rotateX(rotateX);
    camera.rotateY(rotateY);
    camera.getMatrix(matrix);
    matrix.preTranslate(-cx, -cy);
    matrix.postTranslate(cx, cy);
    canvas.concat(matrix);
  }

  /** Replaces "[u+xxxx]" sequences with the real characters; other text is kept as is. */
  private static String decodeUnicodeSpecs(String text) {
    Matcher m = UNICODE_SPEC.matcher(text);
    StringBuffer out = new StringBuffer();
    while (m.find()) {
      int codePoint = Integer.parseInt(m.group(1), 16);
      String value =
          Character.isValidCodePoint(codePoint)
              ? new String(Character.toChars(codePoint))
              : m.group();
      m.appendReplacement(out, Matcher.quoteReplacement(value));
    }
    m.appendTail(out);
    return out.toString();
  }

  /** Sets either the solid text color or the requested gradient shader on the paint. */
  private void applyTextPaint(
      Paint paint, TextLayer layer, float x, float y, float width, float ascent, float descent) {
    if (layer.gradientColor == 0x00000000) {
      paint.setColor(layer.textColor);
      return;
    }

    // An opaque base color keeps the paint alpha from dimming the shader
    paint.setColor(0xFF000000);

    int[] colors = new int[] {layer.textColor, layer.gradientColor};
    String type = layer.gradientType.trim().toLowerCase(Locale.ROOT);
    Shader shader;
    if ("vertical".equals(type)) {
      shader =
          new LinearGradient(x, y - ascent, x, y + descent, colors, null, Shader.TileMode.CLAMP);
    } else if ("radial".equals(type)) {
      float cx = x + width / 2f;
      float cy = y - ascent / 2f;
      float radius = Math.max(1f, width / 2f);
      shader = new RadialGradient(cx, cy, radius, colors, null, Shader.TileMode.CLAMP);
    } else { // horizontal
      float endX = x + Math.max(1f, width);
      shader = new LinearGradient(x, y, endX, y, colors, null, Shader.TileMode.CLAMP);
    }
    paint.setShader(shader);
  }

  // ===== MULTIPLE OVERLAY MANAGEMENT =====

  /** The first image overlay, backed by the single-overlay fields. */
  private ImageLayer firstImageLayer() {
    ImageLayer layer = new ImageLayer();
    layer.enabled = useImageOverlay;
    layer.imagePath = imagePath;
    layer.imageObject = imageObject;
    layer.imageWidth = imageWidth;
    layer.imageHeight = imageHeight;
    layer.imageUOffset = imageUOffset;
    layer.imageVOffset = imageVOffset;
    layer.imageRotateX = imageRotateX;
    layer.imageRotateY = imageRotateY;
    return layer;
  }

  /** The first text overlay, backed by the single-overlay fields. */
  private TextLayer firstTextLayer() {
    TextLayer layer = new TextLayer();
    layer.enabled = useTextOverlay;
    layer.word = word;
    layer.textColor = textColor;
    layer.gradientColor = gradientColor;
    layer.gradientType = gradientType;
    layer.fontFamily = fontFamily;
    layer.fontStyle = fontStyle;
    layer.fontSize = fontSize;
    layer.textUOffset = textUOffset;
    layer.textVOffset = textVOffset;
    layer.textRotateX = textRotateX;
    layer.textRotateY = textRotateY;
    return layer;
  }

  /** All image overlays in drawing order, including the first one. */
  public List<ImageLayer> getImageOverlays() {
    List<ImageLayer> all = new ArrayList<ImageLayer>();
    all.add(firstImageLayer());
    all.addAll(extraImageLayers);
    return all;
  }

  /** All text overlays in drawing order, including the first one. */
  public List<TextLayer> getTextOverlays() {
    List<TextLayer> all = new ArrayList<TextLayer>();
    all.add(firstTextLayer());
    all.addAll(extraTextLayers);
    return all;
  }

  /** Adds an image overlay above the existing ones. */
  public void addImageOverlay(ImageLayer layer) {
    if (layer == null) return;
    extraImageLayers.add(layer);
    rebuildImageOverlay();
  }

  /** Adds a text overlay above the existing ones. */
  public void addTextOverlay(TextLayer layer) {
    if (layer == null) return;
    extraTextLayers.add(layer);
    rebuildTextOverlay();
  }

  /** Removes the additional overlays; the first image and text overlay are not touched. */
  public void clearExtraOverlays() {
    extraImageLayers.clear();
    extraTextLayers.clear();
    rebuildImageOverlay();
    rebuildTextOverlay();
  }

  // ===== OVERLAY BLOCK PARSING =====

  /**
   * Reads every bracketed overlay block ({@code [ key = value; ... ];}) found in the raw material
   * text. The first image (text) block replaces the first image (text) overlay, the following ones
   * are added above it. A kind without any block is left unchanged, so old scenes are not affected.
   *
   * @param materialText raw text of the material block, line breaks preserved
   * @param loader resolves image paths, may be null (images are then not drawn)
   */
  public void applyOverlayBlocks(String materialText, ImageLoader loader) {
    List<ImageLayer> images = new ArrayList<ImageLayer>();
    List<TextLayer> texts = new ArrayList<TextLayer>();

    for (String block : extractBlocks(materialText)) {
      List<String[]> entries = parseEntries(block);
      if (hasKey(entries, "useImageOverlay") || hasKey(entries, "imagePath")) {
        ImageLayer layer = toImageLayer(entries);
        if (layer.enabled && loader != null) {
          layer.imageObject = loader.load(layer.imagePath);
        }
        images.add(layer);
      } else if (hasKey(entries, "useTextOverlay") || hasKey(entries, "word")) {
        texts.add(toTextLayer(entries));
      }
    }

    if (!images.isEmpty()) {
      ImageLayer first = images.remove(0);
      useImageOverlay = first.enabled;
      imagePath = first.imagePath;
      imageObject = first.imageObject;
      imageWidth = first.imageWidth;
      imageHeight = first.imageHeight;
      imageUOffset = first.imageUOffset;
      imageVOffset = first.imageVOffset;
      imageRotateX = first.imageRotateX;
      imageRotateY = first.imageRotateY;
      extraImageLayers.clear();
      extraImageLayers.addAll(images);
      rebuildImageOverlay();
    }

    if (!texts.isEmpty()) {
      TextLayer first = texts.remove(0);
      useTextOverlay = first.enabled;
      word = first.word;
      textColor = first.textColor;
      gradientColor = first.gradientColor;
      gradientType = first.gradientType;
      fontFamily = first.fontFamily;
      fontStyle = first.fontStyle;
      fontSize = first.fontSize;
      textUOffset = first.textUOffset;
      textVOffset = first.textVOffset;
      textRotateX = first.textRotateX;
      textRotateY = first.textRotateY;
      extraTextLayers.clear();
      extraTextLayers.addAll(texts);
      rebuildTextOverlay();
    }
  }

  /**
   * Returns the contents of all bracketed blocks. Quoted strings, "[u+xxxx]" specifications and
   * comment lines are skipped, so their characters never open or close a block.
   */
  private static List<String> extractBlocks(String text) {
    List<String> blocks = new ArrayList<String>();
    if (text == null) return blocks;

    Matcher spec = UNICODE_SPEC.matcher(text);
    int start = -1;
    boolean quoted = false;
    boolean lineStart = true;
    int i = 0;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (quoted) {
        if (c == '"' || c == '\n') quoted = false;
      } else if (c == '#' && lineStart) {
        while (i < text.length() && text.charAt(i) != '\n') i++;
        continue;
      } else if (c == '"') {
        quoted = true;
      } else if (c == '[') {
        spec.region(i, text.length());
        if (spec.lookingAt()) {
          i = spec.end();
          lineStart = false;
          continue;
        }
        if (start < 0) start = i + 1;
      } else if (c == ']' && start >= 0) {
        blocks.add(text.substring(start, i));
        start = -1;
      }
      if (c == '\n') {
        lineStart = true;
      } else if (!Character.isWhitespace(c)) {
        // A comment may also follow directly after a bracket or a semicolon
        lineStart = (c == '[' || c == ']' || c == ';');
      }
      i++;
    }
    return blocks;
  }

  /** Splits a block body into {key, value} pairs at semicolons outside quoted strings. */
  private static List<String[]> parseEntries(String block) {
    StringBuilder clean = new StringBuilder();
    for (String line : block.split("\n")) {
      if (!line.trim().startsWith("#")) {
        clean.append(line).append('\n');
      }
    }

    List<String[]> entries = new ArrayList<String[]>();
    boolean quoted = false;
    int from = 0;
    for (int i = 0; i <= clean.length(); i++) {
      char c = (i < clean.length()) ? clean.charAt(i) : ';';
      if (c == '"') {
        quoted = !quoted;
      } else if (i == clean.length() || (c == ';' && !quoted)) {
        String entry = clean.substring(from, i);
        from = i + 1;
        int eq = entry.indexOf('=');
        if (eq < 0) continue;
        String value = entry.substring(eq + 1).trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
          value = value.substring(1, value.length() - 1);
        }
        entries.add(new String[] {entry.substring(0, eq).trim(), value});
      }
    }
    return entries;
  }

  private static boolean hasKey(List<String[]> entries, String key) {
    for (String[] e : entries) {
      if (e[0].equalsIgnoreCase(key)) return true;
    }
    return false;
  }

  private static ImageLayer toImageLayer(List<String[]> entries) {
    ImageLayer layer = new ImageLayer();
    for (String[] e : entries) {
      String key = e[0].toLowerCase(Locale.ROOT);
      String value = e[1];
      if ("useimageoverlay".equals(key)) {
        layer.enabled = Boolean.parseBoolean(value);
      } else if ("imagepath".equals(key)) {
        layer.imagePath = value;
      } else if ("imagewidth".equals(key)) {
        layer.imageWidth = parseInt(value, layer.imageWidth);
      } else if ("imageheight".equals(key)) {
        layer.imageHeight = parseInt(value, layer.imageHeight);
      } else if ("imageuoffset".equals(key)) {
        layer.imageUOffset = parseInt(value, layer.imageUOffset);
      } else if ("imagevoffset".equals(key)) {
        layer.imageVOffset = parseInt(value, layer.imageVOffset);
      } else if ("imagerotatex".equals(key)) {
        layer.imageRotateX = parseFloat(value, layer.imageRotateX);
      } else if ("imagerotatey".equals(key)) {
        layer.imageRotateY = parseFloat(value, layer.imageRotateY);
      }
    }
    return layer;
  }

  private static TextLayer toTextLayer(List<String[]> entries) {
    TextLayer layer = new TextLayer();
    for (String[] e : entries) {
      String key = e[0].toLowerCase(Locale.ROOT);
      String value = e[1];
      if ("usetextoverlay".equals(key)) {
        layer.enabled = Boolean.parseBoolean(value);
      } else if ("word".equals(key)) {
        layer.word = value;
      } else if ("textcolor".equals(key)) {
        layer.textColor = parseColor(value, layer.textColor);
      } else if ("gradientcolor".equals(key)) {
        layer.gradientColor = parseColor(value, layer.gradientColor);
      } else if ("gradienttype".equals(key)) {
        layer.gradientType = value;
      } else if ("fontfamily".equals(key)) {
        layer.fontFamily = value.replace('_', ' ');
      } else if ("fontstyle".equals(key)) {
        layer.fontStyle = parseInt(value, layer.fontStyle);
      } else if ("fontsize".equals(key)) {
        layer.fontSize = Math.max(1, parseInt(value, layer.fontSize));
      } else if ("textuoffset".equals(key)) {
        layer.textUOffset = parseInt(value, layer.textUOffset);
      } else if ("textvoffset".equals(key)) {
        layer.textVOffset = parseInt(value, layer.textVOffset);
      } else if ("textrotatex".equals(key)) {
        layer.textRotateX = parseFloat(value, layer.textRotateX);
      } else if ("textrotatey".equals(key)) {
        layer.textRotateY = parseFloat(value, layer.textRotateY);
      }
    }
    return layer;
  }

  private static int parseInt(String value, int fallback) {
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private static float parseFloat(String value, float fallback) {
    try {
      return Float.parseFloat(value.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  /** Accepts 0xAARRGGBB, 0xRRGGBB, #AARRGGBB and #RRGGBB; six digit colors are opaque. */
  private static int parseColor(String value, int fallback) {
    String hex = value.trim();
    if (hex.startsWith("0x") || hex.startsWith("0X")) {
      hex = hex.substring(2);
    } else if (hex.startsWith("#")) {
      hex = hex.substring(1);
    }
    if (hex.length() != 6 && hex.length() != 8) return fallback;
    try {
      long argb = Long.parseLong(hex, 16);
      if (hex.length() == 6) argb |= 0xFF000000L;
      return (int) argb;
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  /**
   * • Computes the spherical texture pixel index for the overlay image. Uses object-space
   * coordinates • when a transform is active so the image rotates, scales, and translates with the
   * shape; falls • back to world-space normal otherwise.
   */
  private int getOverlayTextureIndex(Point3 worldPoint, Vector3 worldNormal) {
    if (planarOverlay && worldPoint != null) {
      return getPlanarTextureIndex(worldPoint);
    }
    boolean haveDirection = false;
    if (hasTransform && worldPoint != null) {
      objectTransform.transformPoint(worldPoint, tempPoint);
      double lx = tempPoint.getX();
      double ly = tempPoint.getY();
      double lz = tempPoint.getZ();
      if (lx * lx + ly * ly + lz * lz > 1e-12) {
        tempOverlayDir.set(lx, ly, lz).normalize();
        haveDirection = true;
      }
    }
    if (!haveDirection) {
      tempOverlayDir.set(worldNormal.getX(), worldNormal.getY(), worldNormal.getZ()).normalize();
    }
    double phi = Math.atan2(tempOverlayDir.getZ(), tempOverlayDir.getX());
    double dirY = tempOverlayDir.getY();
    if (dirY < -1.0) dirY = -1.0;
    else if (dirY > 1.0) dirY = 1.0;
    double theta = Math.acos(dirY);
    double u = 1.0 - (phi + Math.PI) / (2.0 * Math.PI);
    double v = theta / Math.PI;
    u = clamp01(u);
    v = clamp01(v);
    overlayU = u;
    overlayV = v;
    int texX = (int) (u * OVERLAY_TEXTURE_SIZE);
    int texY = (int) (v * OVERLAY_TEXTURE_SIZE);
    if (texX >= OVERLAY_TEXTURE_SIZE) texX = OVERLAY_TEXTURE_SIZE - 1;
    if (texY >= OVERLAY_TEXTURE_SIZE) texY = OVERLAY_TEXTURE_SIZE - 1;
    return texY * OVERLAY_TEXTURE_SIZE + texX;
  }

  /**
   * Maps the local position on a flat shape to the overlay texture. Returns -1 when the point lies
   * outside the planeWidth x planeHeight rectangle, so edge pixels are never stretched.
   */
  private int getPlanarTextureIndex(Point3 worldPoint) {
    Point3 p = worldPoint;
    if (hasTransform) {
      objectTransform.transformPoint(worldPoint, tempPoint);
      p = tempPoint;
    }

    // Horizontal axis is always local X; the vertical axis depends on the chosen plane
    double vertical = (planarAxis == PLANAR_XZ) ? -p.getZ() : p.getY();
    double u = p.getX() / planeWidth + 0.5;
    double v = 0.5 - vertical / planeHeight; // texture rows grow downwards

    // Small tolerance keeps hits exactly on the border of a finite shape
    final double eps = 1e-9;
    if (u < -eps || u > 1.0 + eps || v < -eps || v > 1.0 + eps) {
      return -1;
    }

    overlayU = clamp01(u);
    overlayV = clamp01(v);
    int texX = Math.min(OVERLAY_TEXTURE_SIZE - 1, (int) (overlayU * OVERLAY_TEXTURE_SIZE));
    int texY = Math.min(OVERLAY_TEXTURE_SIZE - 1, (int) (overlayV * OVERLAY_TEXTURE_SIZE));
    return texY * OVERLAY_TEXTURE_SIZE + texX;
  }

  public boolean isPlanarOverlay() {
    return planarOverlay;
  }

  public void setPlanarOverlay(boolean planarOverlay) {
    this.planarOverlay = planarOverlay;
  }

  public double getPlaneWidth() {
    return planeWidth;
  }

  public double getPlaneHeight() {
    return planeHeight;
  }

  /** Size of the flat shape in its local units; used only by the planar mapping. */
  public void setPlaneSize(double width, double height) {
    this.planeWidth = Math.max(1e-6, width);
    this.planeHeight = Math.max(1e-6, height);
  }

  public String getPlanarAxis() {
    return (planarAxis == PLANAR_XZ) ? "XZ" : "XY";
  }

  public void setPlanarAxis(String axis) {
    this.planarAxis = (axis != null && axis.trim().equalsIgnoreCase("XZ")) ? PLANAR_XZ : PLANAR_XY;
  }

  // ===== MATERIAL TYPE PRESETS =====
  /**
   * • Derives the shading constants from {@code materialType}. Normalized in a case-insensitive •
   * manner so both uppercase and lowercase names resolve cleanly; unknown types fall back to •
   * PLASTIC.
   */
  private void applyPreset() {
    String t =
        (materialType == null) ? "PLASTIC" : materialType.name().trim().toUpperCase(Locale.ROOT);
    // setPreset(diffuse, spec, specTint, rim, rimTint, ambient)
    if ("METAL".equals(t)) {
      setPreset(0.10, 1.20, 1.00, 0.15, 1.00, 0.12);
    } else if ("GOLD".equals(t)) {
      setPreset(0.12, 1.35, 1.00, 0.18, 1.00, 0.14);
    } else if ("COPPER".equals(t)) {
      setPreset(0.14, 1.25, 0.95, 0.16, 0.95, 0.13);
    } else if ("CHROME".equals(t)) {
      setPreset(0.06, 1.50, 0.85, 0.20, 0.85, 0.10);
    } else if ("BRUSHED_METAL".equals(t)) {
      setPreset(0.22, 0.95, 0.90, 0.14, 0.90, 0.15);
    } else if ("GLASS".equals(t)) {
      // Softened rim and higher rim tint prevent harsh white rings on object silhouettes
      setPreset(0.06, 1.35, 0.15, 0.14, 0.65, 0.06);
    } else if ("SNOW_GLOBE".equals(t)) {
      setPreset(0.40, 0.95, 0.05, 0.18, 0.35, 0.14);
    } else if ("CARPET".equals(t)) {
      setPreset(1.00, 0.03, 0.00, 0.24, 1.00, 0.18);
    } else if ("FABRIC".equals(t)) {
      setPreset(0.92, 0.08, 0.00, 0.28, 1.00, 0.16);
    } else if ("VELVET".equals(t)) {
      setPreset(0.75, 0.04, 0.30, 0.48, 0.85, 0.15);
    } else if ("SILK".equals(t)) {
      setPreset(0.82, 0.45, 0.65, 0.25, 0.80, 0.15);
    } else if ("LEATHER".equals(t)) {
      setPreset(0.82, 0.35, 0.20, 0.10, 0.50, 0.14);
    } else if ("RUBBER".equals(t)) {
      setPreset(0.90, 0.12, 0.00, 0.04, 0.00, 0.15);
    } else if ("WOOD".equals(t)) {
      setPreset(0.85, 0.30, 0.15, 0.05, 0.50, 0.15);
    } else if ("MARBLE".equals(t)) {
      setPreset(0.82, 0.72, 0.00, 0.08, 0.00, 0.14);
    } else if ("CERAMIC".equals(t)) {
      setPreset(0.88, 0.90, 0.00, 0.10, 0.00, 0.15);
    } else if ("STONE".equals(t)) {
      setPreset(0.95, 0.06, 0.00, 0.03, 0.00, 0.16);
    } else if ("WAX".equals(t)) {
      setPreset(0.80, 0.28, 0.25, 0.16, 0.60, 0.24);
    } else if ("JADE".equals(t)) {
      setPreset(0.72, 0.65, 0.30, 0.20, 0.70, 0.22);
    } else if ("ICE".equals(t)) {
      setPreset(0.45, 1.15, 0.10, 0.22, 0.40, 0.18);
    } else if ("EMISSIVE".equals(t)) {
      setPreset(0.40, 0.10, 0.50, 0.10, 0.80, 0.85);
    } else {
      // PLASTIC, CUSTOM, and any unknown type
      setPreset(0.85, 0.60, 0.00, 0.05, 0.00, 0.14);
    }
  }

  private void setPreset(
      double diffuse, double spec, double specTint, double rim, double rimTint, double ambient) {
    this.presetDiffuse = diffuse;
    this.presetSpec = spec;
    this.presetSpecTint = specTint;
    this.presetRim = rim;
    this.presetRimTint = rimTint;
    this.presetAmbient = ambient;
  }

  // ===== FAST MATH & PROCEDURAL HELPERS (zero allocation) =====
  /** Fast floor avoiding StrictMath JNI/overhead on mobile CPUs. */
  private static int fastFloor(double x) {
    int xi = (int) x;
    return (x < xi) ? (xi - 1) : xi;
  }

  /**
   * • Fast Schlick rational approximation of {@code Math.pow(base, exp)} for {@code base in} • and
   * {@code exp >= 1}. Eliminates expensive transcendental pow() calls in per-pixel shading.
   */
  private static double fastPow01(double base, double exp) {
    if (base <= 0.0) return 0.0;
    if (base >= 1.0) return 1.0;
    double denom = exp - exp * base + base;
    return (denom > 1e-12) ? (base / denom) : 0.0;
  }

  private static double hash2(int x, int y) {
    int h = x * 374761393 + y * 668265263;
    h = (h ^ (h >>> 13)) * 1274126177;
    h = h ^ (h >>> 16);
    return (h & 0x7FFFFFFF) * (1.0 / 2147483647.0);
  }

  private static double hash3(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1274126177;
    h = h ^ (h >>> 16);
    return (h & 0x7FFFFFFF) * (1.0 / 2147483647.0);
  }

  /** Smooth 3D value noise in [0, 1] using fastFloor. */
  private static double noise3(double x, double y, double z) {
    int ix = fastFloor(x);
    int iy = fastFloor(y);
    int iz = fastFloor(z);
    double tx = x - ix;
    double ty = y - iy;
    double tz = z - iz;
    tx = tx * tx * (3.0 - 2.0 * tx);
    ty = ty * ty * (3.0 - 2.0 * ty);
    tz = tz * tz * (3.0 - 2.0 * tz);
    double c000 = hash3(ix, iy, iz);
    double c100 = hash3(ix + 1, iy, iz);
    double c010 = hash3(ix, iy + 1, iz);
    double c110 = hash3(ix + 1, iy + 1, iz);
    double c001 = hash3(ix, iy, iz + 1);
    double c101 = hash3(ix + 1, iy, iz + 1);
    double c011 = hash3(ix, iy + 1, iz + 1);
    double c111 = hash3(ix + 1, iy + 1, iz + 1);
    double x00 = c000 + (c100 - c000) * tx;
    double x10 = c010 + (c110 - c010) * tx;
    double x01 = c001 + (c101 - c001) * tx;
    double x11 = c011 + (c111 - c011) * tx;
    double y0 = x00 + (x10 - x00) * ty;
    double y1 = x01 + (x11 - x01) * ty;
    return y0 + (y1 - y0) * tz;
  }

  /** Fractal Brownian motion (fBm) sum of noise3, normalized to. */
  private static double fbm3(double x, double y, double z, int octaves) {
    double sum = 0.0;
    double amp = 0.5;
    double total = 0.0;
    double freq = 1.0;
    for (int i = 0; i < octaves; i++) {
      sum += amp * noise3(x * freq, y * freq, z * freq);
      total += amp;
      freq *= 2.0;
      amp *= 0.5;
    }
    return sum / total;
  }

  /** Value noise clusters around 0.5, so stretch the contrast slightly. */
  private static double contrast(double t) {
    t = (t - 0.5) * 1.8 + 0.5;
    return (t < 0.0) ? 0.0 : ((t > 1.0) ? 1.0 : t);
  }

  private static double clamp01(double v) {
    return (v < 0.0) ? 0.0 : ((v > 1.0) ? 1.0 : v);
  }

  /**
   * • Evaluates a 2D hexagonal distance metric in, where values near 1.0 lie on cell borders • and
   * values near 0.0 lie at cell centers. Zero heap allocation.
   */
  private static double hexEdgeMetric(double u, double v) {
    final double s3 = 1.7320508075688772; // sqrt(3)
    final double invS3 = 0.5773502691896258; // 1 / sqrt(3)
    double vy = v * invS3;
    double ax = u - fastFloor(u + 0.5);
    double ay = (vy - fastFloor(vy + 0.5)) * s3;
    double bx = (u - 0.5) - fastFloor(u);
    double by = ((vy - 0.5) - fastFloor(vy)) * s3;
    double da = ax * ax + ay * ay;
    double db = bx * bx + by * by;
    double gx = (da < db) ? ax : bx;
    double gy = (da < db) ? ay : by;
    double agx = (gx < 0.0) ? -gx : gx;
    double agy = (gy < 0.0) ? -gy : gy;
    double hexDist = Math.max(agx * 0.5 + agy * (s3 * 0.5), agx) * 2.0;
    return clamp01(hexDist);
  }

  /**
   * • Fast 2D Voronoi cell distance metric in [0, 1] (9 neighbor cells instead of 27) without heap
   * • allocation. Returns the normalized distance to the nearest feature point.
   */
  private static double voronoi2(double u, double v) {
    int ix = fastFloor(u);
    int iy = fastFloor(v);
    double fx = u - ix;
    double fy = v - iy;
    double minDistSq = 8.0;
    for (int dy = -1; dy <= 1; dy++) {
      int cy = iy + dy;
      for (int dx = -1; dx <= 1; dx++) {
        int cx = ix + dx;
        double px = dx + hash2(cx, cy) - fx;
        double py = dy + hash2(cx + 31, cy + 47) - fy;
        double dSq = px * px + py * py;
        if (dSq < minDistSq) {
          minDistSq = dSq;
        }
      }
    }
    return clamp01(Math.sqrt(minDistSq));
  }

  // ===== PATTERN CALCULATION =====
  /**
   * • Calculates the pattern color at the given world-space point. Uses the normal for
   * gradient-based • patterns. Zero-allocation, purely mathematical. (LEGACY ENGINE)
   */
  private int calculatePattern(Point3 point, Vector3 normal) {
    double x = point.getX();
    double y = point.getY();
    double z = point.getZ();
    PatternType activePattern = (pattern != null) ? pattern : PatternType.SOLID;
    switch (activePattern) {
      case SOLID:
        return color1;
      case CHECKERBOARD:
        {
          int sum = fastFloor(x * patternScale) + fastFloor(z * patternScale);
          return ((sum & 1) == 0) ? color1 : color2;
        }
      case VERTICAL_GRADIENT:
        {
          double t = clamp01((normal.getY() + 1.0) * 0.5);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case HORIZONTAL_GRADIENT:
        {
          double t = clamp01((normal.getX() + 1.0) * 0.5);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case RADIAL_GRADIENT:
        {
          double radius = Math.sqrt(x * x + z * z) * patternScale;
          double t = radius - fastFloor(radius);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case WOOD_RINGS:
        {
          double radius = Math.sqrt(x * x + z * z);
          double rings = Math.sin(radius * patternFrequency * 20.0 + y * 0.5) * 0.5 + 0.5;
          rings = rings * rings;
          return ColorUtil.lerp(color2, color1, (float) rings);
        }
      case MARBLE:
        {
          double noise = x * 0.5 + y * 0.3 + z * 0.7;
          double marble = Math.sin(noise * patternFrequency * 10.0 + y * 3.0) * 0.5 + 0.5;
          marble = marble * marble * marble;
          return ColorUtil.lerp(color2, color1, (float) marble);
        }
      case BRICK:
        {
          double bx = x * patternScale;
          double bz = z * patternScale;
          int row = fastFloor(bz * 2.0);
          int col = fastFloor(bx * 2.0 + (row & 1) * 0.5);
          return (((row + col) & 1) == 0) ? color1 : color2;
        }
      case STRIPES:
        {
          double stripe = Math.sin(x * patternFrequency * 20.0) * 0.5 + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(stripe));
        }
      case DOTS:
        {
          double dx = (x * patternScale) - fastFloor(x * patternScale);
          double dz = (z * patternScale) - fastFloor(z * patternScale);
          double distSq = dx * dx + dz * dz;
          return (distSq < 0.09) ? color1 : color2;
        }
      case NOISE:
        {
          double noiseVal = simpleNoise(x * patternScale, z * patternScale);
          return ColorUtil.lerp(color2, color1, (float) noiseVal);
        }
      case FRACTAL:
        {
          double value = 0.0;
          double amplitude = 0.5;
          double frequency = patternScale;
          for (int i = 0; i < 4; i++) {
            value += amplitude * simpleNoise(x * frequency, z * frequency);
            frequency *= 2.0;
            amplitude *= 0.5;
          }
          return ColorUtil.lerp(color2, color1, (float) clamp01(value));
        }
      case HEXAGON:
        {
          double edge = hexEdgeMetric(x * patternScale, z * patternScale);
          return (edge > 0.86) ? color2 : color1;
        }
      case VORONOI:
        {
          double cell = voronoi2(x * patternScale, z * patternScale);
          return ColorUtil.lerp(color1, color2, (float) cell);
        }
      case CAMOUFLAGE:
        {
          double n1 = fbm3(x * patternScale, y * patternScale, z * patternScale, 2);
          if (n1 < 0.42) {
            return color1;
          } else if (n1 < 0.62) {
            return color2;
          } else {
            return ColorUtil.multiplyColor(color1, 0.55);
          }
        }
      case WAVES:
        {
          double w =
              Math.sin(x * patternScale * patternFrequency * 8.0 + Math.cos(z * patternScale * 4.0))
                      * 0.5
                  + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(w));
        }
      case GRID:
        {
          double gx = (x * patternScale) - fastFloor(x * patternScale);
          double gz = (z * patternScale) - fastFloor(z * patternScale);
          return (gx < 0.08 || gz < 0.08) ? color2 : color1;
        }
      case ZEBRA:
        {
          double warp = noise3(x * patternScale, y * patternScale, z * patternScale) * 2.5;
          double band = Math.sin((x * patternScale * patternFrequency * 6.0) + warp);
          return (band >= 0.0) ? color1 : color2;
        }
      case GRANITE:
        {
          double grain =
              noise3(x * patternScale * 18.0, y * patternScale * 18.0, z * patternScale * 18.0);
          if (grain > 0.72) {
            return color2;
          } else if (grain < 0.25) {
            return ColorUtil.multiplyColor(color1, 0.65);
          }
          return color1;
        }
      case SPIRAL:
        {
          double r = Math.sqrt(x * x + z * z) * patternScale;
          double theta = Math.atan2(z, x);
          double spiral = Math.sin(theta * 2.0 + r * patternFrequency * 10.0) * 0.5 + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(spiral));
        }
      default:
        return color1;
    }
  }

  /** Simple 2D value noise for procedural patterns. (LEGACY ENGINE - unchanged.) */
  private double simpleNoise(double x, double z) {
    double hash = Math.sin(x * 127.1 + z * 311.7) * 43758.5453;
    return hash - fastFloor(hash);
  }

  /**
   * • Picks a 2D projection plane from the dominant axis of the normal and stores it in {@code
   * projU} • / {@code projV}. A floor uses (x, z), side walls use (z, y) or (x, y). This keeps 2D
   * patterns • (checker, brick, dots, hexagon, grid, voronoi) usable on walls and spheres without
   * stretching.
   */
  private void project(double x, double y, double z, double nx, double ny, double nz) {
    double ax = (nx < 0.0) ? -nx : nx;
    double ay = (ny < 0.0) ? -ny : ny;
    double az = (nz < 0.0) ? -nz : nz;
    if (ay >= ax && ay >= az) {
      projU = x;
      projV = z;
    } else if (ax >= az) {
      projU = z;
      projV = y;
    } else {
      projU = x;
      projV = y;
    }
  }

  /**
   * • Pattern color for the ADVANCED engine. {@code (x, y, z)} are object-space coordinates, {@code
   * • (nx, ny, nz)} is the unit surface normal.
   */
  private int patternAdvanced(double x, double y, double z, double nx, double ny, double nz) {
    double s = patternScale;
    double f = patternFrequency;
    PatternType activePattern = (pattern != null) ? pattern : PatternType.SOLID;
    switch (activePattern) {
      case SOLID:
        return color1;
      case CHECKERBOARD:
        {
          project(x, y, z, nx, ny, nz);
          int sum = fastFloor(projU * s) + fastFloor(projV * s);
          return ((sum & 1) == 0) ? color1 : color2;
        }
      case VERTICAL_GRADIENT:
        {
          double t = clamp01((ny + 1.0) * 0.5);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case HORIZONTAL_GRADIENT:
        {
          double t = clamp01((nx + 1.0) * 0.5);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case RADIAL_GRADIENT:
        {
          double radius = Math.sqrt(x * x + z * z) * s;
          double t = radius - fastFloor(radius);
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case WOOD_RINGS:
        {
          double warp = fbm3(x * 2.0 * s, y * 0.5 * s, z * 2.0 * s, 2) * 0.3;
          double radius = Math.sqrt(x * x + z * z) * s + warp;
          double rings = Math.sin(radius * f * 20.0 + y * 0.5) * 0.5 + 0.5;
          rings = rings * rings;
          return ColorUtil.lerp(color2, color1, (float) rings);
        }
      case MARBLE:
        {
          double turb = fbm3(x * s, y * s, z * s, 3);
          double arg = (x * 0.5 + y * 0.3 + z * 0.7) * s * f * 10.0 + turb * 6.0;
          double vein = 1.0 - Math.abs(Math.sin(arg));
          vein = vein * vein * vein;
          return ColorUtil.lerp(color2, color1, (float) vein);
        }
      case BRICK:
        {
          project(x, y, z, nx, ny, nz);
          double rowF = projV * s * 2.0;
          int row = fastFloor(rowF);
          double offset = ((row & 1) == 0) ? 0.0 : 0.5;
          double colF = projU * s * 2.0 + offset;
          int col = fastFloor(colF);
          double fu = colF - col;
          double fv = rowF - row;
          if (fu < 0.05 || fv < 0.10) {
            return color2; // mortar
          }
          double shade = 0.85 + 0.15 * hash3(col, row, 7);
          return ColorUtil.multiplyColor(color1, shade);
        }
      case STRIPES:
        {
          double stripe = Math.sin(x * s * f * 20.0) * 0.5 + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(stripe));
        }
      case DOTS:
        {
          project(x, y, z, nx, ny, nz);
          double du = projU * s;
          double dv = projV * s;
          double fu = du - fastFloor(du) - 0.5;
          double fv = dv - fastFloor(dv) - 0.5;
          double distSq = fu * fu + fv * fv;
          return (distSq < 0.09) ? color1 : color2;
        }
      case NOISE:
        {
          double t = contrast(noise3(x * s, y * s, z * s));
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case FRACTAL:
        {
          double t = contrast(fbm3(x * s, y * s, z * s, 4));
          return ColorUtil.lerp(color2, color1, (float) t);
        }
      case HEXAGON:
        {
          project(x, y, z, nx, ny, nz);
          double edge = hexEdgeMetric(projU * s, projV * s);
          if (edge > 0.88) {
            return color2;
          }
          double innerShade = 0.92 + 0.08 * (1.0 - edge);
          return ColorUtil.multiplyColor(color1, innerShade);
        }
      case VORONOI:
        {
          project(x, y, z, nx, ny, nz);
          double cell = voronoi2(projU * s * 1.5, projV * s * 1.5);
          double t = clamp01(cell * cell * 1.35);
          return ColorUtil.lerp(color1, color2, (float) t);
        }
      case CAMOUFLAGE:
        {
          double n1 = fbm3(x * s * 1.4, y * s * 1.4, z * s * 1.4, 3);
          double n2 = noise3(x * s * 3.2 + 11.3, y * s * 3.2, z * s * 3.2 + 5.7);
          if (n1 < 0.42) {
            return color1;
          } else if (n1 < 0.62) {
            return color2;
          } else if (n2 > 0.48) {
            return ColorUtil.lerp(color1, color2, 0.35f);
          } else {
            return ColorUtil.multiplyColor(color1, 0.55);
          }
        }
      case WAVES:
        {
          project(x, y, z, nx, ny, nz);
          double ripple =
              Math.sin(projU * s * f * 10.0 + Math.sin(projV * s * f * 6.0) * 1.5) * 0.5 + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(ripple));
        }
      case GRID:
        {
          project(x, y, z, nx, ny, nz);
          double gu = (projU * s) - fastFloor(projU * s);
          double gv = (projV * s) - fastFloor(projV * s);
          if (gu < 0.06 || gu > 0.94 || gv < 0.06 || gv > 0.94) {
            return color2;
          }
          return color1;
        }
      case ZEBRA:
        {
          double warp = fbm3(x * s * 1.5, y * s * 1.5, z * s * 1.5, 2) * 3.2;
          double stripe = Math.sin((x * s * f * 8.0) + warp);
          double blend = clamp01(stripe * 2.5 + 0.5);
          return ColorUtil.lerp(color2, color1, (float) blend);
        }
      case GRANITE:
        {
          double fine = noise3(x * s * 22.0, y * s * 22.0, z * s * 22.0);
          double med = noise3(x * s * 9.0 + 3.1, y * s * 9.0 + 7.4, z * s * 9.0 + 1.9);
          if (fine > 0.74) {
            return color2;
          } else if (med < 0.28) {
            return ColorUtil.multiplyColor(color1, 0.60);
          }
          return ColorUtil.multiplyColor(color1, 0.90 + 0.15 * fine);
        }
      case SPIRAL:
        {
          project(x, y, z, nx, ny, nz);
          double r = Math.sqrt(projU * projU + projV * projV) * s;
          double theta = Math.atan2(projV, projU);
          double spiral = Math.sin(theta * 2.0 + r * f * 12.0) * 0.5 + 0.5;
          return ColorUtil.lerp(color2, color1, (float) clamp01(spiral));
        }
      default:
        return color1;
    }
  }

  // ===== MATERIAL INTERFACE IMPLEMENTATION =====
  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // Local copies keep each buffer stable for the whole call
    // The buffers are null when no layer is active (see the rebuild methods)
    int[] textPixels = textOverlayPixels;
    boolean imageActive = overlayImageMask != null && overlayTexturePixels != null;

    // Both overlays share the same spherical UV mapping, so the index is computed once
    int texIndex = -1;
    if (textPixels != null || imageActive) {
      texIndex = getOverlayTextureIndex(point, normal);
    }

    // A negative index means the point is outside the planar overlay rectangle
    if (texIndex < 0) {
      imageActive = false;
    }

    // Text is the top layer
    int textPixel = (textPixels != null && texIndex >= 0) ? textPixels[texIndex] : 0;
    // int textPixel = (textPixels != null) ? textPixels[texIndex] : 0;
    int textAlpha = textPixel >>> 24;
    if (textAlpha == 255) {
      return textPixel;
    }

    // Layer below the text: image overlay first, otherwise the shaded procedural surface
    int imageAlpha = 0;
    if (imageActive && smoothSampling) {
      sampleImageSmooth(overlayTexturePixels, overlayU, overlayV);
      imageAlpha = smoothImageAlpha;
      if (overlayLighting && imageAlpha > 0) {
        smoothImageColor = lightOverlayColor(smoothImageColor, point, normal, light);
      }
    }

    int surfaceColor;
    if (imageActive && !smoothSampling && overlayImageMask[texIndex]) {
      surfaceColor = 0xFF000000 | (overlayTexturePixels[texIndex] & 0x00FFFFFF);
      if (overlayLighting) {
        surfaceColor = lightOverlayColor(surfaceColor, point, normal, light);
      }
    } else if (imageAlpha == 255) {
      surfaceColor = smoothImageColor;
    } else if (advancedShading) {
      surfaceColor = getColorAtAdvanced(point, normal, light, viewerPoint);
    } else {
      surfaceColor = getColorAtLegacy(point, normal, light, viewerPoint);
    }

    // Soft image edges and glows are blended with the surface underneath
    if (imageAlpha > 0 && imageAlpha < 255) {
      surfaceColor = ColorUtil.blendOver(smoothImageColor, surfaceColor, imageAlpha);
    }

    // Soft text edges and semi-transparent text colors
    if (textAlpha > 0) {
      return ColorUtil.blendOver(textPixel, surfaceColor, textAlpha);
    }
    return surfaceColor;
  }

  /**
   * Bilinear sample of the image overlay texture with alpha weighted (premultiplied) colors. U
   * wraps around the sphere (clamped in planar mode), V is clamped. Zero allocation.
   */
  private void sampleImageSmooth(int[] pixels, double u, double v) {
    int size = OVERLAY_TEXTURE_SIZE;
    double fx = u * size - 0.5;
    double fy = v * size - 0.5;
    int ix = fastFloor(fx);
    int iy = fastFloor(fy);
    double tx = fx - ix;
    double ty = fy - iy;
    // A flat surface has no seam, so its left and right edges must not bleed into each other
    int x0 = planarOverlay ? Math.max(0, Math.min(size - 1, ix)) : (ix + size) % size;
    int x1 = planarOverlay ? Math.max(0, Math.min(size - 1, ix + 1)) : (ix + 1 + size) % size;
    int y0 = Math.max(0, Math.min(size - 1, iy));
    int y1 = Math.max(0, Math.min(size - 1, iy + 1));

    int p00 = pixels[y0 * size + x0];
    int p10 = pixels[y0 * size + x1];
    int p01 = pixels[y1 * size + x0];
    int p11 = pixels[y1 * size + x1];

    double a00 = (p00 >>> 24) * (1.0 - tx) * (1.0 - ty);
    double a10 = (p10 >>> 24) * tx * (1.0 - ty);
    double a01 = (p01 >>> 24) * (1.0 - tx) * ty;
    double a11 = (p11 >>> 24) * tx * ty;
    double a = a00 + a10 + a01 + a11;
    if (a < 0.5) {
      smoothImageAlpha = 0;
      return;
    }

    int r =
        (int)
            ((((p00 >> 16) & 0xFF) * a00
                        + ((p10 >> 16) & 0xFF) * a10
                        + ((p01 >> 16) & 0xFF) * a01
                        + ((p11 >> 16) & 0xFF) * a11)
                    / a
                + 0.5);
    int g =
        (int)
            ((((p00 >> 8) & 0xFF) * a00
                        + ((p10 >> 8) & 0xFF) * a10
                        + ((p01 >> 8) & 0xFF) * a01
                        + ((p11 >> 8) & 0xFF) * a11)
                    / a
                + 0.5);
    int b =
        (int)
            (((p00 & 0xFF) * a00 + (p10 & 0xFF) * a10 + (p01 & 0xFF) * a01 + (p11 & 0xFF) * a11) / a
                + 0.5);

    smoothImageAlpha = Math.min(255, (int) (a + 0.5));
    smoothImageColor = 0xFF000000 | (r << 16) | (g << 8) | b;
  }

  public boolean isSmoothSampling() {
    return smoothSampling;
  }

  public void setSmoothSampling(boolean smoothSampling) {
    this.smoothSampling = smoothSampling;
  }

  /** Same lighting formula as TransparentPNGMaterial. */
  private int lightOverlayColor(int color, Point3 point, Vector3 normal, Light light) {
    LightProperties.getLightProperties(light, point, tempLightProps);
    double factor = tempLightProps.intensity;
    if (!(light instanceof MuratAmbientLight)) {
      tempLightDir.set(tempLightProps.direction);
      factor *= Math.max(0.0, normal.dot(tempLightDir));
    }
    int lightColor = tempLightProps.color;
    int r = (int) (((color >> 16) & 0xFF) * factor * ((lightColor >> 16) & 0xFF) / 255.0);
    int g = (int) (((color >> 8) & 0xFF) * factor * ((lightColor >> 8) & 0xFF) / 255.0);
    int b = (int) ((color & 0xFF) * factor * (lightColor & 0xFF) / 255.0);
    r = Math.max(0, Math.min(255, r));
    g = Math.max(0, Math.min(255, g));
    b = Math.max(0, Math.min(255, b));
    return 0xFF000000 | (r << 16) | (g << 8) | b;
  }

  public boolean isOverlayLighting() {
    return overlayLighting;
  }

  public void setOverlayLighting(boolean overlayLighting) {
    this.overlayLighting = overlayLighting;
  }

  /** Tilt of the first image overlay, in degrees. */
  public void setImageRotation(float rotateX, float rotateY) {
    this.imageRotateX = rotateX;
    this.imageRotateY = rotateY;
    rebuildImageOverlay();
  }

  /** Tilt of the first text overlay, in degrees. */
  public void setTextRotation(float rotateX, float rotateY) {
    this.textRotateX = rotateX;
    this.textRotateY = rotateY;
    rebuildTextOverlay();
  }

  public float getImageRotateX() {
    return imageRotateX;
  }

  public float getImageRotateY() {
    return imageRotateY;
  }

  public float getTextRotateX() {
    return textRotateX;
  }

  public float getTextRotateY() {
    return textRotateY;
  }

  /** Original shading, kept compatible and extended with lighting coefficients. */
  private int getColorAtLegacy(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    tempNormal.set(normal).normalize();
    int baseColor = calculatePattern(point, tempNormal);
    LightProperties.getLightProperties(light, point, tempLightProps);
    tempLightDir.set(tempLightProps.direction);
    int lightColor = tempLightProps.color;
    double nDotL = Math.max(0.0, tempNormal.dot(tempLightDir));
    double diffuse = nDotL * (1.0 - roughness * 0.3);
    tempViewDir.set(viewerPoint).subtract(point).normalize();
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nDotH = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double specular = fastPow01(nDotH, shininess) * (1.0 - roughness);
    double ambient = 0.15 * ambientCoeff;
    double intensity = tempLightProps.intensity;
    double fresnelWeight = 0.0;
    if (useFresnel && transparency > 0.1) {
      double cosTheta = Math.max(0.0, tempNormal.dot(tempViewDir));
      double u = 1.0 - cosTheta;
      double u2 = u * u;
      fresnelWeight = fresnelF0 + (1.0 - fresnelF0) * (u2 * u2 * u);
    }
    double surfaceWeight = (1.0 - reflectivity) * (1.0 - transparency);
    double totalLight =
        ambient * surfaceWeight
            + intensity * (0.7 * diffuse * diffuseCoeff * surfaceWeight * (1.0 - fresnelWeight))
            + intensity * specular * specularCoeff * 0.3 * surfaceWeight;
    int litColor = ColorUtil.multiplyColors(baseColor, lightColor);
    litColor = ColorUtil.multiplyColor(litColor, totalLight);
    return (0xFF << 24) | (litColor & 0x00FFFFFF);
  }

  /** Advanced shading engine (see class comment). */
  private int getColorAtAdvanced(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // 1. Pattern coordinates: object space when a transform is set
    double px = point.getX();
    double py = point.getY();
    double pz = point.getZ();
    if (hasTransform) {
      objectTransform.transformPoint(point, tempPoint);
      px = tempPoint.getX();
      py = tempPoint.getY();
      pz = tempPoint.getZ();
    }
    // 2. Unit normal (skip sqrt if already normalized)
    double nx = normal.getX();
    double ny = normal.getY();
    double nz = normal.getZ();
    double nLenSq = nx * nx + ny * ny + nz * nz;
    if (nLenSq < 1e-24) {
      nx = 0.0;
      ny = 1.0;
      nz = 0.0;
    } else if (Math.abs(nLenSq - 1.0) > 1e-6) {
      double invNLen = 1.0 / Math.sqrt(nLenSq);
      nx *= invNLen;
      ny *= invNLen;
      nz *= invNLen;
    }
    // 3. Base pattern color
    int base = patternAdvanced(px, py, pz, nx, ny, nz);
    // 4. Optional bump (useNormalMap) and cavity darkening (useDisplacement).
    // Uses 2-octave fBm for fast mobile execution while preserving surface relief.
    double cavity = 1.0;
    if (useNormalMap || useDisplacement) {
      double k = 6.0 * patternScale;
      double qx = px * k;
      double qy = py * k;
      double qz = pz * k;
      double h0 = fbm3(qx, qy, qz, 2);
      double strength = (displacementScale > 0.0) ? displacementScale : 0.3;
      if (useNormalMap) {
        final double e = 0.05;
        final double invE = 20.0;
        double gx = (fbm3(qx + e, qy, qz, 2) - h0) * invE;
        double gy = (fbm3(qx, qy + e, qz, 2) - h0) * invE;
        double gz = (fbm3(qx, qy, qz + e, 2) - h0) * invE;
        double gn = gx * nx + gy * ny + gz * nz;
        nx -= strength * (gx - gn * nx);
        ny -= strength * (gy - gn * ny);
        nz -= strength * (gz - gn * nz);
        double lenSq = nx * nx + ny * ny + nz * nz;
        if (lenSq > 1e-24) {
          double invLen = 1.0 / Math.sqrt(lenSq);
          nx *= invLen;
          ny *= invLen;
          nz *= invLen;
        }
      }
      if (useDisplacement) {
        double c = (strength > 1.0) ? 1.0 : strength;
        double diffH = 0.5 - h0;
        if (diffH > 0.0) {
          cavity = 1.0 - c * diffH * 2.0;
        }
      }
    }
    // 5. Light, view, and half vectors
    LightProperties.getLightProperties(light, point, tempLightProps);
    double lx = tempLightProps.direction.getX();
    double ly = tempLightProps.direction.getY();
    double lz = tempLightProps.direction.getZ();
    double lLenSq = lx * lx + ly * ly + lz * lz;
    if (lLenSq < 1e-24) {
      lx = 0.0;
      ly = 0.0;
      lz = 0.0;
    } else if (Math.abs(lLenSq - 1.0) > 1e-6) {
      double invLLen = 1.0 / Math.sqrt(lLenSq);
      lx *= invLLen;
      ly *= invLLen;
      lz *= invLLen;
    }
    int lightColor = tempLightProps.color;
    final double inv255 = 1.0 / 255.0;
    double lr = ((lightColor >> 16) & 0xFF) * inv255;
    double lg = ((lightColor >> 8) & 0xFF) * inv255;
    double lb = (lightColor & 0xFF) * inv255;
    double intensity = tempLightProps.intensity;
    double vx = viewerPoint.getX() - point.getX();
    double vy = viewerPoint.getY() - point.getY();
    double vz = viewerPoint.getZ() - point.getZ();
    double vLenSq = vx * vx + vy * vy + vz * vz;
    if (vLenSq > 1e-24) {
      double invVLen = 1.0 / Math.sqrt(vLenSq);
      vx *= invVLen;
      vy *= invVLen;
      vz *= invVLen;
    }
    double nDotL = nx * lx + ny * ly + nz * lz;
    if (nDotL < 0.0) nDotL = 0.0;
    double nDotV = nx * vx + ny * vy + nz * vz;
    if (nDotV < 0.0) nDotV = 0.0;
    // 6. Specular: fast rational power replaces expensive Math.pow()
    double rough = clamp01(roughness);
    double spec = 0.0;
    if (nDotL > 0.0) {
      double hx = lx + vx;
      double hy = ly + vy;
      double hz = lz + vz;
      double hLenSq = hx * hx + hy * hy + hz * hz;
      if (hLenSq > 1e-24) {
        double nDotH = (nx * hx + ny * hy + nz * hz) / Math.sqrt(hLenSq);
        if (nDotH > 0.0) {
          double k1 = 1.0 - rough * 0.9;
          double effShin = Math.max(1.0, shininess * k1 * k1);
          spec = fastPow01(nDotH, effShin) * presetSpec * specularCoeff * (1.0 - rough * 0.5);
        }
      }
    }
    // 7. Fresnel / rim term (pure multiplication instead of Math.pow)
    double rim;
    double edge = 1.0 - nDotV;
    double edge2 = edge * edge;
    if (materialType == MaterialType.GLASS) {
      // Steep silhouette falloff (1 - nDotV)^12 avoids a bright white ring around glass objects
      double edge4 = edge2 * edge2;
      double edge12 = edge4 * edge4 * edge4;
      rim = presetRim * edge12 * (0.5 + 0.5 * nDotL);
    } else if (useFresnel) {
      double f0 = clamp01(fresnelF0);
      double fres = f0 + (1.0 - f0) * (edge2 * edge2 * edge);
      rim = presetRim * fres;
    } else {
      rim = presetRim * (edge2 * edge);
    }
    // 8. Combine: ambient + diffuse body + specular highlight + rim
    double br = ((base >> 16) & 0xFF) * inv255;
    double bg = ((base >> 8) & 0xFF) * inv255;
    double bb = (base & 0xFF) * inv255;
    double ambTerm = presetAmbient * ambientCoeff;
    double diffTerm = presetDiffuse * diffuseCoeff * nDotL * (1.0 - rough * 0.3) * intensity;
    double bodyLight = (ambTerm + diffTerm) * cavity;
    double sr = 1.0 + (br - 1.0) * presetSpecTint;
    double sg = 1.0 + (bg - 1.0) * presetSpecTint;
    double sb = 1.0 + (bb - 1.0) * presetSpecTint;
    double rr = 1.0 + (br - 1.0) * presetRimTint;
    double rg = 1.0 + (bg - 1.0) * presetRimTint;
    double rb = 1.0 + (bb - 1.0) * presetRimTint;
    double specInt = spec * intensity;
    double rimInt = rim * intensity;
    double r = br * lr * bodyLight + sr * lr * specInt + rr * lr * rimInt;
    double g = bg * lg * bodyLight + sg * lg * specInt + rg * lg * rimInt;
    double b = bb * lb * bodyLight + sb * lb * specInt + rb * lb * rimInt;
    int ir = (int) (r * 255.0);
    int ig = (int) (g * 255.0);
    int ib = (int) (b * 255.0);
    if (ir < 0) ir = 0;
    else if (ir > 255) ir = 255;
    if (ig < 0) ig = 0;
    else if (ig > 255) ig = 255;
    if (ib < 0) ib = 0;
    else if (ib > 255) ib = 255;
    return 0xFF000000 | (ir << 16) | (ig << 8) | ib;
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
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) {
      this.objectTransform = new Matrix4();
      this.hasTransform = false;
    } else {
      this.objectTransform = tm;
      this.hasTransform = true;
    }
  }

  // ===== SETTERS (for UI & parser updates) =====
  public void setColor1(int color1) {
    this.color1 = color1;
  }

  public void setColor2(int color2) {
    this.color2 = color2;
  }

  public void setReflectivity(double reflectivity) {
    this.reflectivity = Math.min(1.0, Math.max(0.0, reflectivity));
  }

  public void setIor(double ior) {
    this.ior = Math.max(1.0, ior);
  }

  public void setTransparency(double transparency) {
    this.transparency = Math.min(1.0, Math.max(0.0, transparency));
  }

  public void setShininess(double shininess) {
    this.shininess = Math.max(1.0, shininess);
  }

  public void setRoughness(double roughness) {
    this.roughness = Math.min(1.0, Math.max(0.0, roughness));
  }

  public void setPattern(PatternType pattern) {
    this.pattern = (pattern != null) ? pattern : PatternType.SOLID;
  }

  /** Case-insensitive convenience setter accepting pattern names such as "hexagon" or "HEXAGON". */
  public void setPattern(String patternName) {
    this.pattern = PatternType.fromString(patternName);
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = Math.max(0.1, patternScale);
  }

  public void setPatternFrequency(double patternFrequency) {
    this.patternFrequency = Math.max(0.1, patternFrequency);
  }

  public void setMaterialType(MaterialType materialType) {
    this.materialType = (materialType != null) ? materialType : MaterialType.PLASTIC;
    applyPreset();
  }

  /**
   * • Case-insensitive convenience setter accepting material type names such as "metal", "METAL",
   * or • "Brushed_Metal".
   */
  public void setMaterialType(String materialTypeName) {
    this.materialType = MaterialType.fromString(materialTypeName);
    applyPreset();
  }

  public void setUseFresnel(boolean useFresnel) {
    this.useFresnel = useFresnel;
  }

  public void setFresnelF0(double fresnelF0) {
    this.fresnelF0 = Math.min(1.0, Math.max(0.0, fresnelF0));
  }

  public void setUseNormalMap(boolean useNormalMap) {
    this.useNormalMap = useNormalMap;
  }

  public void setUseDisplacement(boolean useDisplacement) {
    this.useDisplacement = useDisplacement;
  }

  public void setDisplacementScale(double displacementScale) {
    this.displacementScale = displacementScale;
  }

  public void setAmbientCoeff(double ambientCoeff) {
    this.ambientCoeff = Math.max(0.0, ambientCoeff);
  }

  public void setDiffuseCoeff(double diffuseCoeff) {
    this.diffuseCoeff = Math.max(0.0, diffuseCoeff);
  }

  public void setSpecularCoeff(double specularCoeff) {
    this.specularCoeff = Math.max(0.0, specularCoeff);
  }

  public void setAdvancedShading(boolean advancedShading) {
    this.advancedShading = advancedShading;
  }

  public void setUseImageOverlay(boolean useImageOverlay) {
    this.useImageOverlay = useImageOverlay;
    rebuildImageOverlay();
  }

  public void setImagePath(String imagePath) {
    this.imagePath = (imagePath != null) ? imagePath : "";
  }

  public void setImageObject(Bitmap imageObject) {
    this.imageObject = imageObject;
    rebuildImageOverlay();
  }

  public void setImageWidth(int imageWidth) {
    this.imageWidth = imageWidth;
    rebuildImageOverlay();
  }

  public void setImageHeight(int imageHeight) {
    this.imageHeight = imageHeight;
    rebuildImageOverlay();
  }

  public void setImageUOffset(int imageUOffset) {
    this.imageUOffset = imageUOffset;
    rebuildImageOverlay();
  }

  public void setImageVOffset(int imageVOffset) {
    this.imageVOffset = imageVOffset;
    rebuildImageOverlay();
  }

  public void setUseTextOverlay(boolean useTextOverlay) {
    this.useTextOverlay = useTextOverlay;
    rebuildTextOverlay();
  }

  public void setWord(String word) {
    this.word = (word != null) ? word : "";
    rebuildTextOverlay();
  }

  public void setTextColor(int textColor) {
    this.textColor = textColor;
    rebuildTextOverlay();
  }

  public void setGradientColor(int gradientColor) {
    this.gradientColor = gradientColor;
    rebuildTextOverlay();
  }

  public void setGradientType(String gradientType) {
    this.gradientType = (gradientType != null) ? gradientType : "horizontal";
    rebuildTextOverlay();
  }

  public void setFontFamily(String fontFamily) {
    this.fontFamily = (fontFamily != null) ? fontFamily.replace('_', ' ') : "Arial";
    rebuildTextOverlay();
  }

  public void setFontStyle(int fontStyle) {
    this.fontStyle = fontStyle;
    rebuildTextOverlay();
  }

  public void setFontSize(int fontSize) {
    this.fontSize = Math.max(1, fontSize);
    rebuildTextOverlay();
  }

  public void setTextUOffset(int textUOffset) {
    this.textUOffset = textUOffset;
    rebuildTextOverlay();
  }

  public void setTextVOffset(int textVOffset) {
    this.textVOffset = textVOffset;
    rebuildTextOverlay();
  }

  // ===== GETTERS =====
  public int getColor1() {
    return color1;
  }

  public int getColor2() {
    return color2;
  }

  public double getShininess() {
    return shininess;
  }

  public double getRoughness() {
    return roughness;
  }

  public PatternType getPattern() {
    return pattern;
  }

  public double getPatternScale() {
    return patternScale;
  }

  public double getPatternFrequency() {
    return patternFrequency;
  }

  public MaterialType getMaterialType() {
    return materialType;
  }

  public boolean getUseFresnel() {
    return useFresnel;
  }

  public double getFresnelF0() {
    return fresnelF0;
  }

  public boolean getUseNormalMap() {
    return useNormalMap;
  }

  public boolean getUseDisplacement() {
    return useDisplacement;
  }

  public double getDisplacementScale() {
    return displacementScale;
  }

  public double getAmbientCoeff() {
    return ambientCoeff;
  }

  public double getDiffuseCoeff() {
    return diffuseCoeff;
  }

  public double getSpecularCoeff() {
    return specularCoeff;
  }

  public boolean isAdvancedShading() {
    return advancedShading;
  }

  public boolean isUseImageOverlay() {
    return useImageOverlay;
  }

  public String getImagePath() {
    return imagePath;
  }

  public Bitmap getImageObject() {
    return imageObject;
  }

  public int getImageWidth() {
    return imageWidth;
  }

  public int getImageHeight() {
    return imageHeight;
  }

  public int getImageUOffset() {
    return imageUOffset;
  }

  public int getImageVOffset() {
    return imageVOffset;
  }

  public boolean isUseTextOverlay() {
    return useTextOverlay;
  }

  public String getWord() {
    return word;
  }

  public int getTextColor() {
    return textColor;
  }

  public int getGradientColor() {
    return gradientColor;
  }

  public String getGradientType() {
    return gradientType;
  }

  public String getFontFamily() {
    return fontFamily;
  }

  public int getFontStyle() {
    return fontStyle;
  }

  public int getFontSize() {
    return fontSize;
  }

  public int getTextUOffset() {
    return textUOffset;
  }

  public int getTextVOffset() {
    return textVOffset;
  }

  public static final String getPatternsAndMaterialTypes() {
    return PaMT;
  }

  // ===== TOSTRING =====
  private static String blockNumber(int index) {
    return (index < 9 ? "0" : "") + (index + 1);
  }

  private static void appendImageLayer(StringBuilder sb, ImageLayer l, String pad) {
    sb.append(pad).append("useImageOverlay = ").append(l.enabled).append(";\n");
    sb.append(pad).append("imagePath = \"").append(l.imagePath).append("\";\n");
    sb.append(pad).append("imageWidth = ").append(l.imageWidth).append(";\n");
    sb.append(pad).append("imageHeight = ").append(l.imageHeight).append(";\n");
    sb.append(pad).append("imageUOffset = ").append(l.imageUOffset).append(";\n");
    sb.append(pad).append("imageVOffset = ").append(l.imageVOffset).append(";\n");
    // Written only when used, so the output of old scenes does not change
    if (l.imageRotateX != 0f || l.imageRotateY != 0f) {
      sb.append(pad).append("imageRotateX = ").append(l.imageRotateX).append(";\n");
      sb.append(pad).append("imageRotateY = ").append(l.imageRotateY).append(";\n");
    }
  }

  private static void appendTextLayer(StringBuilder sb, TextLayer l, String pad) {
    sb.append(pad).append("useTextOverlay = ").append(l.enabled).append(";\n");
    sb.append(pad).append("word = ").append(l.word).append(";\n");
    sb.append(pad)
        .append("textColor = ")
        .append(ColorUtil.toColorString(l.textColor))
        .append(";\n");
    sb.append(pad)
        .append("gradientColor = ")
        .append(ColorUtil.toColorString(l.gradientColor))
        .append(";\n");
    sb.append(pad).append("gradientType = ").append(l.gradientType).append(";\n");
    sb.append(pad).append("fontFamily = ").append(l.fontFamily).append(";\n");
    sb.append(pad).append("fontStyle = ").append(l.fontStyle).append(";\n");
    sb.append(pad).append("fontSize = ").append(l.fontSize).append(";\n");
    sb.append(pad).append("textUOffset = ").append(l.textUOffset).append(";\n");
    sb.append(pad).append("textVOffset = ").append(l.textVOffset).append(";\n");
    // Written only when used, so the output of old scenes does not change
    if (l.textRotateX != 0f || l.textRotateY != 0f) {
      sb.append(pad).append("textRotateX = ").append(l.textRotateX).append(";\n");
      sb.append(pad).append("textRotateY = ").append(l.textRotateY).append(";\n");
    }
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("GeneratedMaterial generated {\n");
    sb.append("        color1 = ").append(ColorUtil.toColorString(color1)).append(";\n");
    sb.append("        color2 = ").append(ColorUtil.toColorString(color2)).append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        roughness = ").append(roughness).append(";\n");
    sb.append("        pattern = ").append(pattern).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        patternFrequency = ").append(patternFrequency).append(";\n");
    sb.append("        materialType = ").append(materialType).append(";\n");
    sb.append("        useFresnel = ").append(useFresnel).append(";\n");
    sb.append("        fresnelF0 = ").append(fresnelF0).append(";\n");
    sb.append("        useNormalMap = ").append(useNormalMap).append(";\n");
    sb.append("        useDisplacement = ").append(useDisplacement).append(";\n");
    sb.append("        displacementScale = ").append(displacementScale).append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        diffuseCoeff = ").append(diffuseCoeff).append(";\n");
    sb.append("        specularCoeff = ").append(specularCoeff).append(";\n");
    sb.append("        advancedShading = ").append(advancedShading).append(";\n");
    // Written only when enabled, so the output of old scenes does not change
    if (smoothSampling) {
      sb.append("        smoothSampling = true;\n");
    }
    if (overlayLighting) {
      sb.append("        overlayLighting = true;\n");
    }
    if (planarOverlay) {
      sb.append("        planarOverlay = true;\n");
      sb.append("        planeWidth = ").append(planeWidth).append(";\n");
      sb.append("        planeHeight = ").append(planeHeight).append(";\n");
      // Written only for XZ, so the output of old scenes does not change
      if (planarAxis == PLANAR_XZ) {
        sb.append("        planarAxis = XZ;\n");
      }
    }
    if (extraImageLayers.isEmpty() && extraTextLayers.isEmpty()) {
      // Single overlay: the original flat format
      sb.append("        # IMAGE OVERLAY BLOCK;\n");
      appendImageLayer(sb, firstImageLayer(), "        ");
      sb.append("        # TEXT OVERLAY BLOCK;\n");
      appendTextLayer(sb, firstTextLayer(), "        ");
    } else {
      // Multiple overlays: one bracketed block per layer
      List<ImageLayer> images = getImageOverlays();
      for (int i = 0; i < images.size(); i++) {
        sb.append("        # IMAGE OVERLAY BLOCK-").append(blockNumber(i)).append("\n");
        sb.append("        [\n");
        appendImageLayer(sb, images.get(i), "            ");
        sb.append("        ];\n");
      }
      List<TextLayer> texts = getTextOverlays();
      for (int i = 0; i < texts.size(); i++) {
        sb.append("        # TEXT OVERLAY BLOCK-").append(blockNumber(i)).append("\n");
        sb.append("        [\n");
        appendTextLayer(sb, texts.get(i), "            ");
        sb.append("        ];\n");
      }
    }
    // Closing brace of the material block; the owning shape appends ";" after it
    sb.append("    }");
    return sb.toString();
  }
}
