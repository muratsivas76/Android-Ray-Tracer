package net.murat.uikit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.TextView;

/**
 * MOptionPane is a lightweight JOptionPane alternative for Android. Fully compatible with Android
 * API 29 and legacy Java 6-8 without lambda expressions. All internal source code comments follow
 * strict English standards.
 *
 * @author Murat
 */
public class MOptionPane {

  public static final int YES_OPTION = 1;
  public static final int NO_OPTION = 0;
  public static final int CANCEL_OPTION = -1;

  private final Activity hostActivity;
  private int selectedIndex = -1;
  private int confirmedOption = CANCEL_OPTION;
  private String inputResult = null;

  // Global theme colors shared across all MOptionPane dialogs
  private static boolean customThemeActive = false;
  private static int themeBgColor = 0xFFFFFFFF;
  private static int themeFgColor = 0xFF000000;
  private static int themeBorderColor = 0xFF00AA00;
  private static boolean themeIsDark = false;

  /**
   * Sets the active theme palette for all subsequent MOptionPane dialogs. Whether the palette is
   * dark is guessed from the brightness of the background color.
   */
  public static void setThemeColors(int bgColor, int fgColor, int borderColor) {
    int r = (bgColor >> 16) & 0xFF;
    int g = (bgColor >> 8) & 0xFF;
    int b = bgColor & 0xFF;
    boolean dark = (0.299 * r + 0.587 * g + 0.114 * b) < 128.0;
    setThemeColors(bgColor, fgColor, borderColor, dark);
  }

  /**
   * Sets the active theme palette and tells whether it is a dark one. A dark palette makes dialogs
   * created by {@link #newBuilder(Context)} use the dark Material dialog base theme, so system
   * widgets (edit box underline, check box, default list rows) match the night look.
   */
  public static void setThemeColors(
      int bgColor, int fgColor, int borderColor, boolean isDark) {
    customThemeActive = true;
    themeBgColor = bgColor;
    themeFgColor = fgColor;
    themeBorderColor = borderColor;
    themeIsDark = isDark;
  }

  /** Returns true after a theme palette has been set. */
  public static boolean isThemeActive() {
    return customThemeActive;
  }

  /** Returns true if the active palette is a dark one. */
  public static boolean isThemeDark() {
    return themeIsDark;
  }

  /** Returns the active theme background color. */
  public static int getThemeBg() {
    return themeBgColor;
  }

  /** Returns the active theme text color. */
  public static int getThemeFg() {
    return themeFgColor;
  }

  /** Returns the active theme border color. */
  public static int getThemeBorder() {
    return themeBorderColor;
  }

  /**
   * Creates an AlertDialog.Builder whose base theme matches the active palette: the dark Material
   * dialog theme for night palettes, the activity's own dialog theme otherwise.
   */
  public static AlertDialog.Builder newBuilder(Context context) {
    if (customThemeActive && themeIsDark) {
      return new AlertDialog.Builder(context, android.R.style.Theme_Material_Dialog_Alert);
    }
    return new AlertDialog.Builder(context);
  }

  /**
   * Creates and shows the dialog of the given builder and applies the active theme to it. Use this
   * instead of {@code builder.show()} for dialogs built with {@link #newBuilder(Context)}.
   */
  public static AlertDialog showThemed(AlertDialog.Builder builder) {
    AlertDialog dialog = builder.create();
    dialog.show();
    applyDialogTheme(dialog);
    return dialog;
  }

  public interface OnConfirmListener {
    void onResult(int option);
  }

  public interface OnInputListener {
    void onResult(String input);
  }

  public interface OnChoiceListener {
    void onResult(int index);
  }

  /**
   * Constructs the MOptionPane with a verified Activity context.
   *
   * @param hostActivity The parent activity hosting the dialogs
   */
  public MOptionPane(Activity hostActivity) {
    if (hostActivity == null) {
      throw new IllegalArgumentException("Host Activity cannot be null");
    }
    this.hostActivity = hostActivity;
  }

  public Activity getActivity() {
    return this.hostActivity;
  }

  /**
   * Displays a basic notification message dialog to the user.
   *
   * @param message The string content to display
   */
  public void showMessageDialog(String message) {
    AlertDialog.Builder builder = newBuilder(this.hostActivity);
    builder.setMessage(message != null ? message : "");
    builder.setCancelable(false);
    builder.setPositiveButton("OK", null);
    showThemed(builder);
  }

  /**
   * Legacy input dialog support to maintain backwards compatibility across the project ecosystem.
   */
  public void showInputDialog(String message, final OnInputListener listener) {
    showInputDialog(message, null, listener);
  }

  /**
   * High-comfort input dialog that pre-populates the text field with a default configuration state.
   * Bypasses the keyboard ghosting issue by introducing a micro-delay handler. This allows the OS
   * to finish the keyboard hide animation before downstream heavy UI tasks execute.
   */
  public void showInputDialog(String message, String defaultText, final OnInputListener listener) {
    this.inputResult = null;

    final EditText inputField = new EditText(this.hostActivity);
    inputField.setPadding(32, 16, 32, 16);

    if (defaultText != null && !defaultText.isEmpty()) {
      inputField.setText(defaultText);

      // If the incoming text is a long report stream, keep caret at origin for top-aligned
      // visibility.
      // Otherwise position caret at end for comfortable backspace editing.
      if (defaultText.length() > 32) {
        inputField.setSelection(0);
      } else {
        inputField.setSelection(defaultText.length());
      }
    }

    AlertDialog.Builder builder = newBuilder(this.hostActivity);
    builder.setMessage(message != null ? message : "");
    builder.setView(inputField);
    builder.setCancelable(false);

    builder.setPositiveButton(
        "OK",
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            MOptionPane.this.inputResult = inputField.getText().toString();

            // 1. Force hide the keyboard immediately using the window layer
            if (dialog instanceof AlertDialog) {
              hideKeyboardDirectly(((AlertDialog) dialog).getWindow());
            }

            // 2. Dismiss the dialog window right away
            dialog.dismiss();

            // 3. Postpone the heavy text manipulation callback by 150ms.
            // This gives the OS breathing room to drop the keyboard smoothly.
            if (listener != null) {
              new android.os.Handler(android.os.Looper.getMainLooper())
                  .postDelayed(
                      new Runnable() {
                        @Override
                        public void run() {
                          listener.onResult(MOptionPane.this.inputResult);
                        }
                      },
                      150);
            }
          }
        });

    builder.setNegativeButton(
        "Cancel",
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            if (dialog instanceof AlertDialog) {
              hideKeyboardDirectly(((AlertDialog) dialog).getWindow());
            }
            dialog.dismiss();

            if (listener != null) {
              new android.os.Handler(android.os.Looper.getMainLooper())
                  .postDelayed(
                      new Runnable() {
                        @Override
                        public void run() {
                          listener.onResult(null);
                        }
                      },
                      150);
            }
          }
        });

    final AlertDialog dialog = builder.create();

    // Prevent the dialog's EditText from automatically stealing focus
    // and triggering the keyboard when the dialog first appears
    dialog.setOnShowListener(
        new DialogInterface.OnShowListener() {
          @Override
          public void onShow(DialogInterface dialogInterface) {
            inputField.clearFocus();
            hideKeyboardDirectly(dialog.getWindow());
          }
        });

    dialog.show();
    applyDialogTheme(dialog);
  }

  /** Displays a two-option confirmation layout (Yes / No). */
  public void showConfirmDialog(String message, final OnConfirmListener listener) {
    this.confirmedOption = CANCEL_OPTION;

    AlertDialog.Builder builder = newBuilder(this.hostActivity);
    builder.setMessage(message != null ? message : "");
    builder.setCancelable(false);

    builder.setPositiveButton(
        "Yes",
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            MOptionPane.this.confirmedOption = YES_OPTION;
            if (listener != null) {
              listener.onResult(YES_OPTION);
            }
          }
        });

    builder.setNegativeButton(
        "No",
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            MOptionPane.this.confirmedOption = NO_OPTION;
            if (listener != null) {
              listener.onResult(NO_OPTION);
            }
          }
        });

    showThemed(builder);
  }

  /** Displays a single-choice item selection array list. */
  public void showSingleChoiceDialog(
      String message, final String[] options, final OnChoiceListener listener) {
    this.selectedIndex = -1;

    if (options == null || options.length == 0) {
      return;
    }

    final float density = this.hostActivity.getResources().getDisplayMetrics().density;
    final int hPad = (int) (18 * density);
    final int vPad = (int) (14 * density);

    ArrayAdapter<String> adapter =
        new ArrayAdapter<String>(this.hostActivity, android.R.layout.simple_list_item_1, options) {
          @Override
          public View getView(int position, View convertView, ViewGroup parent) {
            TextView tv = (TextView) super.getView(position, convertView, parent);
            tv.setText(options[position]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            tv.setTypeface(
                android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
            tv.setLetterSpacing(0.02f);
            tv.setPadding(hPad, vPad, hPad, vPad);
            tv.setGravity(android.view.Gravity.CENTER_VERTICAL);
            if (customThemeActive) {
              tv.setBackgroundColor(themeBgColor);
              tv.setTextColor(themeFgColor);
            }
            return tv;
          }
        };

    AlertDialog.Builder builder = newBuilder(this.hostActivity);
    builder.setTitle(message != null ? message : "Select an Option");
    builder.setCancelable(false);

    builder.setAdapter(
        adapter,
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            MOptionPane.this.selectedIndex = which;
            if (listener != null) {
              listener.onResult(which);
            }
          }
        });

    builder.setNegativeButton(
        "Cancel",
        new DialogInterface.OnClickListener() {
          @Override
          public void onClick(DialogInterface dialog, int which) {
            if (listener != null) {
              listener.onResult(-1);
            }
          }
        });

    AlertDialog dialog = builder.create();
    dialog.show();
    applyDialogTheme(dialog);
  }

  /** Applies the active theme palette to an AlertDialog window, title, list, and buttons. */
  public static void applyDialogTheme(AlertDialog dialog) {
    if (!customThemeActive || dialog == null || dialog.getWindow() == null) {
      return;
    }
    int borderPx = (int) (1.5f * dialog.getContext().getResources().getDisplayMetrics().density);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(themeBgColor);
    bg.setStroke(borderPx, themeBorderColor);
    dialog.getWindow().setBackgroundDrawable(bg);

    android.widget.ListView lv = dialog.getListView();
    if (lv != null) {
      lv.setBackgroundColor(themeBgColor);
      lv.setDivider(new ColorDrawable(themeBorderColor));
      lv.setDividerHeight(1);
    }

    tintDialogViews(dialog.getWindow().getDecorView());

    android.widget.Button negBtn = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
    if (negBtn != null) {
      negBtn.setTextColor(themeFgColor);
    }
    android.widget.Button posBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    if (posBtn != null) {
      posBtn.setTextColor(themeFgColor);
    }
  }

  /** Recursively applies theme text color to TextViews inside a dialog hierarchy. */
  private static void tintDialogViews(android.view.View view) {
    if (view instanceof MTextViewer) {
      // The text viewer paints itself (its bubble uses inverted colors), leave it alone.
      return;
    }
    if (view instanceof TextView) {
      ((TextView) view).setTextColor(themeFgColor);
      if (view instanceof EditText) {
        ((TextView) view).setHintTextColor(
            (themeFgColor & 0x00FFFFFF) | 0x80000000); // fg at 50% alpha
      }
    } else if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        tintDialogViews(group.getChildAt(i));
      }
    }
  }

  public String getInputResult() {
    return this.inputResult;
  }

  public int getConfirmedOption() {
    return this.confirmedOption;
  }

  public int getSelectedIndex() {
    return this.selectedIndex;
  }

  /**
   * High-reliability keyboard suppression engine. Extracts the core window token from the specific
   * Dialog Window layer instead of an active View reference. This bypasses lifecycle
   * race-conditions during immediate view component dismissals.
   *
   * @param window The target dialog window reference containing the active input focus
   */
  private void hideKeyboardDirectly(Window window) {
    if (window != null && window.getDecorView() != null) {
      InputMethodManager imm =
          (InputMethodManager) this.hostActivity.getSystemService(Context.INPUT_METHOD_SERVICE);
      if (imm != null) {
        imm.hideSoftInputFromWindow(window.getDecorView().getWindowToken(), 0);
      }
    }
  }
}
