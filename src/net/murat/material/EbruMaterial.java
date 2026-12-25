package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * EbruMaterial - Turkish paper marbling computed the way it is made on the tray.
 *
 * <p>Paint drops are dropped one after another, each one pushing the earlier paint aside, then
 * combs are pulled through the surface. For a shading point the operations are undone in reverse
 * order until the drop that owns the point is found. Everything works in three dimensions, so there
 * are no seams on any shape, and the pattern follows translate, rotate and scale.
 *
 * <p>Styles: 0 battal (drops only), 1 gelgit (back and forth), 2 tarakli (fine comb), 3 bulbul
 * yuvasi (nightingale nest swirls).
 *
 * <p>Garbage free during rendering.
 */
public class EbruMaterial implements Material {

  public static final int BATTAL = 0;
  public static final int GELGIT = 1;
  public static final int TARAKLI = 2;
  public static final int BULBUL_YUVASI = 3;

  // Half size of the tray volume, larger shapes mirror it
  private static final double TRAY = 1.3;
  private static final int MAX_DROPS = 800;

  private int[] palette;
  private int groundColor;
  private int goldColor = 0xFFE8B84A;
  private int style;
  private double patternScale;
  private int dropCount;
  private int seed;
  private double combStrength = 1.0;
  private double goldAmount = 0.5;
  private double gloss = 0.6;

  // Drop table, rebuilt only when a related setting changes
  private double[] dropX;
  private double[] dropY;
  private double[] dropZ;
  private double[] dropRadius;
  private int[] dropColor;

  private Matrix4 objectTransform = new Matrix4();

  // ===== SCRATCH OBJECTS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempProps = new LightProperties();

  // The engine asks for the same point once per light, so the paint lookup is cached
  private boolean cacheValid = false;
  private double cacheX, cacheY, cacheZ;
  private int cacheColor;
  private boolean cacheGold;

  public EbruMaterial() {
    this(GELGIT);
  }

  public EbruMaterial(int style) {
    this(
        new int[] {0xFF1B2A5C, 0xFF9E1F32, 0xFFD99A0B, 0xFF1F6650, 0xFFF4EBD6},
        0xFF2B5C7A,
        style,
        1.0,
        320,
        1453);
  }

  public EbruMaterial(
      int[] palette,
      int groundColor,
      int style,
      double patternScale,
      int dropCount,
      int seed) {
    this.palette = copyPalette(palette);
    this.groundColor = groundColor;
    this.style = style;
    this.patternScale = patternScale;
    this.dropCount = dropCount;
    this.seed = seed;
    buildDrops();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.objectTransform = tm == null ? new Matrix4() : tm;
    this.cacheValid = false;
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    // Pattern coordinates in object space, lighting in world space
    objectTransform.transformPoint(point, tempPoint);
    updatePaint(
        tempPoint.x * patternScale, tempPoint.y * patternScale, tempPoint.z * patternScale);

    double sr = (cacheColor >> 16) & 0xFF;
    double sg = (cacheColor >> 8) & 0xFF;
    double sb = cacheColor & 0xFF;

    LightProperties.getLightProperties(light, point, tempProps);
    tempLightDir.set(tempProps.direction);
    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;
    double intensity = tempProps.intensity;

    if (tempLightDir.lengthSquared() == 0.0) {
      double a = 0.32 * intensity;
      return pack(sr * a * lightR, sg * a * lightG, sb * a * lightB);
    }

    tempNormal.set(normal).normalize();
    tempViewDir
        .set(viewerPoint.x - point.x, viewerPoint.y - point.y, viewerPoint.z - point.z)
        .normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    double wrap = clamp01((tempNormal.dot(tempLightDir) + 0.25) / 1.25);
    double diffuse = (0.85 * wrap + 0.08) * intensity;

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempNormal.dot(tempHalfVec));
    double rim = 1.0 - clamp01(tempNormal.dot(tempViewDir));
    double sheen = rim * rim * rim * gloss * 80.0 * Math.min(1.0, intensity);

    double r, g, b;
    if (cacheGold) {
      // Gold leaf reflects in its own color
      double metal = (Math.pow(nh, 40.0) * 1.3 + Math.pow(nh, 6.0) * 0.45) * intensity;
      r = sr * (diffuse * 0.75 + metal) + sheen;
      g = sg * (diffuse * 0.75 + metal) + sheen;
      b = sb * (diffuse * 0.75 + metal) + sheen;
    } else {
      double spec =
          (Math.pow(nh, 200.0) + Math.pow(nh, 25.0) * 0.14) * gloss * 255.0 * intensity;
      r = sr * diffuse + spec + sheen;
      g = sg * diffuse + spec + sheen;
      b = sb * diffuse + spec + sheen;
    }

    return pack(r * lightR, g * lightG, b * lightB);
  }

  /** Undoes the tray operations and finds the paint at the given pattern point. */
  private void updatePaint(double x, double y, double z) {
    if (cacheValid && x == cacheX && y == cacheY && z == cacheZ) {
      return;
    }
    cacheX = x;
    cacheY = y;
    cacheZ = z;
    cacheValid = true;

    // A slow breathing of the water surface
    x += 0.035 * Math.sin(y * 5.3 + z * 2.1);
    y += 0.035 * Math.sin(z * 4.7 + x * 2.6);
    z += 0.035 * Math.sin(x * 5.9 + y * 1.7);

    // Operations are undone in reverse order: the last comb first
    if (style == BULBUL_YUVASI) {
      double spacing = 0.72;
      double cx = (Math.floor(x / spacing) + 0.5) * spacing;
      double cy = (Math.floor(y / spacing) + 0.5) * spacing;
      double dx = x - cx;
      double dy = y - cy;
      double fall = clamp01(1.0 - Math.sqrt(dx * dx + dy * dy) / (spacing * 0.5));
      double angle = -7.5 * combStrength * fall * fall;
      double c = Math.cos(angle);
      double s = Math.sin(angle);
      x = cx + dx * c - dy * s;
      y = cy + dx * s + dy * c;
    }
    if (style == TARAKLI) {
      y -= 0.16 * combStrength * tine(x, 0.22, 0.035);
    }
    if (style == GELGIT || style == TARAKLI || style == BULBUL_YUVASI) {
      x -= 0.34 * combStrength * (tine(y, 0.56, 0.07) - tine(y + 0.28, 0.56, 0.07));
    }

    x = mirror(x);
    y = mirror(y);
    z = mirror(z);

    // Then the drops, newest first
    for (int i = dropX.length - 1; i >= 0; i--) {
      double dx = x - dropX[i];
      double dy = y - dropY[i];
      double dz = z - dropZ[i];
      double radius = dropRadius[i];
      double d2 = dx * dx + dy * dy + dz * dz;

      if (d2 <= radius * radius) {
        // A thin gold edge around some of the drops
        double edge = radius * (1.0 - 0.07 * goldAmount);
        cacheGold = goldAmount > 0.0 && (i % 3 == 0) && d2 > edge * edge;
        cacheColor = cacheGold ? goldColor : grain(dropColor[i], x, y, z);
        return;
      }

      // Move the point back to where it was before this drop landed
      double d = Math.sqrt(d2);
      double k = Math.cbrt(1.0 - radius * radius * radius / (d2 * d));
      x = dropX[i] + dx * k;
      y = dropY[i] + dy * k;
      z = dropZ[i] + dz * k;
    }

    cacheGold = false;
    cacheColor = grain(groundColor, x, y, z);
  }

  /** Pull of the nearest comb tooth, strongest on the tooth itself. */
  private static double tine(double v, double spacing, double sharpness) {
    double d = Math.abs(v - Math.rint(v / spacing) * spacing);
    return sharpness / (sharpness + d);
  }

  /** Continuous mirrored repeat of the tray. */
  private static double mirror(double v) {
    double period = 4.0 * TRAY;
    double t = v + TRAY;
    t -= Math.floor(t / period) * period;
    return (t > 2.0 * TRAY ? period - t : t) - TRAY;
  }

  /** Fine pigment speckle. */
  private static int grain(int color, double x, double y, double z) {
    double n =
        hash(
            (int) Math.floor(x * 90.0),
            (int) Math.floor(y * 90.0),
            (int) Math.floor(z * 90.0));
    double f = 0.93 + 0.14 * n;
    return pack(((color >> 16) & 0xFF) * f, ((color >> 8) & 0xFF) * f, (color & 0xFF) * f);
  }

  private void buildDrops() {
    int count = Math.max(1, Math.min(MAX_DROPS, dropCount));
    dropX = new double[count];
    dropY = new double[count];
    dropZ = new double[count];
    dropRadius = new double[count];
    dropColor = new int[count];

    for (int i = 0; i < count; i++) {
      dropX[i] = (hash(i, seed, 1) * 2.0 - 1.0) * TRAY;
      dropY[i] = (hash(i, seed, 2) * 2.0 - 1.0) * TRAY;
      dropZ[i] = (hash(i, seed, 3) * 2.0 - 1.0) * TRAY;
      dropRadius[i] = 0.17 + 0.20 * hash(i, seed, 4);
      dropColor[i] = palette[(int) (hash(i, seed, 5) * palette.length) % palette.length];
    }
    cacheValid = false;
  }

  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1103515245;
    h ^= h >>> 16;
    return (h & 0x7fffffff) / 2147483647.0;
  }

  private static int[] copyPalette(int[] source) {
    if (source == null || source.length == 0) {
      return new int[] {0xFF1B2A5C, 0xFFF4EBD6};
    }
    return source.clone();
  }

  private static double clamp01(double v) {
    return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
  }

  private static int pack(double r, double g, double b) {
    int ir = r <= 0.0 ? 0 : (r >= 255.0 ? 255 : (int) r);
    int ig = g <= 0.0 ? 0 : (g >= 255.0 ? 255 : (int) g);
    int ib = b <= 0.0 ? 0 : (b >= 255.0 ? 255 : (int) b);
    return 0xFF000000 | (ir << 16) | (ig << 8) | ib;
  }

  @Override
  public double getReflectivity() {
    return 0.05;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.45;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  // ===== GETTERS AND SETTERS =====

  public int[] getPalette() {
    return this.palette.clone();
  }

  public void setPalette(int[] palette) {
    this.palette = copyPalette(palette);
    buildDrops();
  }

  public int getGroundColor() {
    return this.groundColor;
  }

  public void setGroundColor(int groundColor) {
    this.groundColor = groundColor;
    this.cacheValid = false;
  }

  public int getGoldColor() {
    return this.goldColor;
  }

  public void setGoldColor(int goldColor) {
    this.goldColor = goldColor;
    this.cacheValid = false;
  }

  public int getStyle() {
    return this.style;
  }

  public void setStyle(int style) {
    this.style = style;
    this.cacheValid = false;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
    this.cacheValid = false;
  }

  public int getDropCount() {
    return this.dropCount;
  }

  public void setDropCount(int dropCount) {
    this.dropCount = dropCount;
    buildDrops();
  }

  public int getSeed() {
    return this.seed;
  }

  public void setSeed(int seed) {
    this.seed = seed;
    buildDrops();
  }

  public double getCombStrength() {
    return this.combStrength;
  }

  public void setCombStrength(double combStrength) {
    this.combStrength = combStrength;
    this.cacheValid = false;
  }

  public double getGoldAmount() {
    return this.goldAmount;
  }

  public void setGoldAmount(double goldAmount) {
    this.goldAmount = goldAmount;
    this.cacheValid = false;
  }

  public double getGloss() {
    return this.gloss;
  }

  public void setGloss(double gloss) {
    this.gloss = gloss;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("EbruMaterial ebru {\n");
    sb.append("        palette = [");
    for (int i = 0; i < palette.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(ColorUtil.toColorString(palette[i]));
    }
    sb.append("];\n");
    sb.append("        groundColor = ").append(ColorUtil.toColorString(groundColor)).append(";\n");
    sb.append("        goldColor = ").append(ColorUtil.toColorString(goldColor)).append(";\n");
    sb.append("        style = ").append(style).append("; // 0 battal, 1 gelgit, 2 tarakli, 3 bulbul yuvasi\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        dropCount = ").append(dropCount).append(";\n");
    sb.append("        seed = ").append(seed).append(";\n");
    sb.append("        combStrength = ").append(combStrength).append(";\n");
    sb.append("        goldAmount = ").append(goldAmount).append(";\n");
    sb.append("        gloss = ").append(gloss).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
