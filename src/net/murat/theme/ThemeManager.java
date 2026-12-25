package net.murat.theme;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import java.util.ArrayList;
import java.util.List;
import net.murat.uikit.MEditor;
import net.murat.uikit.MOptionPane;

/**
 * Provides built-in Day and Night themes and applies the selected palette to the Activity, MEditor,
 * system bars, and action buttons.
 *
 * <p>Updated for professional card-based UI: Button backgrounds are now handled by XML drawables
 * (bg_button_*.xml) to preserve distinct action colors. This manager now focuses on text colors,
 * editor styling, and system bars.
 */
public class ThemeManager {

  private static final List<AppTheme> THEMES = new ArrayList<AppTheme>();

  static {
    // =====================================================================
    // DAY THEMES (6)
    // =====================================================================
    THEMES.add(
        new AppTheme(
            "Day 1 - Classic Light",
            false,
            0xFFFFFFFF,
            0xFFEFEFEF,
            0xFF000000,
            0xFF00AA00,
            0x00000000,
            0xFF000000));
    THEMES.add(
        new AppTheme(
            "Day 2 - Warm Sepia (Reading)",
            false,
            0xFFF4ECD8,
            0xFFFDF6E3,
            0xFF433422,
            0xFFB58900,
            0xFFE6D8B8,
            0xFF433422));
    THEMES.add(
        new AppTheme(
            "Day 3 - Nordic Frost",
            false,
            0xFFE5E9F0,
            0xFFECEFF4,
            0xFF2E3440,
            0xFF5E81AC,
            0xFFD8DEE9,
            0xFF2E3440));
    THEMES.add(
        new AppTheme(
            "Day 4 - Soft Mint Breeze",
            false,
            0xFFE8F5E9,
            0xFFF1F8F2,
            0xFF1B4332,
            0xFF2D6A4F,
            0xFFC8E6C9,
            0xFF1B4332));
    THEMES.add(
        new AppTheme(
            "Day 5 - Lavender Mist",
            false,
            0xFFF3E5F5,
            0xFFFAF5FC,
            0xFF311B92,
            0xFF7E57C2,
            0xFFE1BEE7,
            0xFF311B92));
    THEMES.add(
        new AppTheme(
            "Day 6 - Desert Sand",
            false,
            0xFFF5EBE0,
            0xFFFAF4EE,
            0xFF3D2C2E,
            0xFFD5A021,
            0xFFE3D5CA,
            0xFF3D2C2E));

    // =====================================================================
    // NIGHT THEMES (6)
    // =====================================================================
    THEMES.add(
        new AppTheme(
            "Night 1 - Pure AMOLED Black",
            true,
            0xFF000000,
            0xFF121212,
            0xFFC8C8C8,
            0xFF1B5E20,
            0xFF333333,
            0xFFC8C8C8));
    THEMES.add(
        new AppTheme(
            "Night 2 - Midnight Blue",
            true,
            0xFF0D1117,
            0xFF161B22,
            0xFFC9D1D9,
            0xFF1F6FEB,
            0xFF21262D,
            0xFF58A6FF));
    THEMES.add(
        new AppTheme(
            "Night 3 - Dracula Purple",
            true,
            0xFF1E1F29,
            0xFF282A36,
            0xFFF8F8F2,
            0xFFBD93F9,
            0xFF44475A,
            0xFFFF79C6));
    THEMES.add(
        new AppTheme(
            "Night 4 - Hacker Matrix",
            true,
            0xFF000800,
            0xFF051405,
            0xFF00FF41,
            0xFF008F11,
            0xFF0D2B0D,
            0xFF00FF41));
    THEMES.add(
        new AppTheme(
            "Night 5 - Monokai Charcoal",
            true,
            0xFF1E1F1C,
            0xFF272822,
            0xFFF8F8F2,
            0xFFA6E22E,
            0xFF3E3D32,
            0xFFE6DB74));
    THEMES.add(
        new AppTheme(
            "Night 6 - Obsidian Crimson",
            true,
            0xFF140C0E,
            0xFF1F1215,
            0xFFEAE0E2,
            0xFFB71C1C,
            0xFF331C21,
            0xFFFF8A80));
  }

  public static List<AppTheme> getThemes() {
    return THEMES;
  }

  public static String[] getThemeNames() {
    String[] names = new String[THEMES.size()];
    for (int i = 0; i < THEMES.size(); i++) {
      names[i] = THEMES.get(i).name;
    }
    return names;
  }

  /**
   * Applies the selected theme to the UI.
   *
   * <p>Note: Button background colors are now managed by XML drawables (bg_button_*.xml) to
   * maintain distinct action colors (orange for movie, green for generate, etc.). This method only
   * updates button text colors to ensure contrast.
   */
  @SuppressWarnings("deprecation")
  public static void applyTheme(
      Activity activity, AppTheme theme, MEditor editor, Button[] buttons) {
    if (activity == null || theme == null || editor == null) {
      return;
    }

    // 1. Root background
    View root = activity.findViewById(android.R.id.content);
    if (root != null) {
      root.setBackgroundColor(theme.screenBg);
    }

    // 2. System bars (API 21+)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      activity.getWindow().setStatusBarColor(theme.screenBg);
      activity.getWindow().setNavigationBarColor(theme.screenBg);
    }

    // 3. Editor styling
    int borderPx = (int) (2 * activity.getResources().getDisplayMetrics().density);
    editor.setTextColor(theme.editorFg);
    editor.setBackgroundWithBorder(theme.editorBg, theme.editorBorder, borderPx);

    // 4. Button text colors (backgrounds are handled by XML drawables)
    if (buttons != null) {
      for (int i = 0; i < buttons.length; i++) {
        Button btn = buttons[i];
        if (btn == null) continue;
        btn.setTextColor(theme.buttonText);
      }
    }

    // 5. Dialog/OptionPane theme
    MOptionPane.setThemeColors(theme.editorBg, theme.editorFg, theme.editorBorder);
  }
}
