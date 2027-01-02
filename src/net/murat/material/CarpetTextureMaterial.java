package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

public class CarpetTextureMaterial implements Material {
  private final int baseColorPacked;
  private final int patternColorPacked;
  private Matrix4 objectTransform;
  private Matrix4 inverseTransform;

  // Phong parameters optimized for carpet/wool surface
  private final double ambientCoeff;
  private final double diffuseCoeff = 0.7;
  private final double specularCoeff = 0.1;
  private final double shininess = 10.0;
  private final int specularColorPacked = 0xFFC8C8C8;
  private final double reflectivity = 0.05;
  private final double ior = 1.2;
  private final double transparency = 0.0;

  // ===== KILIM MOTIF =====
  private static final double TILE_ZOOM = 3.0; // bigger value = bigger motifs
  private static final double DEFAULT_AMBIENT_COEFF = 0.5;
  private static final double DEFAULT_TILE_SIZE = TILE_ZOOM / 6.0; // motif width in object units
  private static final int KNOTS = 32; // knots per tile side

  // One quarter of the symmetric motif, read from the center (row 0, column 0) outwards.
  // B = base, P = pattern, I = ivory, G = gold, N = navy
  private static final String[] QUADRANT = {
    "GGPPIINNPPIPIIIP",
    "GGPPIINNPPIPIIPP",
    "PPIINNPPBBIPIPPP",
    "PPIINNPPBBIPPPPP",
    "IINNPPBBBBIPIPPP",
    "IINNPPIIIBIPIIPP",
    "NNPPBBBBIBIPIIIP",
    "NNPPBBIIBIIPIIPP",
    "PPBBBBIBBIIPIPPP",
    "PPBBBBIIIIIPPPPP",
    "IIIIIIIIIIIPIPPP",
    "PPPPPPPPPPPPIIPP",
    "IIIPIIIIIPIIPPPP",
    "IIPPPIIIPPPIPGGP",
    "IPPPPPIPPPPPPGGP",
    "PPPPPPPPPPPPPPPP"
  };

  // Width of one motif tile in object space units
  private final double tileSize;

  // Accent colors derived once from the base color
  private final int ivoryColorPacked;
  private final int goldColorPacked;
  private final int navyColorPacked;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempPiledNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final Vector3 tempPileEffect = new Vector3();
  private final Vector3 tempResult = new Vector3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Vector3 tempLocalNormal = new Vector3();
  private Matrix4 localNormalTransform;

  public CarpetTextureMaterial() {
    this(0xFFAA0000, 0xFF282828);
  }

  public CarpetTextureMaterial(int baseColor, int patternColor) {
    this(baseColor, patternColor, DEFAULT_AMBIENT_COEFF, DEFAULT_TILE_SIZE);
  }

  public CarpetTextureMaterial(
      int baseColor, int patternColor, double ambientCoeff, double tileSize) {
    this.ambientCoeff = Math.max(0.0, Math.min(1.0, ambientCoeff));
    this.tileSize = tileSize > 0.0 ? tileSize : DEFAULT_TILE_SIZE;
    this.baseColorPacked = baseColor;
    this.patternColorPacked = patternColor;
    this.objectTransform = Matrix4.identity();
    this.inverseTransform = Matrix4.identity();
    this.localNormalTransform = Matrix4.identity();
    this.ivoryColorPacked = mix(baseColor, 0xFFF2E6C9, 0.90);
    this.goldColorPacked = mix(baseColor, 0xFFE8A830, 0.82);
    this.navyColorPacked = mix(baseColor, 0xFF1F3A66, 0.80);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    // The engine already passes the INVERSE object transform (world space -> object space),
    // so it must not be inverted again, otherwise the pattern moves against the shape.
    if (tm == null) tm = new Matrix4();
    Matrix4 forward = tm.inverse();
    this.objectTransform = (forward != null) ? forward : new Matrix4();
    this.inverseTransform = tm;
    // World to object transform for normals (used to choose the projection plane)
    Matrix4 normalMatrix = tm.inverseTransposeForNormal();
    this.localNormalTransform = (normalMatrix != null) ? normalMatrix : new Matrix4();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    // 1. Get carpet pattern color - ZERO ALLOCATION
    localNormalTransform.transformDirection(worldNormal, tempLocalNormal);
    int surfaceColor = calculateCarpetColor(worldPoint);

    // 2. Get light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);

    // 3. Simulate carpet pile effect in object space, so it sticks to the pattern
    simulatePileEffect(tempLocalPoint, worldNormal, tempPiledNormal);

    // 4. Ambient
    int ambient = ColorUtil.multiplyColors(surfaceColor, tempLightProps.color, ambientCoeff);

    if (light instanceof MuratAmbientLight) {
      return ambient;
    }

    // 5. Light direction
    tempLightDir.set(tempLightProps.direction);

    // 6. Diffuse
    double NdotL = Math.max(0, tempPiledNormal.dot(tempLightDir));
    int diffuse =
        ColorUtil.multiplyColors(
            surfaceColor, tempLightProps.color, diffuseCoeff * NdotL * tempLightProps.intensity);

    // 7. View direction - ZERO ALLOCATION (FIXED!)
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 8. Reflection direction - ZERO ALLOCATION (FIXED!)
    tempReflectDir.set(tempLightDir);
    tempReflectDir.negate();
    tempReflectDir.reflect(tempPiledNormal, tempReflectDir);

    // 9. Specular
    double RdotV = Math.max(0, tempReflectDir.dot(tempViewDir));
    double specFactor = Math.pow(RdotV, shininess) * tempLightProps.intensity;
    int specular =
        ColorUtil.multiplyColors(
            specularColorPacked, tempLightProps.color, specularCoeff * specFactor);

    return ColorUtil.combineColors(ambient, diffuse, specular);
  }

  private int calculateCarpetColor(Point3 worldPoint) {
    // Transform to object space - ZERO ALLOCATION (FIXED!)
    inverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // Project along the dominant axis, so the motif is not stretched on vertical faces
    double ax = Math.abs(tempLocalNormal.x);
    double ay = Math.abs(tempLocalNormal.y);
    double az = Math.abs(tempLocalNormal.z);

    double u;
    double v;
    if (ay >= ax && ay >= az) {
      u = tempLocalPoint.x;
      v = tempLocalPoint.z;
    } else if (ax >= az) {
      u = tempLocalPoint.z;
      v = tempLocalPoint.y;
    } else {
      u = tempLocalPoint.x;
      v = tempLocalPoint.y;
    }

    return createKilimPattern(u, v);
  }

  private int createKilimPattern(double u, double v) {
    // Position measured in knots
    double ku = u / tileSize * KNOTS;
    double kv = v / tileSize * KNOTS;
    int iu = (int) Math.floor(ku);
    int iv = (int) Math.floor(kv);

    int col = quadrantIndex(iu);
    int row = quadrantIndex(iv);
    int color;
    switch (QUADRANT[row].charAt(col)) {
      case 'P':
        color = patternColorPacked;
        break;
      case 'I':
        color = ivoryColorPacked;
        break;
      case 'G':
        color = goldColorPacked;
        break;
      case 'N':
        color = navyColorPacked;
        break;
      default:
        color = baseColorPacked;
        break;
    }

    // Woven look: each knot is a little brighter in the middle than at its edges
    double fu = ku - iu - 0.5;
    double fv = kv - iv - 0.5;
    double knot = 1.10 - 0.55 * (fu * fu + fv * fv);

    // Hand dyed wool: slight differences between rows and between single knots
    double dye = 0.90 + 0.14 * noise(0, iv >> 1) + 0.08 * noise(iu + 1, iv);

    return shade(color, knot * dye);
  }

  /** Maps a knot number to the mirrored quarter motif: 0 is the tile center, 15 is the edge. */
  private static int quadrantIndex(int knot) {
    int local = knot & (KNOTS - 1);
    return local < KNOTS / 2 ? KNOTS / 2 - 1 - local : local - KNOTS / 2;
  }

  /** Pseudo random value in [0, 1] for an integer cell. */
  private static double noise(int x, int y) {
    int h = x * 374761393 + y * 668265263;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= h >>> 16;
    return (h & 0xFFFF) / 65535.0;
  }

  private static int shade(int color, double factor) {
    int r = Math.min(255, (int) (((color >> 16) & 0xFF) * factor));
    int g = Math.min(255, (int) (((color >> 8) & 0xFF) * factor));
    int b = Math.min(255, (int) ((color & 0xFF) * factor));
    return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
  }

  private static int mix(int a, int b, double t) {
    int r = (int) (((a >> 16) & 0xFF) * (1.0 - t) + ((b >> 16) & 0xFF) * t);
    int g = (int) (((a >> 8) & 0xFF) * (1.0 - t) + ((b >> 8) & 0xFF) * t);
    int bl = (int) ((a & 0xFF) * (1.0 - t) + (b & 0xFF) * t);
    return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
  }

  /** ZERO ALLOCATION: Simulate carpet pile effect */
  private void simulatePileEffect(Point3 point, Vector3 originalNormal, Vector3 target) {
    // One fiber tuft per knot, so the pile grows and shrinks together with the motif
    double tufts = KNOTS / tileSize;
    int iu = (int) Math.floor(point.x * tufts);
    int iv = (int) Math.floor(point.z * tufts);
    int iw = (int) Math.floor(point.y * tufts);

    // Small random tilt per fiber tuft, it does not bias the surface toward any direction
    tempPileEffect.set(
        noise(iu, iv + iw) - 0.5, noise(iv, iw + iu) - 0.5, noise(iw, iu + iv) - 0.5);

    target.set(originalNormal);
    target.normalize();
    tempPileEffect.set(tempPileEffect.x * 0.3, tempPileEffect.y * 0.3, tempPileEffect.z * 0.3);
    target.add(tempPileEffect);
    target.normalize();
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
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("CarpetTextureMaterial carpet {\n");
    sb.append("        baseColor = ")
        .append(ColorUtil.toColorString(baseColorPacked))
        .append(";\n");
    sb.append("        patternColor = ")
        .append(ColorUtil.toColorString(patternColorPacked))
        .append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        tileSize = ").append(tileSize).append(";\n");
    sb.append("    }");
    return sb.toString();
  }
}
