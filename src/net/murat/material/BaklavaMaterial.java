package net.murat.material;

import net.murat.light.*;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/** BaklavaMaterial - Golden layered pastry with syrup shine */
public class BaklavaMaterial implements Material {
  private final int pastryColorPacked;
  private final int syrupColorPacked;
  private final int nutColorPacked;
  private final double layers;
  private final double syrupiness;
  // Diamond slice size for flat surfaces, 0 = classic 3D pattern
  private final double tileSize;
  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  // Sine of 60 degrees, used for the diamond cut
  private static final double SIN_60 = 0.8660254037844386;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempHalfVec = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public BaklavaMaterial(
      int pastryColor,
      int syrupColor,
      int nutColor,
      double layers,
      double syrupiness,
      Matrix4 invTransform) {
    this(pastryColor, syrupColor, nutColor, layers, syrupiness, 0.0, invTransform);
  }

  // Full constructor with diamond slices for flat surfaces
  public BaklavaMaterial(
      int pastryColor,
      int syrupColor,
      int nutColor,
      double layers,
      double syrupiness,
      double tileSize,
      Matrix4 invTransform) {
    this.pastryColorPacked = pastryColor;
    this.syrupColorPacked = syrupColor;
    this.nutColorPacked = nutColor;
    this.layers = Math.max(1.0, Math.min(20.0, layers));
    this.syrupiness = Math.max(0.0, Math.min(1.0, syrupiness));
    this.tileSize = Math.max(0.0, tileSize);
    this.objectInverseTransform = invTransform != null ? invTransform : new Matrix4();
    this.inverseTransposeTransform = this.objectInverseTransform.inverseTransposeForNormal();
  }

  // Classic baklava
  public BaklavaMaterial(Matrix4 invTransform) {
    this(0xFFFFDF00, 0xFFD2B48C, 0xFF8B4513, 12.0, 0.8, invTransform);
  }

  // Extra syrupy baklava
  public static BaklavaMaterial createSyrupyBaklava(Matrix4 invTransform) {
    return new BaklavaMaterial(0xFFFFD700, 0xFFCD853F, 0xFFA0522D, 15.0, 0.95, invTransform);
  }

  // Sliced baklava tray, meant for planes
  public static BaklavaMaterial createPlaneBaklava(Matrix4 invTransform) {
    return new BaklavaMaterial(0xFFFFDF00, 0xFFD2B48C, 0xFF6B8E23, 8.0, 0.8, 0.8, invTransform);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = new Matrix4();
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewPos) {
    // 1. Transform to local space - ZERO ALLOCATION
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);

    // 2. Transform normal - ZERO ALLOCATION (FIXED!)
    inverseTransposeTransform.transformDirection(worldNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    // 3-5. Pattern color and syrup effect
    int syrupyColor = tileSize > 0.0 ? getSlicedColor() : getClassicColor();

    // 6. Get light properties - ZERO ALLOCATION (FIXED!)
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    // 7. View direction - ZERO ALLOCATION
    tempViewerPoint.set(viewPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 8. Diffuse
    double NdotL = Math.max(0.0, tempLocalNormal.dot(tempLightDir));

    // 9. Half vector for specular - ZERO ALLOCATION
    tempHalfVec.set(tempLightDir);
    tempHalfVec.add(tempViewDir);
    tempHalfVec.normalize();
    double NdotH = Math.max(0.0, tempLocalNormal.dot(tempHalfVec));

    // 10. Specular
    double shininess = 32.0 * syrupiness;
    double specular = Math.pow(NdotH, shininess) * syrupiness;

    // 11. Diffuse with golden enhancement
    double diffuse = NdotL * (0.7 + 0.3 * syrupiness);

    // 12. Color mixing
    int ambient =
        ColorUtil.multiplyColors(
            syrupyColor, tempLightProps.color, 0.25 * tempLightProps.intensity);
    int diffuseColor =
        ColorUtil.multiplyColors(
            syrupyColor, tempLightProps.color, diffuse * tempLightProps.intensity);
    int specularColor =
        ColorUtil.multiplyColors(
            tempLightProps.color, ColorUtil.WHITE, specular * tempLightProps.intensity);

    int combined = ColorUtil.combineColors(ambient, diffuseColor, specularColor);

    // 13. Golden glow effect (weaker on slices to keep the contrast)
    if (syrupiness > 0.6) {
      float glowFactor = tileSize > 0.0 ? 0.08f : 0.2f;
      int goldenGlow = ColorUtil.multiply(pastryColorPacked, glowFactor);
      combined = ColorUtil.add(combined, goldenGlow);
    }

    return combined;
  }

  // Original 3D pattern, good for curved shapes
  private int getClassicColor() {
    double layerPattern = Math.sin(tempLocalPoint.y * layers * 8.0) * 0.6;
    double nutPattern = Math.cos(tempLocalPoint.x * 15.0) * Math.sin(tempLocalPoint.z * 12.0);

    int baseColor;
    if (nutPattern > 0.5) {
      baseColor = nutColorPacked;
    } else if (layerPattern > 0.3) {
      baseColor = pastryColorPacked;
    } else {
      baseColor = syrupColorPacked;
    }

    return ColorUtil.blendColors(baseColor, syrupColorPacked, (float) syrupiness * 0.4f);
  }

  // Diamond slices projected along the dominant axis of the local normal
  private int getSlicedColor() {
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

    // Two line families with 60 degrees between them
    double a = v / tileSize;
    double b = (u * SIN_60 - v * 0.5) / tileSize;
    double fa = a - Math.floor(a);
    double fb = b - Math.floor(b);

    // Distance to the nearest cut, in the range 0..0.5
    double edge = Math.min(Math.min(fa, 1.0 - fa), Math.min(fb, 1.0 - fb));

    int baseColor;
    double da = fa - 0.5;
    double db = fb - 0.5;
    if (edge < 0.05) {
      // Dark syrup inside the cut
      baseColor = ColorUtil.multiply(syrupColorPacked, 0.45f);
    } else if (da * da + db * db < 0.035) {
      // Nuts in the middle of each slice
      baseColor = nutColorPacked;
    } else if (Math.sin(edge * layers * Math.PI * 2.0) > 0.0) {
      // Pastry layer rings
      baseColor = pastryColorPacked;
    } else {
      baseColor = ColorUtil.blendColors(pastryColorPacked, syrupColorPacked, 0.6f);
    }

    return ColorUtil.blendColors(baseColor, syrupColorPacked, (float) syrupiness * 0.15f);
  }

  @Override
  public double getReflectivity() {
    return syrupiness * 0.3;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.4;
  }

  @Override
  public double getTransparency() {
    return syrupiness * 0.1;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("BaklavaMaterial baklava {\n");
    sb.append("        pastryColor = ")
        .append(ColorUtil.toColorString(pastryColorPacked))
        .append(";\n");
    sb.append("        syrupColor = ")
        .append(ColorUtil.toColorString(syrupColorPacked))
        .append(";\n");
    sb.append("        nutColor = ").append(ColorUtil.toColorString(nutColorPacked)).append(";\n");
    sb.append("        layers = ").append(layers).append(";\n");
    sb.append("        syrupiness = ").append(syrupiness).append(";\n");
    // Written only when used, so classic scenes stay unchanged
    if (tileSize > 0.0) {
      sb.append("        tileSize = ").append(tileSize).append(";\n");
    }
    sb.append("    }");
    return sb.toString();
  }
}
