package net.murat.material;

import net.murat.math.Matrix4;
import net.murat.math.Point3;
import net.murat.math.Vector3;
import net.murat.util.ColorUtil;

/**
 * Cesm-i Bulbul: clear Beykoz glass with white and cobalt blue stripes spiralling upwards around
 * the object Y axis. The glass itself is PureDielectricMaterial; the stripes are an overlay lying
 * on the surface and they follow translate, rotate and scale of the shape.
 *
 * <p>Each period holds one white and one blue stripe. stripeWidth is the fraction of the period
 * covered by each of them (0.5 leaves no clear glass). turns is the number of full revolutions a
 * stripe makes per unit of height, a negative value twists the other way. The alpha of the stripe
 * colors sets how opaque the stripes are.
 */
public class CesmiBulbulMaterial extends PureDielectricMaterial {

  private static final double EDGE = 0.04; // soft stripe border, fraction of a period

  private int whiteColor = 0xF0FFFFFF;
  private int blueColor = 0xE01E4FBF;
  private int stripeCount = 10;
  private double stripeWidth = 0.26;
  private double turns = 0.35;
  private double overlayAmbient = 0.45;

  private Matrix4 inverseTransform = new Matrix4();
  private final Point3 tempLocalPoint = new Point3();

  public CesmiBulbulMaterial() {
    super();
  }

  public CesmiBulbulMaterial(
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
  }

  @Override
  public int getOverlayColor(Point3 point, Vector3 normal) {
    inverseTransform.transformPoint(point, tempLocalPoint);

    double around = Math.atan2(tempLocalPoint.z, tempLocalPoint.x) / (2.0 * Math.PI);
    double phase = stripeCount * (around + turns * tempLocalPoint.y);
    double u = phase - Math.floor(phase);

    double white = coverage(u, 0.25);
    if (white > 0.0) {
      return fade(whiteColor, white);
    }
    double blue = coverage(u, 0.75);
    if (blue > 0.0) {
      return fade(blueColor, blue);
    }
    return 0x00000000;
  }

  private double coverage(double u, double center) {
    double value = (0.5 * stripeWidth - Math.abs(u - center)) / EDGE + 0.5;
    return Math.max(0.0, Math.min(1.0, value));
  }

  private static int fade(int color, double amount) {
    int alpha = (int) ((color >>> 24) * amount + 0.5);
    return (alpha << 24) | (color & 0x00FFFFFF);
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.inverseTransform = tm != null ? tm : new Matrix4();
  }

  // ===== SETTERS/GETTERS =====

  public int getWhiteColor() {
    return whiteColor;
  }

  public void setWhiteColor(int whiteColor) {
    this.whiteColor = whiteColor;
  }

  public int getBlueColor() {
    return blueColor;
  }

  public void setBlueColor(int blueColor) {
    this.blueColor = blueColor;
  }

  public int getStripeCount() {
    return stripeCount;
  }

  /** A whole number keeps the pattern seamless around the object. */
  public void setStripeCount(int stripeCount) {
    this.stripeCount = Math.max(1, stripeCount);
  }

  public double getStripeWidth() {
    return stripeWidth;
  }

  public void setStripeWidth(double stripeWidth) {
    this.stripeWidth = Math.max(0.0, Math.min(0.5, stripeWidth));
  }

  public double getTurns() {
    return turns;
  }

  public void setTurns(double turns) {
    this.turns = turns;
  }

  @Override
  public double getOverlayAmbient() {
    return overlayAmbient;
  }

  public void setOverlayAmbient(double overlayAmbient) {
    this.overlayAmbient = Math.max(0.0, Math.min(1.0, overlayAmbient));
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("CesmiBulbulMaterial cesmibulbul {\n");
    line(sb, "glassColor", ColorUtil.toColorString(getGlassColor()));
    line(sb, "specularColor", ColorUtil.toColorString(getSpecularColor()));
    line(sb, "ior", String.valueOf(getIndexOfRefraction()));
    line(sb, "transparency", String.valueOf(getTransparency()));
    line(sb, "absorptionDistance", String.valueOf(getAbsorptionDistance()));
    line(sb, "shininess", String.valueOf(getShininess()));
    line(sb, "specularStrength", String.valueOf(getSpecularStrength()));
    line(sb, "whiteColor", ColorUtil.toColorString(whiteColor));
    line(sb, "blueColor", ColorUtil.toColorString(blueColor));
    line(sb, "stripeCount", String.valueOf(stripeCount));
    line(sb, "stripeWidth", String.valueOf(stripeWidth));
    line(sb, "turns", String.valueOf(turns));
    line(sb, "overlayAmbient", String.valueOf(overlayAmbient));
    sb.append("    }");
    return sb.toString();
  }

  private static void line(StringBuilder sb, String name, String value) {
    sb.append("        ").append(name).append(" = ").append(value).append(";\n");
  }
}
