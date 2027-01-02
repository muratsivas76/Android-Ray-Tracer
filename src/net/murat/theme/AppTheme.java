package net.murat.theme;

/**
 * Immutable color palette model representing a Day or Night UI theme for the Android Ray Tracer
 * editor and controls.
 *
 * <p>Besides the original editor/button colors, a theme now carries the colors of the surrounding
 * UI: the cards that wrap the render preview and the editor, the secondary text shown directly on
 * the screen background (status line), the hint color and the text color used on cards. When a
 * theme is created with the short constructor, these extra colors are derived from the basic
 * palette, so existing theme definitions keep working unchanged.
 */
public class AppTheme {

  public final String name;
  public final boolean isDark;
  public final int screenBg;
  public final int editorBg;
  public final int editorFg;
  public final int editorBorder;
  public final int buttonTint;
  public final int buttonText;

  /** Card background. Day themes keep the classic white card; night themes use a lifted tone. */
  public final int cardBg;

  /** Card outline. Used by night themes (day themes draw a soft shadow instead). */
  public final int cardBorder;

  /** Text color used on top of cards (for example the loading message). */
  public final int cardFg;

  /** Muted text color drawn directly on the screen background (for example the status line). */
  public final int secondaryFg;

  /** Hint color of the editor. */
  public final int hintFg;

  /** Original constructor. The extra colors are derived from the basic palette. */
  public AppTheme(
      String name,
      boolean isDark,
      int screenBg,
      int editorBg,
      int editorFg,
      int editorBorder,
      int buttonTint,
      int buttonText) {
    this(
        name,
        isDark,
        screenBg,
        editorBg,
        editorFg,
        editorBorder,
        buttonTint,
        buttonText,
        deriveCardBg(isDark, screenBg, editorFg),
        deriveCardBorder(isDark, screenBg, editorFg),
        deriveSecondaryFg(isDark, screenBg, editorFg),
        deriveHintFg(editorBg, editorFg));
  }

  /** Full constructor. Every color of the theme is given explicitly. */
  public AppTheme(
      String name,
      boolean isDark,
      int screenBg,
      int editorBg,
      int editorFg,
      int editorBorder,
      int buttonTint,
      int buttonText,
      int cardBg,
      int cardBorder,
      int secondaryFg,
      int hintFg) {
    this.name = name;
    this.isDark = isDark;
    this.screenBg = screenBg;
    this.editorBg = editorBg;
    this.editorFg = editorFg;
    this.editorBorder = editorBorder;
    this.buttonTint = buttonTint;
    this.buttonText = buttonText;
    this.cardBg = cardBg;
    this.cardBorder = cardBorder;
    this.cardFg = isDark ? editorFg : 0xFF1A1A1A;
    this.secondaryFg = secondaryFg;
    this.hintFg = hintFg;
  }

  /**
   * Linear blend of two opaque colors.
   *
   * @param from color returned when t is 0
   * @param to color returned when t is 1
   * @param t blend amount, clamped to 0..1
   */
  public static int blend(int from, int to, float t) {
    if (t < 0f) {
      t = 0f;
    }
    if (t > 1f) {
      t = 1f;
    }
    int r = Math.round(((from >> 16) & 0xFF) * (1f - t) + ((to >> 16) & 0xFF) * t);
    int g = Math.round(((from >> 8) & 0xFF) * (1f - t) + ((to >> 8) & 0xFF) * t);
    int b = Math.round((from & 0xFF) * (1f - t) + (to & 0xFF) * t);
    return 0xFF000000 | (r << 16) | (g << 8) | b;
  }

  private static int deriveCardBg(boolean isDark, int screenBg, int editorFg) {
    // Day: the classic white card. Night: the screen tone lifted a little toward the text color.
    return isDark ? blend(screenBg, editorFg, 0.07f) : 0xFFFFFFFF;
  }

  private static int deriveCardBorder(boolean isDark, int screenBg, int editorFg) {
    return isDark ? blend(screenBg, editorFg, 0.20f) : 0x00000000;
  }

  private static int deriveSecondaryFg(boolean isDark, int screenBg, int editorFg) {
    return isDark ? blend(screenBg, editorFg, 0.70f) : 0xFF555555;
  }

  private static int deriveHintFg(int editorBg, int editorFg) {
    return blend(editorBg, editorFg, 0.50f);
  }

  @Override
  public String toString() {
    return name;
  }
}
