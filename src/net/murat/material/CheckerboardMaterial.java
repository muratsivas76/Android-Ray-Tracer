package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;
import net.murat.util.ColorUtil;

/**
 * CheckerboardMaterial - Procedural checkerboard pattern with Phong shading. Fully adapted to the
 * zero-allocation architecture using packed ARGB integers.
 *
 * <p>Optional extras (both off by default, existing scenes look exactly as before): useSpecular
 * turns on the Phong highlight that specularCoeff and shininess always described but the shading
 * never used; solid makes a true 3D checker (parity of x + y + z cells), which has no seams on
 * spheres and curved shapes, unlike the default planar projection along the dominant normal axis.
 */
public class CheckerboardMaterial implements Material {

  private int color1;
  private int color2;
  private final double size;

  private Matrix4 objectInverseTransform;
  private Matrix4 inverseTransposeTransform;

  private final double ambientCoeff;
  private final double diffuseCoeff;
  private final double specularCoeff;
  private final double shininess;
  private final int specularColor;
  private final double reflectivity;
  private final double ior;
  private final double transparency;

  private final int specR;
  private final int specG;
  private final int specB;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Point3 tempLocalPoint = new Point3();
  private final Vector3 tempLocalNormal = new Vector3();
  private final Vector3 tempTransformedNormal = new Vector3();
  private final Vector3 tempViewDir = new Vector3();
  private final Vector3 tempLightDir = new Vector3();
  private final Vector3 tempReflectDir = new Vector3();
  private final Point3 tempViewerPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();
  private final Point3 tempLocalViewer = new Point3();

  // ===== OPTIONAL EDGE FILTERING (off by default, original hard-edged look) =====
  // Angle (about "pixel size seen from the camera") of one pixel for fov 60 and 480 rows. A
  // filterWidth of 1.0 means "filter over one pixel of such a render".
  private static final double REFERENCE_PIXEL_ANGLE = 2.0 * Math.tan(Math.toRadians(30.0)) / 480.0;

  // 0 = off (hard squares). 1.0 = average over about one pixel, 2.0 = two pixels, and so on.
  private double filterWidth = 0.0;

  // 3D solid checker instead of planar projection (off by default).
  private boolean solid = false;

  // Phong highlight using specularCoeff, shininess and specularColor (off by default).
  private boolean useSpecular = false;

  public CheckerboardMaterial(int color1, int color2, double size, Matrix4 objectInverseTransform) {
    this(
        color1,
        color2,
        size,
        0.1,
        0.7,
        0.8,
        50.0,
        0xFFFFFFFF,
        0.0,
        1.0,
        0.0,
        objectInverseTransform);
  }

  public CheckerboardMaterial(
      int color1,
      int color2,
      double size,
      double ambientCoeff,
      double diffuseCoeff,
      double specularCoeff,
      double shininess,
      int specularColor,
      double reflectivity,
      double ior,
      double transparency,
      Matrix4 objectInverseTransform) {
    this.color1 = color1;
    this.color2 = color2;
    this.size = size;
    this.ambientCoeff = ambientCoeff;
    this.diffuseCoeff = diffuseCoeff;
    this.specularCoeff = specularCoeff;
    this.shininess = shininess;
    this.specularColor = specularColor;
    this.reflectivity = reflectivity;
    this.ior = ior;
    this.transparency = transparency;

    this.specR = (specularColor >> 16) & 0xFF;
    this.specG = (specularColor >> 8) & 0xFF;
    this.specB = specularColor & 0xFF;

    if (objectInverseTransform != null) {
      this.objectInverseTransform = objectInverseTransform;
      this.inverseTransposeTransform = objectInverseTransform.inverseTransposeForNormal();
    } else {
      this.objectInverseTransform = Matrix4.identity();
      this.inverseTransposeTransform = Matrix4.identity();
    }
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    if (tm == null) tm = Matrix4.identity();
    this.objectInverseTransform = tm;
    this.inverseTransposeTransform = tm.inverseTransposeForNormal();
  }

  @Override
  public int getColorAt(Point3 worldPoint, Vector3 worldNormal, Light light, Point3 viewerPos) {
    // 1. Get checkerboard pattern color - ZERO ALLOCATION
    int patternColor = calculatePatternColor(worldPoint, worldNormal, viewerPos);
    int pR = (patternColor >> 16) & 0xFF;
    int pG = (patternColor >> 8) & 0xFF;
    int pB = patternColor & 0xFF;

    // 2. Get light properties - ZERO ALLOCATION
    LightProperties.getLightProperties(light, worldPoint, tempLightProps);
    tempLightDir.set(tempLightProps.direction);

    // 3. Light color
    int lightColor = tempLightProps.color;
    int lightR = (lightColor >> 16) & 0xFF;
    int lightG = (lightColor >> 8) & 0xFF;
    int lightB = lightColor & 0xFF;

    // 4. Ambient-only path
    if (light instanceof MuratAmbientLight) {
      double intensity = tempLightProps.intensity;
      int r = (int) Math.min(255, pR * ambientCoeff * intensity * lightR / 255.0);
      int g = (int) Math.min(255, pG * ambientCoeff * intensity * lightG / 255.0);
      int b = (int) Math.min(255, pB * ambientCoeff * intensity * lightB / 255.0);
      r = r < 0 ? 0 : r;
      g = g < 0 ? 0 : g;
      b = b < 0 ? 0 : b;
      return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // 5. View direction - ZERO ALLOCATION
    tempViewerPoint.set(viewerPos);
    tempViewDir.set(tempViewerPoint);
    tempViewDir.subtract(worldPoint);
    tempViewDir.normalize();

    // 6. Diffuse
    double NdotL = Math.max(0.0, worldNormal.dot(tempLightDir));
    double diffuseFactor = ambientCoeff + diffuseCoeff * NdotL * tempLightProps.intensity;

    // 7. Reflection direction - ZERO ALLOCATION
    tempReflectDir.set(tempLightDir);
    tempReflectDir.negate();
    tempReflectDir.reflect(worldNormal, tempReflectDir);

    // 8. Specular
    double RdotV = Math.max(0.0, tempReflectDir.dot(tempViewDir));
    double specFactor = 0;
    if (useSpecular && NdotL > 0.0) {
      specFactor = Math.pow(RdotV, shininess) * specularCoeff * tempLightProps.intensity;
    }

    // 9. Combine
    int r = (int) Math.min(255, pR * diffuseFactor * lightR / 255.0 + specR * specFactor);
    int g = (int) Math.min(255, pG * diffuseFactor * lightG / 255.0 + specG * specFactor);
    int b = (int) Math.min(255, pB * diffuseFactor * lightB / 255.0 + specB * specFactor);

    r = r < 0 ? 0 : r;
    g = g < 0 ? 0 : g;
    b = b < 0 ? 0 : b;

    return 0xFF000000 | (r << 16) | (g << 8) | b;
  }

  private int calculatePatternColor(Point3 worldPoint, Vector3 worldNormal) {
    return calculatePatternColor(worldPoint, worldNormal, null);
  }

  private int calculatePatternColor(Point3 worldPoint, Vector3 worldNormal, Point3 viewerPos) {
    // Transform to local space - ZERO ALLOCATION
    objectInverseTransform.transformPoint(worldPoint, tempLocalPoint);

    if (solid) {
      double su = tempLocalPoint.x * size + 1e-10;
      double sv = tempLocalPoint.y * size + 1e-10;
      double sw = tempLocalPoint.z * size + 1e-10;
      if (filterWidth > 0.0 && viewerPos != null) {
        int filteredSolid = filteredSolidColor(su, sv, sw, viewerPos);
        if (filteredSolid != 0) {
          return filteredSolid;
        }
      }
      return ((int) Math.floor(su) + (int) Math.floor(sv) + (int) Math.floor(sw)) % 2 == 0
          ? color1
          : color2;
    }

    inverseTransposeTransform.transformDirection(worldNormal, tempTransformedNormal);
    tempLocalNormal.set(tempTransformedNormal);
    tempLocalNormal.normalize();

    double absNx = Math.abs(tempLocalNormal.x);
    double absNy = Math.abs(tempLocalNormal.y);
    double absNz = Math.abs(tempLocalNormal.z);

    // axis: 0 = u from y, v from z; 1 = u from x, v from z; 2 = u from x, v from y
    int axis;
    double u, v;
    if (absNx > absNy && absNx > absNz) {
      axis = 0;
      u = tempLocalPoint.y * size + 1e-10;
      v = tempLocalPoint.z * size + 1e-10;
    } else if (absNy > absNx && absNy > absNz) {
      axis = 1;
      u = tempLocalPoint.x * size + 1e-10;
      v = tempLocalPoint.z * size + 1e-10;
    } else {
      axis = 2;
      u = tempLocalPoint.x * size + 1e-10;
      v = tempLocalPoint.y * size + 1e-10;
    }

    if (filterWidth > 0.0 && viewerPos != null) {
      int filtered = filteredPatternColor(u, v, axis, viewerPos);
      if (filtered != 0) {
        return filtered;
      }
    }

    return ((int) Math.floor(u) + (int) Math.floor(v)) % 2 == 0 ? color1 : color2;
  }

  /**
   * Box-filtered checker colour. Works in local space: the footprint of one pixel on the surface is
   * an ellipse (wide along the view direction on a tilted surface, narrow across it). Its width
   * along the u and v axes of the pattern is converted to cell units, and the average colour is
   * computed with the closed form of the integral of a square wave. Returns 0 if the footprint
   * cannot be computed (the caller then uses the hard-edged pattern).
   */
  private int filteredPatternColor(double u, double v, int axis, Point3 viewerPos) {
    objectInverseTransform.transformPoint(viewerPos, tempLocalViewer);
    double vx = tempLocalViewer.x - tempLocalPoint.x;
    double vy = tempLocalViewer.y - tempLocalPoint.y;
    double vz = tempLocalViewer.z - tempLocalPoint.z;
    double d = Math.sqrt(vx * vx + vy * vy + vz * vz);
    if (d < 1e-9) {
      return 0;
    }
    vx /= d;
    vy /= d;
    vz /= d;

    double nx = tempLocalNormal.x;
    double ny = tempLocalNormal.y;
    double nz = tempLocalNormal.z;
    double ndv = nx * vx + ny * vy + nz * vz;
    double cosT = Math.abs(ndv);
    if (cosT < 0.02) {
      cosT = 0.02; // grazing angle: limit the stretch so the filter stays finite
    }

    // Width of one pixel across the view direction, in local units.
    double across = d * filterWidth * REFERENCE_PIXEL_ANGLE;

    // Tangential part of the view direction = direction of the stretch on the surface.
    double ax = vx - nx * ndv;
    double ay = vy - ny * ndv;
    double az = vz - nz * ndv;
    double al = Math.sqrt(ax * ax + ay * ay + az * az);

    double wu;
    double wv;
    if (al > 1e-6) {
      ax /= al;
      ay /= al;
      az /= al;
      double along = across / cosT; // stretched side of the ellipse
      // Second axis of the ellipse: n x a (unit length because n is perpendicular to a).
      double bx = ny * az - nz * ay;
      double by = nz * ax - nx * az;
      double bz = nx * ay - ny * ax;

      double auX = ax * along, auY = ay * along, auZ = az * along;
      double buX = bx * across, buY = by * across, buZ = bz * across;

      double uA, uB, vA, vB;
      if (axis == 0) {
        uA = auY;
        uB = buY;
        vA = auZ;
        vB = buZ;
      } else if (axis == 1) {
        uA = auX;
        uB = buX;
        vA = auZ;
        vB = buZ;
      } else {
        uA = auX;
        uB = buX;
        vA = auY;
        vB = buY;
      }
      wu = Math.sqrt(uA * uA + uB * uB) * size;
      wv = Math.sqrt(vA * vA + vB * vB) * size;
    } else {
      // Looking straight at the surface: the footprint is a circle.
      wu = across * size;
      wv = across * size;
    }

    if (wu < 1e-4) wu = 1e-4;
    if (wv < 1e-4) wv = 1e-4;

    double iu = squareWaveAverage(u, wu);
    double iv = squareWaveAverage(v, wv);
    double c = 0.5 - 0.5 * iu * iv; // 0 = color1, 1 = color2 (same parity rule as the hard test)

    return blend(c);
  }

  /**
   * Same box filter for the solid 3D checker. The footprint of one pixel is taken as a circle (the
   * same width on all three axes), and the colour is the product of three square wave averages.
   */
  private int filteredSolidColor(double u, double v, double w, Point3 viewerPos) {
    objectInverseTransform.transformPoint(viewerPos, tempLocalViewer);
    double vx = tempLocalViewer.x - tempLocalPoint.x;
    double vy = tempLocalViewer.y - tempLocalPoint.y;
    double vz = tempLocalViewer.z - tempLocalPoint.z;
    double d = Math.sqrt(vx * vx + vy * vy + vz * vz);
    if (d < 1e-9) {
      return 0;
    }
    double width = d * filterWidth * REFERENCE_PIXEL_ANGLE * size;
    if (width < 1e-4) width = 1e-4;

    double c =
        0.5
            - 0.5
                * squareWaveAverage(u, width)
                * squareWaveAverage(v, width)
                * squareWaveAverage(w, width);
    return blend(c);
  }

  /** Blends color1 (c = 0) and color2 (c = 1). Never returns 0, which means "not computed". */
  private int blend(double c) {
    int a1 = (color1 >>> 24) & 0xFF, r1 = (color1 >> 16) & 0xFF;
    int g1 = (color1 >> 8) & 0xFF, b1 = color1 & 0xFF;
    int a2 = (color2 >>> 24) & 0xFF, r2 = (color2 >> 16) & 0xFF;
    int g2 = (color2 >> 8) & 0xFF, b2 = color2 & 0xFF;

    int a = (int) Math.round(a1 + (a2 - a1) * c);
    int r = (int) Math.round(r1 + (r2 - r1) * c);
    int g = (int) Math.round(g1 + (g2 - g1) * c);
    int b = (int) Math.round(b1 + (b2 - b1) * c);
    int packed = (a << 24) | (r << 16) | (g << 8) | b;
    return packed == 0 ? 1 : packed; // 0 is reserved as the "not computed" marker
  }

  /**
   * Average of the +1/-1 square wave (period 2, +1 on [0,1), -1 on [1,2)) over the interval [x -
   * w/2, x + w/2]. The result goes smoothly from +-1 (narrow filter) to 0 (wide filter).
   */
  private static double squareWaveAverage(double x, double w) {
    double h = 0.5 * w;
    return 2.0 * (triangle(x - h) - triangle(x + h)) / w;
  }

  /** Triangle wave |fract(x / 2) - 0.5|, the integral of the square wave up to a constant. */
  private static double triangle(double x) {
    double t = x * 0.5;
    t = t - Math.floor(t);
    return Math.abs(t - 0.5);
  }

  /**
   * Turns on pattern filtering. The checker colour is averaged over the area one pixel covers on
   * the surface (a box filter computed in closed form), so distant squares fade to the mean colour
   * instead of producing moire. 0 switches it off (default). A good start is 1.0 with ssGridCount
   * 1, or 0.5 - 1.0 with ssGridCount 2 or more. Values are clamped to 0..8.
   */
  public void setFilterWidth(double width) {
    if (Double.isNaN(width) || width < 0.0) {
      width = 0.0;
    }
    this.filterWidth = Math.min(8.0, width);
  }

  public double getFilterWidth() {
    return filterWidth;
  }

  /**
   * Same as {@link #setFilterWidth(double)} but computed for the real render: one pixel of an image
   * that is imageHeight rows high with the given vertical field of view (degrees).
   */
  public void setFilterFootprint(double fovDegrees, int imageHeight) {
    if (fovDegrees <= 0.0 || fovDegrees >= 179.0 || imageHeight <= 0) {
      setFilterWidth(0.0);
      return;
    }
    double pixelAngle = 2.0 * Math.tan(Math.toRadians(fovDegrees * 0.5)) / imageHeight;
    setFilterWidth(pixelAngle / REFERENCE_PIXEL_ANGLE);
  }

  public boolean isSolid() {
    return solid;
  }

  /** true = 3D solid checker (no seams on curved shapes), false = planar projection. */
  public void setSolid(boolean solid) {
    this.solid = solid;
  }

  public boolean isUseSpecular() {
    return useSpecular;
  }

  /** true = adds a Phong highlight from specularCoeff, shininess and specularColor. */
  public void setUseSpecular(boolean useSpecular) {
    this.useSpecular = useSpecular;
  }

  public void setColor1(int color) {
    this.color1 = color;
  }

  public void setColor2(int color) {
    this.color2 = color;
  }

  public int getColor1() {
    return color1;
  }

  public int getColor2() {
    return color2;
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
    sb.append("CheckerboardMaterial checkerboardmaterial {\n");
    sb.append("        color1 = ").append(ColorUtil.toColorString(color1)).append(";\n");
    sb.append("        color2 = ").append(ColorUtil.toColorString(color2)).append(";\n");
    sb.append("        size = ").append(size).append(";\n");
    sb.append("        ambientCoeff = ").append(ambientCoeff).append(";\n");
    sb.append("        diffuseCoeff = ").append(diffuseCoeff).append(";\n");
    sb.append("        specularCoeff = ").append(specularCoeff).append(";\n");
    sb.append("        shininess = ").append(shininess).append(";\n");
    sb.append("        specularColor = ")
        .append(ColorUtil.toColorString(specularColor))
        .append(";\n");
    sb.append("        reflectivity = ").append(reflectivity).append(";\n");
    sb.append("        ior = ").append(ior).append(";\n");
    sb.append("        transparency = ").append(transparency).append(";\n");
    if (filterWidth != 0.0) {
      sb.append("        filterWidth = ").append(filterWidth).append(";\n");
    }
    if (solid) {
      sb.append("        solid = true;\n");
    }
    if (useSpecular) {
      sb.append("        useSpecular = true;\n");
    }
    sb.append("    }");
    return sb.toString();
  }
}
