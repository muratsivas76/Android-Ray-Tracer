package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class StarryNightMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Pattern frequency
  private double swirlStrength = 1.0; // How strongly the sky swirls
  private double starDensity = 0.30; // Share of cells holding a star


  // ===== SCRATCH OBJECTS FOR THE SHADING PASS =====
  private final Point3 tempPoint = new Point3();
  private final Vector3 tempObjectNormal = new Vector3();
  private final LightProperties tempProps = new LightProperties();

  private int baseColor;
  private int starColor;

  private int baseR, baseG, baseB;
  private int starR, starG, starB;

  private Matrix4 objectTransform;
  private Matrix4 inverseObjectTransform;
  private Matrix4 inverseTransposeTransform;

  private final Vector3 tempNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();

  public StarryNightMaterial() {
    this(0xFF0A0A32, 0xFFFFFFC8);
  }

  public StarryNightMaterial(int baseColor, int starColor) {
    this.baseColor = baseColor;
    this.starColor = starColor;

    this.baseR = (this.baseColor >> 16) & 0xFF;
    this.baseG = (this.baseColor >> 8) & 0xFF;
    this.baseB = this.baseColor & 0xFF;

    this.starR = (this.starColor >> 16) & 0xFF;
    this.starG = (this.starColor >> 8) & 0xFF;
    this.starB = this.starColor & 0xFF;

    this.objectTransform = new Matrix4();
    this.inverseObjectTransform = new Matrix4();
    this.inverseTransposeTransform = new Matrix4();
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) {
      this.objectTransform = new Matrix4();
    } else {
      this.objectTransform = tm;
    }
    this.inverseObjectTransform = this.objectTransform.inverse();
    this.inverseTransposeTransform = this.inverseObjectTransform.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPoint) {
    objectTransform.transformPoint(point, tempPoint);
    double px = tempPoint.x * patternScale;
    double py = tempPoint.y * patternScale;
    double pz = tempPoint.z * patternScale;

    tempNormal.set(normal).normalize();
    tempViewDir.set(viewerPoint.x - point.x, viewerPoint.y - point.y, viewerPoint.z - point.z).normalize();
    if (tempNormal.dot(tempViewDir) < 0.0) {
      tempNormal.negate();
    }

    LightProperties.getLightProperties(light, point, tempProps);
    tempLightDir.set(tempProps.direction);
    boolean isAmbient = tempLightDir.lengthSquared() == 0.0;

    double lightR = ((tempProps.color >> 16) & 0xFF) / 255.0;
    double lightG = ((tempProps.color >> 8) & 0xFF) / 255.0;
    double lightB = (tempProps.color & 0xFF) / 255.0;
    double intensity = tempProps.intensity;

    // Swirling brush flow: the domain is warped twice
    double w1 = fbm(px * 1.6, py * 1.6, pz * 1.6) - 0.5;
    double w2 = fbm(px * 1.6 + 9.0, py * 1.6 + 4.0, pz * 1.6) - 0.5;
    double fx = px + w1 * 1.3 * swirlStrength;
    double fy = py + w2 * 1.3 * swirlStrength;
    double fz = pz + (w1 - w2) * swirlStrength;

    double flow = fbm(fx * 2.4, fy * 2.4, fz * 2.4);
    double stroke = 0.5 + 0.5 * Math.sin(flow * 55.0 + noise(px * 26.0, py * 26.0, pz * 26.0) * 3.0);
    double light1 = smoothstep(0.44, 0.66, flow);

    // Deep blue to bright blue brush strokes with pale crests
    double paint = 0.70 + 0.60 * stroke;
    double sr = mix(baseR * 1.3 + 6.0, 70.0, light1) * paint;
    double sg = mix(baseG * 2.0 + 20.0, 140.0, light1) * paint;
    double sb = mix(baseB * 1.7 + 30.0, 205.0, light1) * paint;
    double crest = smoothstep(0.62, 0.70, flow) * stroke;
    sr = mix(sr, 200.0, crest);
    sg = mix(sg, 225.0, crest);
    sb = mix(sb, 215.0, crest);

    // Stars with painted halo rings
    double f = 3.2;
    double x = px * f, y = py * f, z = pz * f;
    int ix = (int) Math.floor(x);
    int iy = (int) Math.floor(y);
    int iz = (int) Math.floor(z);
    double core = 0.0;
    double halo = 0.0;
    for (int i = -1; i <= 1; i++) {
      for (int j = -1; j <= 1; j++) {
        for (int k = -1; k <= 1; k++) {
          int cx = ix + i, cy = iy + j, cz = iz + k;
          if (hash(cx, cy, cz) > starDensity) {
            continue;
          }
          double dx = x - cx - 0.15 - 0.7 * hash(cy, cz, cx);
          double dy = y - cy - 0.15 - 0.7 * hash(cz, cx, cy);
          double dz = z - cz - 0.15 - 0.7 * hash(cx + 13, cy, cz);
          double size = 0.35 + 0.45 * hash(cx, cy + 29, cz);
          double d = Math.sqrt(dx * dx + dy * dy + dz * dz) / size;
          if (d >= 1.4) {
            continue;
          }
          core = Math.max(core, 1.0 - smoothstep(0.16, 0.30, d));
          double fade = 1.0 - d / 1.4;
          double rings = 0.55 + 0.45 * Math.cos(d * 17.0 + stroke * 2.0);
          halo = Math.max(halo, fade * rings * 1.5);
        }
      }
    }
    halo = clamp01(halo);
    sr = mix(sr, starR, halo);
    sg = mix(sg, starG * 0.88, halo);
    sb = mix(sb, starB * 0.35, halo);
    sr = mix(sr, 255.0, core);
    sg = mix(sg, starG, core);
    sb = mix(sb, starB, core);

    // Stars keep shining where the light does not reach
    double shine = Math.max(core, halo * 0.6);

    if (isAmbient) {
      double a = 0.3 + 0.5 * shine;
      return pack(sr * a * lightR, sg * a * lightG, sb * a * lightB);
    }

    double diffuse = Math.max(0.0, tempNormal.dot(tempLightDir));
    double rim = 1.0 - Math.max(0.0, tempNormal.dot(tempViewDir));
    rim *= rim;
    tempHalfVec.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempNormal.dot(tempHalfVec) + (stroke - 0.5) * 0.08);
    double spec = Math.pow(nh, 30.0) * 55.0 * intensity;
    double total = 0.12 + intensity * (0.75 * diffuse + 0.25 * rim) + 0.45 * shine;

    return pack(
        (sr * total + spec) * lightR,
        (sg * total + spec) * lightG,
        (sb * total + spec) * lightB);
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  @Override
  public double getReflectivity() {
    return 0.1;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.0;
  }

  public void setPatternScale(double patternScale) {
    this.patternScale = patternScale;
  }

  public double getPatternScale() {
    return this.patternScale;
  }

  public void setSwirlStrength(double swirlStrength) {
    this.swirlStrength = swirlStrength;
  }

  public double getSwirlStrength() {
    return this.swirlStrength;
  }

  public void setStarDensity(double starDensity) {
    this.starDensity = starDensity;
  }

  public double getStarDensity() {
    return this.starDensity;
  }

  public void setBaseColor(int baseColor) {
    this.baseColor = baseColor;
    this.baseR = (baseColor >> 16) & 0xFF;
    this.baseG = (baseColor >> 8) & 0xFF;
    this.baseB = baseColor & 0xFF;
  }

  public int getBaseColor() {
    return this.baseColor;
  }

  public void setStarColor(int starColor) {
    this.starColor = starColor;
    this.starR = (starColor >> 16) & 0xFF;
    this.starG = (starColor >> 8) & 0xFF;
    this.starB = starColor & 0xFF;
  }

  public int getStarColor() {
    return this.starColor;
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
    sb.append("StarryNightMaterial starry = {\n");
    sb.append("        ior = 1.0;\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("        swirlStrength = ").append(swirlStrength).append(";\n");
    sb.append("        starDensity = ").append(starDensity).append(";\n");
    sb.append("        baseColor = ").append(ColorUtil.toColorString(baseColor)).append(";\n");
    sb.append("        starColor = ").append(ColorUtil.toColorString(starColor)).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
