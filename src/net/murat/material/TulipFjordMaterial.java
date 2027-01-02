package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * TulipFjordMaterial - Cultural fusion of Turkish tulip and Norwegian fjord. Zero-allocation using
 * packed ARGB integers.
 */
public class TulipFjordMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Motif frequency
  private double glaze = 1.0; // Ceramic shine

  private final int tulipColorPacked;
  private final int fjordColorPacked;
  private final int stemColorPacked;
  private final double bloomIntensity;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int tulipR, tulipG, tulipB;
  private final int fjordR, fjordG, fjordB;
  private final int stemR, stemG, stemB;

  private final double ambientCoeff = 0.4;
  private final double diffuseCoeff = 0.75;
  private final double specularCoeff = 0.35;
  private final double shininess = 50.0;
  private final double reflectivity = 0.2;
  private final double ior = 1.55;
  private final double transparency = 0.1;

  private static final int SPECULAR_COLOR = 0xFFFFF5EE;
  private static final double TILES = 1.6;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public TulipFjordMaterial() {
    this(0xFFFF0000, 0xFF007FFF, 0xFF228B22, 0.6);
  }

  public TulipFjordMaterial(int tulipColor, int fjordColor, int stemColor, double bloomIntensity) {
    this.tulipColorPacked = tulipColor;
    this.fjordColorPacked = fjordColor;
    this.stemColorPacked = stemColor;
    this.bloomIntensity = Math.max(0, Math.min(1, bloomIntensity));

    this.tulipR = (tulipColor >> 16) & 0xFF;
    this.tulipG = (tulipColor >> 8) & 0xFF;
    this.tulipB = tulipColor & 0xFF;

    this.fjordR = (fjordColor >> 16) & 0xFF;
    this.fjordG = (fjordColor >> 8) & 0xFF;
    this.fjordB = fjordColor & 0xFF;

    this.stemR = (stemColor >> 16) & 0xFF;
    this.stemG = (stemColor >> 8) & 0xFF;
    this.stemB = stemColor & 0xFF;

    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.inverseTransposeTransform = Matrix4.identity();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectTransform = tm;
    this.inverseTransform = tm.inverse();
    // inverse() returns null for a singular matrix
    this.inverseTransposeTransform =
        this.inverseTransform == null
            ? new Matrix4()
            : this.inverseTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    objectTransform.transformPoint(worldPoint, tempLocalPoint);
    double px = tempLocalPoint.x * patternScale;
    double py = tempLocalPoint.y * patternScale;
    double pz = tempLocalPoint.z * patternScale;

    tempLocalNormal.set(worldNormal).normalize();
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint).subtract(worldPoint).normalize();
    if (tempLocalNormal.dot(tempViewDir) < 0.0) {
      tempLocalNormal.negate();
    }

    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    int lightColor = tempLightProps.color;
    double lightR = ((lightColor >> 16) & 0xFF) / 255.0;
    double lightG = ((lightColor >> 8) & 0xFF) / 255.0;
    double lightB = (lightColor & 0xFF) / 255.0;
    double intensity = tempLightProps.intensity;

    // Object space normal decides how the 2D motif is projected
    tempTransformedNormal.set(tempLocalNormal);
    objectTransform.transformDirection(tempTransformedNormal, tempTransformedNormal);
    tempTransformedNormal.normalize();

    int surfaceColor = calculateTulipFjordPattern(px, py, pz, tempTransformedNormal);
    double surfR = (surfaceColor >> 16) & 0xFF;
    double surfG = (surfaceColor >> 8) & 0xFF;
    double surfB = surfaceColor & 0xFF;

    if (light instanceof MuratAmbientLight) {
      return pack(
          surfR * ambientCoeff * lightR,
          surfG * ambientCoeff * lightG,
          surfB * ambientCoeff * lightB);
    }

    double nl = tempLocalNormal.dot(tempLightDir);
    double wrap = clamp01((nl + 0.25) / 1.25);
    double diffuse = (diffuseCoeff * wrap + 0.08) * intensity;

    // Glazed tile: sharp highlight and a soft edge sheen
    tempReflectDir.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempLocalNormal.dot(tempReflectDir));
    double spec =
        (Math.pow(nh, shininess * 3.0) + Math.pow(nh, shininess * 0.5) * 0.25)
            * specularCoeff
            * glaze
            * 1.8
            * intensity;
    double rim = 1.0 - Math.max(0.0, tempLocalNormal.dot(tempViewDir));
    double sheen = rim * rim * rim * 0.22 * glaze * Math.min(1.0, intensity);

    double sr = (SPECULAR_COLOR >> 16) & 0xFF;
    double sg = (SPECULAR_COLOR >> 8) & 0xFF;
    double sb = SPECULAR_COLOR & 0xFF;

    double r = surfR * diffuse + sr * (spec + sheen);
    double g = surfG * diffuse + sg * (spec + sheen);
    double b = surfB * diffuse + sb * (spec + sheen);

    return pack(r * lightR, g * lightG, b * lightB);
  }

  /** Signed distance like value of a petal: an ellipse with a pointed tip, below 1 is inside. */
  private static double petal(
      double x, double y, double cx, double cy, double w, double h, double tilt) {
    double c = Math.cos(tilt), s = Math.sin(tilt);
    double dx = (x - cx) * c - (y - cy) * s;
    double dy = (x - cx) * s + (y - cy) * c;
    double v = dy / h;
    double width = w * (v > 0.0 ? Math.max(0.05, 1.0 - 0.75 * v * v) : 1.0);
    double u = dx / width;
    return Math.sqrt(u * u + v * v);
  }

  private int calculateTulipFjordPattern(
      double px, double py, double pz, Vector3 n) {
    // Flat faces use a planar cut, curved surfaces wrap around the vertical axis
    double u, v;
    if (Math.abs(n.y) > 0.999) {
      u = px * TILES;
      v = pz * TILES;
    } else if (Math.abs(n.x) > 0.999) {
      u = pz * TILES;
      v = py * TILES;
    } else if (Math.abs(n.z) > 0.999) {
      u = px * TILES;
      v = py * TILES;
    } else {
      // A whole number of tiles around keeps the wrap seamless
      u = Math.atan2(px, pz) / (2.0 * Math.PI) * 8.0;
      v = py * TILES;
    }

    // Fjord water: deep to light bands with thin wave lines
    double wave = v * 5.0 + 0.45 * Math.sin(u * 2.0 * Math.PI) + 0.25 * Math.sin(u * 6.0 * Math.PI);
    double band = wave - Math.floor(wave);
    double swell = 0.5 + 0.5 * Math.sin(v * 2.1 + Math.sin(u * 2.0 * Math.PI) * 1.3);
    double shade = 0.42 + 0.38 * swell + 0.22 * band;
    double r = fjordR * shade;
    double g = fjordG * shade;
    double b = fjordB * shade;
    double crest = smoothstep(0.88, 0.94, band) * 0.55;
    r = mix(r, 255.0, crest);
    g = mix(g, 255.0, crest);
    b = mix(b, 255.0, crest);

    // Half drop repeat of the tulip motif
    double column = Math.floor(u);
    double shifted = v + (((int) column & 1) == 0 ? 0.0 : 0.5);
    double x = u - column - 0.5;
    double y = shifted - Math.floor(shifted) - 0.5;

    double open = 0.6 + 0.7 * bloomIntensity;
    double size = 0.85 + 0.3 * bloomIntensity;
    double fx = x / size;
    double fy = y / size;

    // Stem and two leaves
    double stem = Math.abs(fx - 0.025 * Math.sin(fy * 9.0));
    double leafL = petal(fx, fy, -0.11, -0.22, 0.055, 0.20, 0.65);
    double leafR = petal(fx, fy, 0.11, -0.25, 0.055, 0.19, -0.70);
    double green = Math.min(leafL, leafR);
    if (fy < 0.05 && fy > -0.42) {
      green = Math.min(green, stem / 0.022);
    }
    if (green < 1.25) {
      double vein = 0.75 + 0.35 * clamp01(green);
      double a = 1.0 - smoothstep(0.95, 1.2, green);
      // Light outline keeps the leaves readable on dark water
      double rimA = 1.0 - smoothstep(1.15, 1.25, green);
      r = mix(mix(r, 235.0, rimA), stemR * vein, a);
      g = mix(mix(g, 235.0, rimA), stemG * vein, a);
      b = mix(mix(b, 225.0, rimA), stemB * vein, a);
    }

    // Three petals: two sides first, the middle one in front
    double side =
        Math.min(
            petal(fx, fy, -0.085 * open, 0.17, 0.085, 0.21, 0.30 * open),
            petal(fx, fy, 0.085 * open, 0.17, 0.085, 0.21, -0.30 * open));
    double middle = petal(fx, fy, 0.0, 0.16, 0.095, 0.23, 0.0);

    if (side < 1.2 || middle < 1.2) {
      double lift = clamp01((fy + 0.05) / 0.45);
      double edge = 1.0 - smoothstep(1.1, 1.2, Math.min(side, middle));
      r = mix(r, 255.0, edge);
      g = mix(g, 245.0, edge);
      b = mix(b, 225.0, edge);

      double a = 1.0 - smoothstep(0.93, 1.05, side);
      double t = 0.55 + 0.45 * lift;
      r = mix(r, tulipR * t, a);
      g = mix(g, tulipG * t, a);
      b = mix(b, tulipB * t, a);

      double m = 1.0 - smoothstep(0.93, 1.05, middle);
      double streak = 1.0 - smoothstep(0.0, 0.025, Math.abs(fx));
      double tm = 0.72 + 0.35 * lift + 0.25 * streak;
      double outline = smoothstep(0.80, 0.95, middle) * 0.45;
      r = mix(r, mix(tulipR * tm, 255.0, outline), m);
      g = mix(g, mix(tulipG * tm + 40.0 * streak, 235.0, outline), m);
      b = mix(b, mix(tulipB * tm, 215.0, outline), m);
    }

    return pack(r, g, b);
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

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setGlaze(double glaze) {
    this.glaze = glaze;
  }

  public double getGlaze() {
    return this.glaze;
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
    sb.append("TulipFjordMaterial tulip {\n");
    sb.append("        tulipColor = ")
        .append(ColorUtil.toColorString(tulipColorPacked))
        .append(";\n");
    sb.append("        fjordColor = ")
        .append(ColorUtil.toColorString(fjordColorPacked))
        .append(";\n");
    sb.append("        stemColor = ")
        .append(ColorUtil.toColorString(stemColorPacked))
        .append(";\n");
    sb.append("        bloomIntensity = ").append(bloomIntensity).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        glaze = ").append(glaze).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
