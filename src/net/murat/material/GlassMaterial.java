package net.murat.material;

import net.murat.util.ColorUtil;

/**
 * Stylized glass ball: the look of a clear glass sphere lying on a checkerboard, as an artist or an
 * image generator draws it, not the strict physical result.
 *
 * <p>GlassMaterial extends PureDielectricMaterial, so every PureDielectricMaterial parameter keeps
 * its meaning (glassColor, specularColor, ior, transparency, absorptionDistance, shininess,
 * specularStrength, upperHemisphereColor, trappedLightLevel). Rays that leave or bounce inside the
 * glass are handled by the exact glass path of the ray tracer. Only the camera rays that enter the
 * glass for the first time are shaded with the stylized composite described below:
 *
 * <ul>
 *   <li>See-through layer: a slightly magnified, barrel shaped view of what lies behind the ball.
 *       The lower half bends like the inside of a bowl.
 *   <li>Ghost layer: a faint, pale, inverted image in the upper half (refraction with ghostIor).
 *   <li>Haze: the distant ground and the horizon seen through the glass dissolve into a soft haze.
 *   <li>Rim: the silhouette turns into a darker band that mirrors the surroundings.
 *   <li>Glint: a bright streak on the rim and star shaped light reflections.
 *   <li>Clarity: how clear the upper half looks, edge smoothing for the see-through layer.
 *   <li>Caustic: the shadow on the surfaces around the ball gets a dark ring and a bright focused
 *       spot, and the ball leaves a dark contact shadow where it touches a surface.
 * </ul>
 *
 * <p>The material is meant for spheres. The sphere center is the translation of the shape
 * transform and the radius is the distance from the center to the hit point. The camera needs a
 * recursion depth of at least 3 for the ghost layer.
 *
 * <p>With causticStrength above 0 the shadow of the ball is made by the material (dark ring, bright
 * focused spot, contact shadow) and the shadowColor of the shape is ignored. With causticStrength 0
 * the shadowColor of the shape is used like before (for example 0x40808080).
 */
public class GlassMaterial extends PureDielectricMaterial {

  /** Default haze color: alpha 0 means it is derived from the scene background color. */
  public static final int AUTO_HAZE = 0x00000000;

  /** Red, green and blue of the default glassColor (0xE8F6EF) at full tint strength. */
  private static final double[] DEFAULT_GLASS_CHANNEL = {232.0, 246.0, 239.0};

  // See-through layer
  private double magnify = 0.8; // 1 = no magnification, smaller pulls the view toward the center
  private double barrel = 0.2; // extra pull at the rim
  private double lowerMagnify = 1.0; // magnification of the lower half (1 = plain floor)
  private double bowlCurve = 0.09; // lower half rows bend down toward the sides
  private double edgeSqueeze = 1.6; // lower half sides are squeezed like wrapping around the ball

  // Ghost layer
  private double ghostIor = 1.7;
  private double ghostAmount = 0.38;

  // Haze
  private double hazeStrength = 0.85; // haze band around the equator
  private int hazeColor = AUTO_HAZE;
  private double skyVeil = 0.1; // how much the sky seen through the glass turns into haze
  private double nearFadeStart = 0.02; // floor rays flatter than this are fully hazed
  private double nearFadeEnd = 0.055; // floor rays steeper than this are not hazed

  // Rim and glints
  private double reflectionIor = 1.5; // Fresnel reflection of the surroundings
  private double rimStrength = 1.0;
  private double rimDarkness = 0.45;
  private double rimGlint = 1.0;
  private double glintStar = 1.0; // 0 = use the plain light highlight instead of star glints

  // Clarity: how crystal clear the upper half looks (0 = the earlier, milkier look)
  private double clarity = 0.65;

  // Edge smoothing: footprint antialiasing of the see-through layer (0 = off)
  private double edgeSmoothing = 1.0;

  // Caustic and shadow on the surfaces around the ball
  private double causticStrength = 1.0; // 0 = old look: plain shadowColor shadow, no caustic
  private double causticSize = 0.35; // radius of the focused spot, in ball radii
  private double shadowDarkness = 0.45; // darkness of the shadow ring and of the contact shadow

  /** Creates the default glass ball: clear glass with a very faint green tint. */
  public GlassMaterial() {
    super();
  }

  public GlassMaterial(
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

  /**
   * Tint of the see-through layer for a path of the given length, relative to the default glass
   * (0xFFE8F6EF, absorptionDistance 2.0). The default glass therefore keeps the tuned look, a
   * darker or more colored glassColor tints the view through the ball.
   *
   * @param channelShift 16 for red, 8 for green, 0 for blue
   * @param distance path length inside the ball
   */
  public double getArtTint(int channelShift, double distance) {
    double reference = DEFAULT_GLASS_CHANNEL[(16 - channelShift) / 8];
    double base = Math.pow(reference / 255.0, distance / 2.0);
    return getTransmittance(channelShift, distance) / Math.max(1e-6, base);
  }

  // ===== SETTERS/GETTERS =====

  public double getMagnify() {
    return magnify;
  }

  public void setMagnify(double magnify) {
    this.magnify = Math.max(0.05, Math.min(3.0, magnify));
  }

  public double getBarrel() {
    return barrel;
  }

  public void setBarrel(double barrel) {
    this.barrel = Math.max(-1.0, Math.min(0.95, barrel));
  }

  public double getLowerMagnify() {
    return lowerMagnify;
  }

  public void setLowerMagnify(double lowerMagnify) {
    this.lowerMagnify = Math.max(0.05, Math.min(3.0, lowerMagnify));
  }

  public double getBowlCurve() {
    return bowlCurve;
  }

  public void setBowlCurve(double bowlCurve) {
    this.bowlCurve = Math.max(-1.0, Math.min(1.0, bowlCurve));
  }

  public double getEdgeSqueeze() {
    return edgeSqueeze;
  }

  public void setEdgeSqueeze(double edgeSqueeze) {
    this.edgeSqueeze = Math.max(-0.9, Math.min(10.0, edgeSqueeze));
  }

  public double getGhostIor() {
    return ghostIor;
  }

  public void setGhostIor(double ghostIor) {
    this.ghostIor = Math.max(1.0, ghostIor);
  }

  public double getGhostAmount() {
    return ghostAmount;
  }

  public void setGhostAmount(double ghostAmount) {
    this.ghostAmount = Math.max(0.0, Math.min(1.0, ghostAmount));
  }

  public double getHazeStrength() {
    return hazeStrength;
  }

  public void setHazeStrength(double hazeStrength) {
    this.hazeStrength = Math.max(0.0, Math.min(1.0, hazeStrength));
  }

  /** Haze color (0xAARRGGBB). Alpha 0 means automatic: derived from the background color. */
  public int getHazeColor() {
    return hazeColor;
  }

  public void setHazeColor(int hazeColor) {
    this.hazeColor = hazeColor;
  }

  public double getSkyVeil() {
    return skyVeil;
  }

  public void setSkyVeil(double skyVeil) {
    this.skyVeil = Math.max(0.0, Math.min(1.0, skyVeil));
  }

  public double getNearFadeStart() {
    return nearFadeStart;
  }

  public void setNearFadeStart(double nearFadeStart) {
    this.nearFadeStart = Math.max(0.0, nearFadeStart);
  }

  public double getNearFadeEnd() {
    return nearFadeEnd;
  }

  public void setNearFadeEnd(double nearFadeEnd) {
    this.nearFadeEnd = Math.max(0.0, nearFadeEnd);
  }

  public double getReflectionIor() {
    return reflectionIor;
  }

  public void setReflectionIor(double reflectionIor) {
    this.reflectionIor = Math.max(1.0, reflectionIor);
  }

  public double getRimStrength() {
    return rimStrength;
  }

  public void setRimStrength(double rimStrength) {
    this.rimStrength = Math.max(0.0, Math.min(1.0, rimStrength));
  }

  public double getRimDarkness() {
    return rimDarkness;
  }

  public void setRimDarkness(double rimDarkness) {
    this.rimDarkness = Math.max(0.0, Math.min(1.0, rimDarkness));
  }

  public double getRimGlint() {
    return rimGlint;
  }

  public void setRimGlint(double rimGlint) {
    this.rimGlint = Math.max(0.0, Math.min(1.0, rimGlint));
  }

  public double getGlintStar() {
    return glintStar;
  }

  public void setGlintStar(double glintStar) {
    this.glintStar = Math.max(0.0, Math.min(2.0, glintStar));
  }

  public double getClarity() {
    return clarity;
  }

  public void setClarity(double clarity) {
    this.clarity = Math.max(0.0, Math.min(1.0, clarity));
  }

  public double getEdgeSmoothing() {
    return edgeSmoothing;
  }

  public void setEdgeSmoothing(double edgeSmoothing) {
    this.edgeSmoothing = Math.max(0.0, Math.min(1.0, edgeSmoothing));
  }

  public double getCausticStrength() {
    return causticStrength;
  }

  public void setCausticStrength(double causticStrength) {
    this.causticStrength = Math.max(0.0, Math.min(3.0, causticStrength));
  }

  public double getCausticSize() {
    return causticSize;
  }

  public void setCausticSize(double causticSize) {
    this.causticSize = Math.max(0.05, Math.min(1.0, causticSize));
  }

  public double getShadowDarkness() {
    return shadowDarkness;
  }

  public void setShadowDarkness(double shadowDarkness) {
    this.shadowDarkness = Math.max(0.0, Math.min(1.0, shadowDarkness));
  }

  /** Writes the parameters of this class (not the inherited ones) as scene file lines. */
  protected void appendArtParameters(StringBuilder sb) {
    artLine(sb, "magnify", String.valueOf(magnify));
    artLine(sb, "barrel", String.valueOf(barrel));
    artLine(sb, "lowerMagnify", String.valueOf(lowerMagnify));
    artLine(sb, "bowlCurve", String.valueOf(bowlCurve));
    artLine(sb, "edgeSqueeze", String.valueOf(edgeSqueeze));
    artLine(sb, "ghostIor", String.valueOf(ghostIor));
    artLine(sb, "ghostAmount", String.valueOf(ghostAmount));
    artLine(sb, "hazeStrength", String.valueOf(hazeStrength));
    artLine(sb, "hazeColor", ColorUtil.toColorString(hazeColor));
    artLine(sb, "skyVeil", String.valueOf(skyVeil));
    artLine(sb, "nearFadeStart", String.valueOf(nearFadeStart));
    artLine(sb, "nearFadeEnd", String.valueOf(nearFadeEnd));
    artLine(sb, "reflectionIor", String.valueOf(reflectionIor));
    artLine(sb, "rimStrength", String.valueOf(rimStrength));
    artLine(sb, "rimDarkness", String.valueOf(rimDarkness));
    artLine(sb, "rimGlint", String.valueOf(rimGlint));
    artLine(sb, "glintStar", String.valueOf(glintStar));
    artLine(sb, "clarity", String.valueOf(clarity));
    artLine(sb, "edgeSmoothing", String.valueOf(edgeSmoothing));
    artLine(sb, "causticStrength", String.valueOf(causticStrength));
    artLine(sb, "causticSize", String.valueOf(causticSize));
    artLine(sb, "shadowDarkness", String.valueOf(shadowDarkness));
  }

  private static void artLine(StringBuilder sb, String name, String value) {
    sb.append("        ").append(name).append(" = ").append(value).append(";\n");
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("GlassMaterial gm {\n");
    artLine(sb, "glassColor", ColorUtil.toColorString(getGlassColor()));
    artLine(sb, "specularColor", ColorUtil.toColorString(getSpecularColor()));
    artLine(sb, "ior", String.valueOf(getIndexOfRefraction()));
    artLine(sb, "transparency", String.valueOf(getTransparency()));
    artLine(sb, "absorptionDistance", String.valueOf(getAbsorptionDistance()));
    artLine(sb, "shininess", String.valueOf(getShininess()));
    artLine(sb, "specularStrength", String.valueOf(getSpecularStrength()));
    artLine(sb, "upperHemisphereColor", String.valueOf(isUpperHemisphereColor()));
    artLine(sb, "trappedLightLevel", String.valueOf(getTrappedLightLevel()));
    appendArtParameters(sb);
    sb.append("    }");
    return sb.toString();
  }
}
