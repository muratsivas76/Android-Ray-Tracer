package net.murat.material;

import android.graphics.Bitmap;
import net.murat.light.Light;
import net.murat.light.MuratAmbientLight;
import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;
import net.murat.util.ColorUtil;

/**
 * GlassMaterial glass ball with a painted overlay: text, emoji and an optional image. It works
 * exactly like PureDielectricTextMaterial, only the glass underneath is the stylized GlassMaterial.
 *
 * <p>The text layer is a normal TextMaterial, so every text option works exactly the same way. Get
 * it with getTextLayer() and use its setters. The image lies under the text.
 *
 * <p>The image is loaded by the caller (scene parser) and handed over with setImage(). Its path is
 * kept only so that toString() can write it back to the scene file.
 *
 * <p>imageWidth and imageHeight are in object units. If both are set the image is stretched to
 * them. If only one is set the other follows the aspect ratio. If both are 0, imageSize is used.
 *
 * <p>A backgroundColor with non zero alpha paints the whole surface, as in TextMaterial.
 *
 * <p>overlayMode chooses where the text and the image are painted: 0 on the surface of the ball
 * (default), 1 inside the ball only, 2 both. The inner layer lies on a plane through the ball,
 * perpendicular to the local Z axis of the shape. innerDepth moves that plane along the axis (in
 * radii, 0 = center), innerOpacity fades the layer and innerLens (0..1) decides how strongly the
 * layer is magnified and bent like the view through the glass. The inner layer is drawn by the
 * camera rays only, like the see-through layer of GlassMaterial. It is meant for spheres.
 *
 * <p>innerMatrix = translate(x, y, z) * rotate(x, y, z) * scale(x, y, z) places the inner layer
 * freely, in the local space of the shape and in the same way as the transform of a shape. The
 * text and the image are painted on the x/y plane of that matrix, so the layer can be moved,
 * turned and scaled without limit and may reach beyond the ball. The default is the identity.
 */
public class GlassTextMaterial extends GlassMaterial {

  private static final double BACK_EPSILON = 1e-6;

  /** overlayMode: text and image on the surface of the ball (default). */
  public static final int MODE_SURFACE = 0;

  /** overlayMode: text and image inside the ball only. */
  public static final int MODE_INNER = 1;

  /** overlayMode: text and image on the surface and inside the ball. */
  public static final int MODE_BOTH = 2;

  private final TextMaterial textLayer;
  private final Light rawLight = new MuratAmbientLight(0xFFFFFFFF, 1.0);
  private final Point3 tempLocalPoint = new Point3();

  private Matrix4 inverseTransform = new Matrix4();
  private volatile int overlayBackground = 0x00000000; // painted under the image, see detachBackground()
  private double overlayAmbient = 0.45; // 1.0 = overlay ignores the lights
  private boolean isTriangleEtc = false;

  // Inner overlay: text and image painted inside the ball instead of on its surface
  private Matrix4 forwardTransform = new Matrix4(); // object space to world space
  private final Point3 innerLocalPoint = new Point3();
  private final Point3 innerWorldPoint = new Point3();
  private int overlayMode = MODE_SURFACE;
  private double innerDepth = 0.0; // in radii, 0 = center, positive toward local +Z
  private double innerOpacity = 1.0;
  private double innerLens = 0.5; // 0 = plain view, 1 = same magnification as the see-through layer
  private static final String DEFAULT_INNER_MATRIX =
      "translate(0, 0, 0) * rotate(0, 0, 0) * scale(1, 1, 1)";
  private String innerMatrixText = DEFAULT_INNER_MATRIX; // kept as written, for toString
  private Matrix4 innerMatrix = new Matrix4(); // layer space to object space
  private Matrix4 innerInverse = new Matrix4(); // object space to layer space
  private final Vector3 innerWorldNormal = new Vector3(0.0, 0.0, 1.0);
  private final Point3 innerTmpA = new Point3();
  private final Point3 innerTmpB = new Point3();
  private final Point3 innerLayerA = new Point3();
  private final Point3 innerLayerB = new Point3();

  private String imagePath = "";
  private int[] imagePixels;
  private int imageWidth;
  private int imageHeight;
  private double imageSize = 0.0; // image height in object units, 0 = fit the billboard
  private double imageOffsetX = 0.0; // fraction of billboardWidth, positive moves right
  private double imageOffsetY = 0.0; // fraction of billboardHeight, positive moves up
  private double imageDrawWidth = 0.0; // "imageWidth" in scene files, 0 = automatic
  private double imageDrawHeight = 0.0; // "imageHeight" in scene files, 0 = automatic

  public GlassTextMaterial(String text) {
    super();
    this.textLayer = createTextLayer(text);
  }

  public GlassTextMaterial(
      String text,
      int glassColor,
      int specularColor,
      double ior,
      double transparency,
      double absorptionDistance,
      double shininess,
      double specularStrength) {
    super(
        glassColor,
        specularColor,
        ior,
        transparency,
        absorptionDistance,
        shininess,
        specularStrength);
    this.textLayer = createTextLayer(text);
  }

  private static TextMaterial createTextLayer(String text) {
    TextMaterial layer = new TextMaterial(text == null ? "" : text);
    // Text on the far side would show through the glass mirrored, so it is off by default
    layer.setReflectedText(false);
    return layer;
  }

  /**
   * Returns the unlit overlay color (0xAARRGGBB) at a world point: text over image. Alpha 0 means
   * clear glass. In overlayMode 1 (inside only) nothing is painted on the surface, so the alpha is
   * always 0.
   */
  public int getOverlayColor(Point3 point, Vector3 normal) {
    if (overlayMode == MODE_INNER) {
      return 0x00000000;
    }
    return paintOverlay(point, normal);
  }

  /** Text over image over background at a world point, whatever the overlayMode is. */
  private int paintOverlay(Point3 point, Vector3 normal) {
    detachBackground();
    // The text layer has no background of its own now, so this is the text only
    int result = textLayer.getColorAt(point, normal, rawLight, point);
    if ((result >>> 24) == 255) {
      return result;
    }
    // Order from bottom to top: background, image, text
    if (imagePixels != null) {
      inverseTransform.transformPoint(point, tempLocalPoint);
      boolean farSide =
          !textLayer.isReflectedText() && !isTriangleEtc && tempLocalPoint.z < -BACK_EPSILON;
      if (!farSide) {
        result = over(result, sampleImage());
      }
    }
    // Like TextMaterial, the background covers the whole surface, the far side included
    return over(result, overlayBackground);
  }

  /** Source-over blend of two 0xAARRGGBB colors (not premultiplied). */
  private static int over(int top, int bottom) {
    int topAlpha = top >>> 24;
    if (topAlpha == 255 || (bottom >>> 24) == 0) {
      return top;
    }
    if (topAlpha == 0) {
      return bottom;
    }
    double a = topAlpha / 255.0;
    double rest = (bottom >>> 24) / 255.0 * (1.0 - a);
    double alpha = a + rest;
    int r = (int) ((((top >> 16) & 0xFF) * a + ((bottom >> 16) & 0xFF) * rest) / alpha + 0.5);
    int g = (int) ((((top >> 8) & 0xFF) * a + ((bottom >> 8) & 0xFF) * rest) / alpha + 0.5);
    int b = (int) (((top & 0xFF) * a + (bottom & 0xFF) * rest) / alpha + 0.5);
    return ((int) (alpha * 255.0 + 0.5) << 24) | (r << 16) | (g << 8) | b;
  }

  /**
   * TextMaterial paints a non transparent background over the whole surface, which would hide the
   * image. So the background is taken out of the text layer and kept here, and it is painted
   * under the image instead. Whoever sets the background on the text layer, it is moved on the
   * next use.
   */
  private void detachBackground() {
    if ((textLayer.getBackgroundColor() >>> 24) == 0) {
      return;
    }
    synchronized (this) {
      int bg = textLayer.getBackgroundColor();
      if ((bg >>> 24) != 0) {
        overlayBackground = bg;
        textLayer.setBackgroundColor(0x00000000);
      }
    }
  }

  /**
   * Bilinear sample of the image, projected along the same axis as the text. The local point must
   * already be in tempLocalPoint.
   */
  private int sampleImage() {

    double boxWidth = textLayer.getBillboardWidth();
    double boxHeight = textLayer.getBillboardHeight();
    double x = tempLocalPoint.x - imageOffsetX * boxWidth;
    double y = (isTriangleEtc ? tempLocalPoint.z : tempLocalPoint.y) - imageOffsetY * boxHeight;

    // Object units covered by one image pixel, per axis
    double unit =
        imageSize > 0.0
            ? imageSize / imageHeight
            : Math.min(boxWidth / imageWidth, boxHeight / imageHeight);
    double unitX = unit;
    double unitY = unit;
    if (imageDrawWidth > 0.0) {
      unitX = imageDrawWidth / imageWidth;
      unitY = imageDrawHeight > 0.0 ? imageDrawHeight / imageHeight : unitX;
    } else if (imageDrawHeight > 0.0) {
      unitY = imageDrawHeight / imageHeight;
      unitX = unitY;
    }

    double tx = x / unitX + imageWidth / 2.0 - 0.5;
    double ty = (isTriangleEtc ? y : -y) / unitY + imageHeight / 2.0 - 0.5;

    if (tx <= -1.0 || ty <= -1.0 || tx >= imageWidth || ty >= imageHeight) {
      return 0x00000000;
    }

    int x0 = (int) Math.floor(tx);
    int y0 = (int) Math.floor(ty);
    double fx = tx - x0;
    double fy = ty - y0;

    int c00 = texel(x0, y0);
    int c10 = texel(x0 + 1, y0);
    int c01 = texel(x0, y0 + 1);
    int c11 = texel(x0 + 1, y0 + 1);

    // Colors are weighted by their alpha, so transparent texels do not darken the edges
    double w00 = (1.0 - fx) * (1.0 - fy) * (c00 >>> 24);
    double w10 = fx * (1.0 - fy) * (c10 >>> 24);
    double w01 = (1.0 - fx) * fy * (c01 >>> 24);
    double w11 = fx * fy * (c11 >>> 24);
    double alpha = w00 + w10 + w01 + w11;
    if (alpha <= 0.0) {
      return 0x00000000;
    }

    int color = (int) (alpha + 0.5) << 24;
    for (int shift = 16; shift >= 0; shift -= 8) {
      double sum =
          ((c00 >> shift) & 0xFF) * w00
              + ((c10 >> shift) & 0xFF) * w10
              + ((c01 >> shift) & 0xFF) * w01
              + ((c11 >> shift) & 0xFF) * w11;
      color |= (int) (sum / alpha + 0.5) << shift;
    }
    return color;
  }

  private int texel(int x, int y) {
    if (x < 0 || y < 0 || x >= imageWidth || y >= imageHeight) {
      return 0x00000000;
    }
    return imagePixels[y * imageWidth + x];
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = tm != null ? tm : new Matrix4();
    textLayer.setObjectTransform(tm);
    // The forward matrix brings a point of the inner layer back to world space
    Matrix4 forward = new Matrix4();
    if (!this.inverseTransform.inverse(forward)) {
      forward.setIdentity();
    }
    this.forwardTransform = forward;
    updateInnerGeometry();
  }

  // ===== SETTERS/GETTERS =====

  public TextMaterial getTextLayer() {
    return textLayer;
  }

  /** Background color (0xAARRGGBB) painted under the image and the text. */
  public int getBackgroundColor() {
    detachBackground();
    return overlayBackground;
  }

  public void setBackgroundColor(int color) {
    synchronized (this) {
      overlayBackground = color;
      textLayer.setBackgroundColor(0x00000000);
    }
  }

  /** Keeps the path for toString() and copies the pixels. The bitmap is not recycled here. */
  public void setImage(String imagePath, Bitmap bitmap) {
    this.imagePath = imagePath == null ? "" : imagePath;
    this.imagePixels = null;
    if (bitmap == null) {
      return;
    }
    this.imageWidth = bitmap.getWidth();
    this.imageHeight = bitmap.getHeight();
    int[] pixels = new int[imageWidth * imageHeight];
    bitmap.getPixels(pixels, 0, imageWidth, 0, 0, imageWidth, imageHeight);
    this.imagePixels = pixels;
  }

  public String getImagePath() {
    return imagePath;
  }

  public double getImageSize() {
    return imageSize;
  }

  public void setImageSize(double imageSize) {
    this.imageSize = Math.max(0.0, imageSize);
  }

  /** Drawn image width in object units, the "imageWidth" scene parameter. */
  public double getImageWidth() {
    return imageDrawWidth;
  }

  public void setImageWidth(double width) {
    this.imageDrawWidth = Math.max(0.0, width);
  }

  /** Drawn image height in object units, the "imageHeight" scene parameter. */
  public double getImageHeight() {
    return imageDrawHeight;
  }

  public void setImageHeight(double height) {
    this.imageDrawHeight = Math.max(0.0, height);
  }

  public double getImageOffsetX() {
    return imageOffsetX;
  }

  public double getImageOffsetY() {
    return imageOffsetY;
  }

  public void setImageOffset(double imageOffsetX, double imageOffsetY) {
    this.imageOffsetX = imageOffsetX;
    this.imageOffsetY = imageOffsetY;
  }

  public double getOverlayAmbient() {
    return overlayAmbient;
  }

  public void setOverlayAmbient(double overlayAmbient) {
    this.overlayAmbient = Math.max(0.0, Math.min(1.0, overlayAmbient));
  }

  /** 0 = on the surface (default), 1 = inside the ball only, 2 = both. */
  public int getOverlayMode() {
    return overlayMode;
  }

  public void setOverlayMode(int overlayMode) {
    this.overlayMode = Math.max(MODE_SURFACE, Math.min(MODE_BOTH, overlayMode));
  }

  /** Position of the inner plane along the local Z axis, in radii (0 = center). */
  public double getInnerDepth() {
    return innerDepth;
  }

  public void setInnerDepth(double innerDepth) {
    this.innerDepth = Math.max(-0.95, Math.min(0.95, innerDepth));
  }

  public double getInnerOpacity() {
    return innerOpacity;
  }

  public void setInnerOpacity(double innerOpacity) {
    this.innerOpacity = Math.max(0.0, Math.min(1.0, innerOpacity));
  }

  /** 0 = the inner layer is seen without magnification, 1 = like the see-through layer. */
  public double getInnerLens() {
    return innerLens;
  }

  public void setInnerLens(double innerLens) {
    this.innerLens = Math.max(0.0, Math.min(1.0, innerLens));
  }

  /** True when text and image are also painted inside the ball (overlayMode 1 or 2). */
  public boolean hasInnerOverlay() {
    return overlayMode != MODE_SURFACE;
  }

  /**
   * Returns the unlit overlay color (0xAARRGGBB) of the inner layer at a world point inside the
   * ball. Only the object space x and y of the point count: the point is moved onto the object
   * space plane z = 0 first, so the layer is the same at every innerDepth and the back side test
   * of the text does not hide it. Alpha 0 means nothing is painted there.
   */
  public int getInnerOverlayColor(Point3 point, Vector3 normal) {
    inverseTransform.transformPoint(point, innerLocalPoint);
    innerLocalPoint.z = 0.0;
    forwardTransform.transformPoint(innerLocalPoint, innerWorldPoint);
    return paintOverlay(innerWorldPoint, normal);
  }

  /**
   * Sets the free placement of the inner layer, written like a shape transform:
   * translate(x, y, z) * rotate(x, y, z) * scale(x, y, z). The matrix moves the layer inside the
   * local space of the shape. A text that cannot be read is ignored and the old matrix stays.
   */
  public void setInnerMatrix(String matrixText) {
    if (matrixText == null) {
      return;
    }
    String clean = matrixText.trim();
    while (clean.endsWith(";")) {
      clean = clean.substring(0, clean.length() - 1).trim();
    }
    if (clean.length() == 0) {
      return;
    }
    try {
      this.innerMatrix = Matrix4.createMatrixFromString(clean);
      this.innerMatrixText = clean;
    } catch (RuntimeException e) {
      return;
    }
    updateInnerGeometry();
  }

  /** The inner matrix as written in the scene text. */
  public String getInnerMatrixText() {
    return innerMatrixText;
  }

  /** Recomputes the inverse of the inner matrix and the world normal of the layer. */
  private void updateInnerGeometry() {
    Matrix4 inv = new Matrix4();
    if (!innerMatrix.inverse(inv)) {
      inv.setIdentity();
    }
    this.innerInverse = inv;

    // World normal = cross product of the two transformed axes of the layer, which stays correct
    // for a non uniform scale
    Matrix4 layerToWorld = new Matrix4();
    forwardTransform.multiply(innerMatrix, layerToWorld);
    Point3 o = layerToWorld.transformPoint(new Point3(0.0, 0.0, 0.0), new Point3());
    Point3 ex = layerToWorld.transformPoint(new Point3(1.0, 0.0, 0.0), new Point3());
    Point3 ey = layerToWorld.transformPoint(new Point3(0.0, 1.0, 0.0), new Point3());
    double ax = ex.x - o.x;
    double ay = ex.y - o.y;
    double az = ex.z - o.z;
    double bx = ey.x - o.x;
    double by = ey.y - o.y;
    double bz = ey.z - o.z;
    double nx = ay * bz - az * by;
    double ny = az * bx - ax * bz;
    double nz = ax * by - ay * bx;
    double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
    if (len < 1e-12) {
      innerWorldNormal.set(0.0, 0.0, 1.0);
    } else {
      innerWorldNormal.set(nx / len, ny / len, nz / len);
    }
  }

  /** World space normal of the inner layer (unit length). */
  public void getInnerWorldNormal(Vector3 out) {
    out.set(innerWorldNormal);
  }

  /**
   * Sends a ray at the inner layer and returns its unlit color (0xAARRGGBB, alpha 0 = nothing).
   * The layer is the x/y plane of innerMatrix, shifted by innerDepth radii along the local Z axis
   * of the shape. Text and image are painted on that plane with layer coordinates, so the matrix
   * moves, turns and scales them. The layer is not limited by the ball.
   *
   * @param origin ray origin in world space
   * @param dir ray direction in world space, unit length
   * @param radius radius of the ball, the unit of innerDepth
   * @param minT hits closer than this distance along the ray are ignored
   * @param hitOut receives the world space point where the ray meets the layer
   */
  public int sampleInnerLayer(
      Point3 origin, Vector3 dir, double radius, double minT, Point3 hitOut) {
    // World ray to object space. Both ends go through the same affine map, so the ray
    // parameter t is the same distance in every space.
    inverseTransform.transformPoint(origin, innerTmpA);
    innerTmpB.set(origin.x + dir.x, origin.y + dir.y, origin.z + dir.z);
    inverseTransform.transformPoint(innerTmpB);

    // innerDepth moves the layer along the local Z axis
    double shift = innerDepth * radius;
    innerTmpA.z -= shift;
    innerTmpB.z -= shift;

    // Object space to layer space
    innerInverse.transformPoint(innerTmpA, innerLayerA);
    innerInverse.transformPoint(innerTmpB, innerLayerB);

    double dz = innerLayerB.z - innerLayerA.z;
    if (Math.abs(dz) < 1e-9) {
      return 0; // the layer is seen edge on
    }
    double t = -innerLayerA.z / dz;
    if (t <= minT) {
      return 0;
    }
    // Seen from behind the layer is hidden, unless the text layer is set to be reflected
    if (innerLayerA.z < 0.0 && !textLayer.isReflectedText()) {
      return 0;
    }

    double lx = innerLayerA.x + t * (innerLayerB.x - innerLayerA.x);
    double ly = innerLayerA.y + t * (innerLayerB.y - innerLayerA.y);
    hitOut.set(origin.x + dir.x * t, origin.y + dir.y * t, origin.z + dir.z * t);

    // Paint at the layer coordinates, taken as a point of the object space plane z = 0
    innerLocalPoint.set(lx, ly, 0.0);
    forwardTransform.transformPoint(innerLocalPoint, innerWorldPoint);
    return paintOverlay(innerWorldPoint, innerWorldNormal);
  }

  public void setTriangleEtc(boolean triangleEtc) {
    this.isTriangleEtc = triangleEtc;
    textLayer.setTriangleEtc(triangleEtc);
  }

  @Override
  public String toString() {
    TextMaterial t = textLayer;
    StringBuilder sb = new StringBuilder();
    sb.append("GlassTextMaterial gtm {\n");
    line(sb, "glassColor", ColorUtil.toColorString(getGlassColor()));
    line(sb, "specularColor", ColorUtil.toColorString(getSpecularColor()));
    line(sb, "ior", String.valueOf(getIndexOfRefraction()));
    line(sb, "transparency", String.valueOf(getTransparency()));
    line(sb, "absorptionDistance", String.valueOf(getAbsorptionDistance()));
    line(sb, "shininess", String.valueOf(getShininess()));
    line(sb, "specularStrength", String.valueOf(getSpecularStrength()));
    line(sb, "upperHemisphereColor", String.valueOf(isUpperHemisphereColor()));
    line(sb, "trappedLightLevel", String.valueOf(getTrappedLightLevel()));
    appendArtParameters(sb);
    line(sb, "text", t.getText().replace('\n', '|'));
    line(sb, "fontName", t.getFontName());
    line(sb, "fontStyle", String.valueOf(t.getFontStyle()));
    line(sb, "textSize", String.valueOf(t.getTextSize()));
    line(sb, "foregroundColor", ColorUtil.toColorString(t.getForegroundColor()));
    line(sb, "backgroundColor", ColorUtil.toColorString(getBackgroundColor()));
    line(sb, "useGradient", String.valueOf(t.isUseGradient()));
    line(sb, "gradientColor", ColorUtil.toColorString(t.getGradientColor()));
    line(sb, "gradientAngle", String.valueOf(t.getGradientAngle()));
    line(sb, "outlineColor", ColorUtil.toColorString(t.getOutlineColor()));
    line(sb, "outlineWidth", String.valueOf(t.getOutlineWidth()));
    line(sb, "lineSpacing", String.valueOf(t.getLineSpacing()));
    line(sb, "align", String.valueOf(t.getAlign()));
    line(sb, "offsetX", String.valueOf(t.getOffsetX()));
    line(sb, "offsetY", String.valueOf(t.getOffsetY()));
    line(sb, "isReflectedText", String.valueOf(t.isReflectedText()));
    line(sb, "billboardWidth", String.valueOf(t.getBillboardWidth()));
    line(sb, "billboardHeight", String.valueOf(t.getBillboardHeight()));
    line(sb, "overlayAmbient", String.valueOf(overlayAmbient));
    line(sb, "overlayMode", String.valueOf(overlayMode));
    line(sb, "innerDepth", String.valueOf(innerDepth));
    line(sb, "innerOpacity", String.valueOf(innerOpacity));
    line(sb, "innerLens", String.valueOf(innerLens));
    line(sb, "innerMatrix", innerMatrixText);
    if (imagePath.length() > 0) {
      line(sb, "imagePath", imagePath);
      line(sb, "imageSize", String.valueOf(imageSize));
      line(sb, "imageOffsetX", String.valueOf(imageOffsetX));
      line(sb, "imageOffsetY", String.valueOf(imageOffsetY));
      line(sb, "imageWidth", String.valueOf(imageDrawWidth));
      line(sb, "imageHeight", String.valueOf(imageDrawHeight));
    }
    sb.append("    }");
    return sb.toString();
  }

  private static void line(StringBuilder sb, String name, String value) {
    sb.append("        ").append(name).append(" = ").append(value).append(";\n");
  }
}
