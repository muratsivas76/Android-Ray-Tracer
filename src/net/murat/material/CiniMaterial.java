package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class CiniMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Tiles per unit


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();
  private final Vector3 tempHalfVec = new Vector3();
  private int accentColor = IZNIK_RED; // Tulips and flower heart
  private double patternU;
  private double patternV;
  private final int baseColorPacked;
  private final int patternColorPacked;
  private final double glossiness;
  private Matrix4 objectInverseTransform;
  private Matrix4 objectTransform;

  private static final int WHITE_REFERENCE = ColorUtil.WHITE;

  public static final int IZNIK_BLUE = 0xFF0066CC;
  public static final int IZNIK_RED = 0xFFCC0033;
  public static final int IZNIK_TURQUOISE = 0xFF009999;
  public static final int IZNIK_WHITE = 0xFFFFFFFF;
  public static final int IZNIK_GREEN = 0xFF00994C;

  // Pre-allocated temp objects
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfway = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public CiniMaterial(int baseColor, int patternColor, double glossiness, Matrix4 invTransform) {
    this.baseColorPacked = baseColor;
    this.patternColorPacked = patternColor;
    this.glossiness = Math.max(0.1, Math.min(1.0, glossiness));
    this.objectInverseTransform = invTransform != null ? invTransform : new Matrix4();
    this.objectTransform = this.objectInverseTransform;
  }

  public CiniMaterial(Matrix4 invTransform) {
    this(IZNIK_WHITE, IZNIK_BLUE, 0.8, invTransform);
  }

  public static CiniMaterial createRedIznik(Matrix4 invTransform) {
    return new CiniMaterial(IZNIK_WHITE, IZNIK_RED, 0.85, invTransform);
  }

  public static CiniMaterial createTurquoiseIznik(Matrix4 invTransform) {
    return new CiniMaterial(IZNIK_WHITE, IZNIK_TURQUOISE, 0.8, invTransform);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
    this.objectTransform = tm;
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewPos) {
    objectTransform.transformPoint(worldPoint, tempPoint);
    double px = tempPoint.x * patternScale;
    double py = tempPoint.y * patternScale;
    double pz = tempPoint.z * patternScale;

    tempNormal.set(worldNormal).normalize();
    tempViewDir.set(viewPos.x - worldPoint.x, viewPos.y - worldPoint.y, viewPos.z - worldPoint.z).normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    LightProperties.getLightProperties(light, worldPoint, tempProps);
    tempLightDir.set(tempProps.direction);
    boolean isAmbient = tempLightDir.lengthSquared() == 0.0;

    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;
    double intensity = tempProps.intensity;

    computeUv(px / patternScale, py / patternScale, pz / patternScale, 1.3 * patternScale);
    int surface = generateCiniPattern(patternU, patternV);

    // Hand made glaze: slight unevenness in color and surface
    double wave = noise(px * 5.0, py * 5.0, pz * 5.0);
    double tone = 0.93 + 0.14 * noise(px * 11.0, py * 11.0, pz * 11.0);
    double sr = ((surface >> 16) & 0xFF) * tone;
    double sg = ((surface >> 8) & 0xFF) * tone;
    double sb = (surface & 0xFF) * tone;

    if (isAmbient) {
      double a = 0.3 * intensity;
      return pack(sr * a * lightR, sg * a * lightG, sb * a * lightB);
    }

    double nl = tempNormal.dot(tempLightDir);
    double diffuse = (0.82 * clamp01((nl + 0.2) / 1.2) + 0.12) * intensity;

    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = clamp01(tempNormal.dot(tempHalfVec) - (wave - 0.5) * 0.012);
    double spec =
        (Math.pow(nh, 320.0) + Math.pow(nh, 40.0) * 0.18) * glossiness * intensity * 255.0;
    double rim = 1.0 - clamp01(tempNormal.dot(tempViewDir));
    double sheen = rim * rim * rim * glossiness * 70.0 * Math.min(1.0, intensity);

    return pack(
        (sr * diffuse + spec + sheen) * lightR,
        (sg * diffuse + spec + sheen) * lightG,
        (sb * diffuse + spec + sheen * 1.2) * lightB);
  }

  /** One Iznik tile: eight petal rosette, corner tulips, leaves and a double border. */
  private int generateCiniPattern(double u, double v) {
    double x = u - Math.floor(u) - 0.5;
    double y = v - Math.floor(v) - 0.5;
    double ax = Math.abs(x);
    double ay = Math.abs(y);
    double r = Math.sqrt(x * x + y * y);
    double a = Math.atan2(y, x);

    int color = baseColorPacked;
    int outline = 0xFF0A1F4D;

    // Turquoise scroll ring around the rosette
    double ring = Math.abs(r - 0.33 - 0.018 * Math.sin(a * 16.0));
    if (ring < 0.016) {
      color = IZNIK_TURQUOISE;
    }

    // Outer petals
    double petals = 0.27 * (0.62 + 0.38 * Math.pow(Math.abs(Math.cos(a * 4.0)), 0.5));
    if (r < petals) {
      color = r > petals - 0.020 ? outline : patternColorPacked;
    }
    // Inner flower, rotated half a step
    double inner = 0.17 * (0.60 + 0.40 * Math.pow(Math.abs(Math.sin(a * 4.0)), 0.6));
    if (r < inner) {
      color = r > inner - 0.016 ? outline : baseColorPacked;
    }
    if (r < 0.085) {
      color = accentColor;
    }
    if (r < 0.032) {
      color = IZNIK_TURQUOISE;
    }

    // Corner tulips shared by neighbouring tiles
    double cx = 0.5 - ax;
    double cy = 0.5 - ay;
    double along = (cx + cy) * 0.7071;
    double across = (cx - cy) * 0.7071;
    double bulb = square((along - 0.135) / 0.085) + square(across / 0.060);
    double sideA = square((along - 0.175) / 0.075) + square((Math.abs(across) - 0.052) / 0.026);
    if (bulb < 1.0 || sideA < 1.0) {
      color = bulb < 0.62 || sideA < 0.5 ? accentColor : outline;
    }
    if (along < 0.055) {
      color = patternColorPacked;
    }

    // Green leaves pointing to the edge middles
    double major = Math.max(ax, ay);
    double minor = Math.min(ax, ay);
    double leaf =
        square((major - 0.40) / 0.065)
            + square((minor - 0.035 - 0.02 * Math.sin(major * 30.0)) / 0.024);
    if (leaf < 1.0) {
      color = IZNIK_GREEN;
    }

    // Double border
    if (major > 0.478) {
      color = patternColorPacked;
    }
    if (major > 0.494) {
      color = baseColorPacked;
    }
    return color;
  }

  private static double square(double v) {
    return v * v;
  }

  @Override
  public double getReflectivity() {
    return glossiness * 0.3;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.4;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setAccentColor(int accentColor) {
    this.accentColor = accentColor;
  }

  public int getAccentColor() {
    return this.accentColor;
  }

  /** Projects object space to 2D: planar on flat faces, cylindrical on curved surfaces. */
  private void computeUv(double px, double py, double pz, double tiles) {
    tempObjectNormal.set(tempNormal);
    objectTransform.transformDirection(tempObjectNormal, tempObjectNormal);
    tempObjectNormal.normalize();
    if (Math.abs(tempObjectNormal.y) > 0.999) {
      patternU = px * tiles;
      patternV = pz * tiles;
    } else if (Math.abs(tempObjectNormal.x) > 0.999) {
      patternU = pz * tiles;
      patternV = py * tiles;
    } else if (Math.abs(tempObjectNormal.z) > 0.999) {
      patternU = px * tiles;
      patternV = py * tiles;
    } else {
      // A whole number of tiles around keeps the wrap seamless
      patternU = Math.atan2(px, pz) / (2.0 * Math.PI) * Math.max(1.0, Math.rint(tiles * 5.0));
      patternV = py * tiles;
    }
  }

  // ===== ZERO-ALLOCATION VALUE NOISE =====
  private static double hash(int x, int y, int z) {
    int h = x * 374761393 + y * 668265263 + z * 1274126177;
    h = (h ^ (h >>> 13)) * 1103515245;
    h ^= h >>> 16;
    return (h & 0x7fffffff) / 2147483647.0;
  }

  private static double noise(double x, double y, double z) {
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double fx = x - ix, fy = y - iy, fz = z - iz;
    fx = fx * fx * (3.0 - 2.0 * fx);
    fy = fy * fy * (3.0 - 2.0 * fy);
    fz = fz * fz * (3.0 - 2.0 * fz);
    double a = mix(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
    double b = mix(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
    double c = mix(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
    double d = mix(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);
    return mix(mix(a, b, fy), mix(c, d, fy), fz);
  }

  private static double fbm(double x, double y, double z) {
    return noise(x, y, z) * 0.55
        + noise(x * 2.03, y * 2.03, z * 2.03) * 0.30
        + noise(x * 4.11, y * 4.11, z * 4.11) * 0.15;
  }

  private static double mix(double a, double b, double t) {
    return a + (b - a) * t;
  }

  private static double clamp01(double v) {
    return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
  }

  private static double smoothstep(double e0, double e1, double v) {
    double t = clamp01((v - e0) / (e1 - e0));
    return t * t * (3.0 - 2.0 * t);
  }

  private static int pack(double r, double g, double b) {
    int ir = r <= 0.0 ? 0 : (r >= 255.0 ? 255 : (int) r);
    int ig = g <= 0.0 ? 0 : (g >= 255.0 ? 255 : (int) g);
    int ib = b <= 0.0 ? 0 : (b >= 255.0 ? 255 : (int) b);
    return 0xFF000000 | (ir << 16) | (ig << 8) | ib;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("CiniMaterial cini {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        patternColor = ")
        .append(ColorUtil.toColorString(patternColorPacked))
        .append(";\n");
    sb.append("        glossiness = ").append(glossiness).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        accentColor = ").append(ColorUtil.toColorString(accentColor)).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
