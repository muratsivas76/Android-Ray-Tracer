package net.murat.theme;

/**
 * Immutable color palette model representing a Day or Night UI theme
 * for the Android Ray Tracer editor and controls.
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

  public AppTheme(
      String name,
      boolean isDark,
      int screenBg,
      int editorBg,
      int editorFg,
      int editorBorder,
      int buttonTint,
      int buttonText) {
    this.name = name;
    this.isDark = isDark;
    this.screenBg = screenBg;
    this.editorBg = editorBg;
    this.editorFg = editorFg;
    this.editorBorder = editorBorder;
    this.buttonTint = buttonTint;
    this.buttonText = buttonText;
  }

  @Override
  public String toString() {
    return name;
  }
  
}
