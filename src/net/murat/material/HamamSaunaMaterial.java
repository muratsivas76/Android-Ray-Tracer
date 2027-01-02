package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * HamamSaunaMaterial - Cultural fusion of Turkish Hamam and Norwegian Sauna. Zero-allocation using
 * packed ARGB integers.
 */
public class HamamSaunaMaterial implements Material {

  // ===== LOOK CONTROLS (bound by setters, written by toString) =====
  private double patternScale = 1.0; // Pattern frequency

  private final int marbleColorPacked;
  private final int woodColorPacked;
  private final int steamColorPacked;
  private final double steamIntensity;

  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Pre-cached color components
  private final int marbleR, marbleG, marbleB;
  private final int woodR, woodG, woodB;
  private final int steamR, steamG, steamB;

  private final double ambientCoeff = 0.5;
  private final double diffuseCoeff = 0.8;
  private final double specularCoeff = 0.25;
  private final double shininess = 40.0;
  private final double reflectivity = 0.15;
  private final double ior = 1.55;
  private final double transparency = 0.12;

  private static final int SPECULAR_HIGHLIGHT = 0xFFFFFAF0;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public HamamSaunaMaterial() {
    this(0xFFE6E6FA, 0xFF8B4513, 0xFFF5F5F5, 0.55);
  }

  public HamamSaunaMaterial(int marbleColor, int woodColor, int steamColor, double steamIntensity) {
    this.marbleColorPacked = marbleColor;
    this.woodColorPacked = woodColor;
    this.steamColorPacked = steamColor;
    this.steamIntensity = Math.max(0, Math.min(1, steamIntensity));

    this.marbleR = (marbleColor >> 16) & 0xFF;
    this.marbleG = (marbleColor >> 8) & 0xFF;
    this.marbleB = marbleColor & 0xFF;

    this.woodR = (woodColor >> 16) & 0xFF;
    this.woodG = (woodColor >> 8) & 0xFF;
    this.woodB = woodColor & 0xFF;

    this.steamR = (steamColor >> 16) & 0xFF;
    this.steamG = (steamColor >> 8) & 0xFF;
    this.steamB = steamColor & 0xFF;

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

    // Horizontal bands: marble slabs and wooden slats separated by brass strips
    double row = py * 1.8 + 0.25;
    double cycle = row - Math.floor(row);
    boolean wood = cycle >= 0.55;
    double local = wood ? (cycle - 0.55) / 0.45 : cycle / 0.55;
    double brass =
        1.0
            - smoothstep(
                0.012, 0.028, Math.min(Math.abs(cycle - 0.55), Math.min(cycle, 1.0 - cycle)));

    double sr, sg, sb;
    double gloss;
    double slope = 0.0;

    if (wood) {
      // Three slats per band with stretched grain
      double slat = local * 3.0;
      double id = Math.floor(slat) + Math.floor(row) * 7.0;
      double inside = slat - Math.floor(slat);
      double warp = noise(px * 2.0 + id, py * 3.0, pz * 2.0);
      double ring = py * 55.0 + warp * 9.0 + noise(px * 1.2, id, pz * 1.2) * 6.0;
      double grain = 0.5 + 0.5 * Math.sin(ring);
      grain *= grain;
      double fiber = noise(px * 9.0, py * 90.0, pz * 9.0);
      double tone = 0.85 + 0.45 * hash((int) id, 7, 3) + 0.30 * fiber - 0.35 * grain;
      double groove = smoothstep(0.0, 0.10, Math.min(inside, 1.0 - inside));
      tone *= 0.35 + 0.65 * groove;
      sr = woodR * tone + 16.0 * (1.0 - grain);
      sg = woodG * tone + 9.0 * (1.0 - grain);
      sb = woodB * tone;
      slope = (inside - 0.5) * 0.7;
      gloss = 0.35;
    } else {
      // Marble: warped veins in two sizes
      double warp = fbm(px * 2.0, py * 2.0, pz * 2.0);
      double cloud = fbm(px * 5.0 + 11.0, py * 5.0, pz * 5.0);
      double vein = Math.abs(Math.sin((px + py * 0.6 + pz * 0.8) * 4.0 + warp * 11.0));
      double bold = Math.pow(1.0 - vein, 6.0);
      double fine =
          Math.pow(
              1.0 - Math.abs(Math.sin((px - pz + py) * 9.0 + cloud * 14.0)), 14.0);
      double dark = clamp01(bold * 0.60 + fine * 0.35);
      double tone = 0.88 + 0.20 * cloud;
      sr = mix(marbleR * tone, marbleR * 0.38, dark);
      sg = mix(marbleG * tone, marbleG * 0.40, dark);
      sb = mix(marbleB * tone, marbleB * 0.48, dark);
      gloss = 1.0;
    }

    sr = mix(sr, 205.0, brass);
    sg = mix(sg, 160.0, brass);
    sb = mix(sb, 75.0, brass);
    gloss = mix(gloss, 1.4, brass);

    // Rounded slats
    applyBump(tempLocalNormal, 0.0, slope, 0.0);

    // Steam: soft drifting veil, denser toward the top of each band
    double mist = fbm(px * 1.6 + 5.0, py * 2.8, pz * 1.6);
    double steam = smoothstep(0.48, 0.80, mist) * steamIntensity * 0.85;

    double nv = Math.max(0.0, tempLocalNormal.dot(tempViewDir));
    double rim = (1.0 - nv) * (1.0 - nv);
    steam = clamp01(steam + rim * steamIntensity * 0.25);
    sr = mix(sr, steamR, steam);
    sg = mix(sg, steamG, steam);
    sb = mix(sb, steamB, steam);
    gloss *= 1.0 - steam;

    if (light instanceof MuratAmbientLight) {
      return pack(
          sr * ambientCoeff * lightR, sg * ambientCoeff * lightG, sb * ambientCoeff * lightB);
    }

    double nl = tempLocalNormal.dot(tempLightDir);
    double wrap = clamp01((nl + 0.3) / 1.3);
    double diffuse = (diffuseCoeff * wrap + 0.06) * intensity;

    tempReflectDir.set(tempLightDir).add(tempViewDir).normalize();
    double nh = Math.max(0.0, tempLocalNormal.dot(tempReflectDir));
    double spec =
        (Math.pow(nh, shininess * 3.0) * 1.6 + Math.pow(nh, shininess * 0.4) * 0.4)
            * specularCoeff
            * gloss
            * intensity;

    double hr = (SPECULAR_HIGHLIGHT >> 16) & 0xFF;
    double hg = (SPECULAR_HIGHLIGHT >> 8) & 0xFF;
    double hb = SPECULAR_HIGHLIGHT & 0xFF;

    // Warm stove light from below
    double warm = clamp01(-tempLocalNormal.y) * 0.25 * Math.min(1.0, intensity);

    double r = sr * diffuse + hr * spec + 255.0 * warm * 0.9;
    double g = sg * diffuse + hg * spec + 255.0 * warm * 0.45;
    double b = sb * diffuse + hb * spec + 255.0 * warm * 0.15;

    return pack(r * lightR, g * lightG, b * lightB);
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

  /** Tilts the world normal against an object space height gradient. */
  private void applyBump(Vector3 n, double gx, double gy, double gz) {
    Matrix4 m = objectTransform;
    double wx = m.get(0, 0) * gx + m.get(1, 0) * gy + m.get(2, 0) * gz;
    double wy = m.get(0, 1) * gx + m.get(1, 1) * gy + m.get(2, 1) * gz;
    double wz = m.get(0, 2) * gx + m.get(1, 2) * gy + m.get(2, 2) * gz;
    double along = wx * n.x + wy * n.y + wz * n.z;
    n.x -= wx - along * n.x;
    n.y -= wy - along * n.y;
    n.z -= wz - along * n.z;
    n.normalize();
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
    sb.append("HamamSaunaMaterial hamam {\n");
    sb.append("        marbleColor = ")
        .append(ColorUtil.toColorString(marbleColorPacked))
        .append(";\n");
    sb.append("        woodColor = ")
        .append(ColorUtil.toColorString(woodColorPacked))
        .append(";\n");
    sb.append("        steamColor = ")
        .append(ColorUtil.toColorString(steamColorPacked))
        .append(";\n");
    sb.append("        steamIntensity = ").append(steamIntensity).append(";\n");
    sb.append("        patternScale = ").append(patternScale).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
