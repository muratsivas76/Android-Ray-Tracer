package net.murat.uikit;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Read-only, selectable text viewer for long texts, meant to be used inside a dialog.
 *
 * <p>It wraps an {@link MEditor}, so the fast-scroll strip on the right edge (a finger dragged
 * along it jumps linearly through the whole text) and the fling scrolling work as everywhere
 * else. On top of the editor it draws a thin visible handle that follows the scroll position,
 * and while the text moves a small bubble next to the handle shows the position in percent. After
 * a short time the bubble fades out and the handle stays dimmed, so the user always sees that
 * there is a strip to grab. The overlay never takes touches, they all go to the editor.
 *
 * <p>The viewer has a fixed height (70 percent of the screen by default), because MEditor scrolls
 * by itself and must not be placed inside a ScrollView.
 *
 * <p>Important: while the text scrolls, nothing in this class may request a layout pass. A layout
 * pass re-measures the wrapped editor, and TextView then scrolls back to the caret (which stays
 * at offset 0 in a viewer). That is why the bubble has a fixed size and the overlay views are
 * switched with INVISIBLE, never with GONE (GONE changes request a layout).
 */
public class MTextViewer extends FrameLayout {

  private static final float IDLE_ALPHA = 0.35f;
  private static final float ACTIVE_ALPHA = 0.95f;
  private static final long HIDE_DELAY_MS = 900L;
  private static final long FADE_MS = 300L;

  private final MEditor editor;
  private final View thumb;
  private final TextView bubble;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable fadeOut;
  private final int thumbHeightPx;
  private final int bubbleHeightPx;
  private int fixedHeightPx;
  private int shownPercent = -1;

  /**
   * Creates the viewer.
   *
   * @param text the whole text to show
   * @param bgColor background color of the text area
   * @param fgColor text color; the handle and the bubble use it too
   */
  public MTextViewer(Context context, CharSequence text, int bgColor, int fgColor) {
    super(context);
    float d = context.getResources().getDisplayMetrics().density;
    fixedHeightPx = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.70f);
    thumbHeightPx = (int) (56 * d);
    bubbleHeightPx = (int) (30 * d);
    int pad = (int) (16 * d);

    editor = new MEditor(context);
    editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
    editor.setLineSpacing(0f, 1.15f);
    editor.setTypeface(Typeface.MONOSPACE);
    editor.setTextColor(fgColor);
    editor.setBackgroundColor(bgColor);
    // Extra room on the right, so the text never runs under the handle.
    editor.setPadding(pad, pad, pad + (int) (10 * d), pad);
    // The handle below replaces the native scroll bar.
    editor.setVerticalScrollBarEnabled(false);
    editor.setEditorText(text == null ? "" : text.toString());
    // Read-only but selectable and copyable, no keyboard.
    editor.setKeyListener(null);
    editor.setTextIsSelectable(true);
    addView(
        editor,
        new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

    GradientDrawable thumbShape = new GradientDrawable();
    thumbShape.setColor(fgColor);
    thumbShape.setCornerRadius(4 * d);
    thumbShape.setStroke((int) Math.max(1f, d), bgColor);
    thumb = new View(context);
    thumb.setBackground(thumbShape);
    thumb.setAlpha(IDLE_ALPHA);
    // INVISIBLE (not GONE): a GONE <-> VISIBLE change would request a layout pass.
    thumb.setVisibility(View.INVISIBLE);
    FrameLayout.LayoutParams tp =
        new FrameLayout.LayoutParams((int) (8 * d), thumbHeightPx, Gravity.TOP | Gravity.END);
    tp.setMarginEnd((int) (4 * d));
    addView(thumb, tp);

    GradientDrawable bubbleShape = new GradientDrawable();
    bubbleShape.setColor(fgColor);
    bubbleShape.setCornerRadius(bubbleHeightPx / 2f);
    bubble = new TextView(context);
    bubble.setTextColor(bgColor);
    bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
    bubble.setTypeface(Typeface.DEFAULT_BOLD);
    bubble.setGravity(Gravity.CENTER);
    bubble.setPadding((int) (10 * d), 0, (int) (10 * d), 0);
    bubble.setBackground(bubbleShape);
    bubble.setAlpha(0f);
    bubble.setVisibility(View.INVISIBLE);
    // Fixed width and height: changing the percent text then only redraws the bubble and never
    // requests a layout pass (a WRAP_CONTENT width would).
    FrameLayout.LayoutParams bp =
        new FrameLayout.LayoutParams((int) (64 * d), bubbleHeightPx, Gravity.TOP | Gravity.END);
    bp.setMarginEnd((int) (22 * d));
    addView(bubble, bp);

    fadeOut =
        new Runnable() {
          @Override
          public void run() {
            thumb.animate().alpha(IDLE_ALPHA).setDuration(FADE_MS);
            bubble.animate().alpha(0f).setDuration(FADE_MS);
          }
        };

    editor.setOnScrollChangeListener(
        new View.OnScrollChangeListener() {
          @Override
          public void onScrollChange(
              View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
            onScrolled();
          }
        });
    editor.addOnLayoutChangeListener(
        new View.OnLayoutChangeListener() {
          @Override
          public void onLayoutChange(
              View v,
              int left,
              int top,
              int right,
              int bottom,
              int oldLeft,
              int oldTop,
              int oldRight,
              int oldBottom) {
            if ((bottom - top) != (oldBottom - oldTop) || (right - left) != (oldRight - oldLeft)) {
              updateThumb();
            }
          }
        });
  }

  /** The wrapped editor, for callers that need to tune it further. */
  public MEditor getEditor() {
    return editor;
  }

  /** Overrides the fixed height of the viewer in pixels. */
  public void setFixedHeight(int heightPx) {
    if (heightPx > 0) {
      fixedHeightPx = heightPx;
      requestLayout();
    }
  }

  @Override
  protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
    // A dialog gives its custom view no usable height, so the height is imposed here. It never
    // exceeds what the parent offers.
    int h = fixedHeightPx;
    if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
      h = Math.min(h, MeasureSpec.getSize(heightMeasureSpec));
    }
    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
  }

  @Override
  protected void onDetachedFromWindow() {
    handler.removeCallbacks(fadeOut);
    super.onDetachedFromWindow();
  }

  /** The text moved: update the handle, light it up and schedule the fade-out. */
  private void onScrolled() {
    updateThumb();
    if (thumb.getVisibility() != View.VISIBLE) {
      return;
    }
    thumb.animate().cancel();
    bubble.animate().cancel();
    thumb.setAlpha(ACTIVE_ALPHA);
    bubble.setVisibility(View.VISIBLE);
    bubble.setAlpha(1f);
    handler.removeCallbacks(fadeOut);
    handler.postDelayed(fadeOut, HIDE_DELAY_MS);
  }

  /**
   * Places the handle and the bubble. The handle is centered on the position that the fast-scroll
   * strip maps the finger to (touch Y divided by view height), so under a dragging finger it stays
   * where the finger is; near the two ends it is held inside the view.
   */
  private void updateThumb() {
    Layout layout = editor.getLayout();
    int viewHeight = editor.getHeight();
    if (layout == null || viewHeight <= 0) {
      return;
    }
    int content = layout.getHeight() + editor.getPaddingTop() + editor.getPaddingBottom();
    int maxScroll = content - viewHeight;
    if (maxScroll <= 0) {
      // Everything fits: nothing to scroll, so no handle.
      thumb.setVisibility(View.INVISIBLE);
      bubble.setVisibility(View.INVISIBLE);
      return;
    }
    if (thumb.getVisibility() != View.VISIBLE) {
      thumb.setVisibility(View.VISIBLE);
    }
    float ratio = editor.getScrollY() / (float) maxScroll;
    if (ratio < 0f) {
      ratio = 0f;
    }
    if (ratio > 1f) {
      ratio = 1f;
    }
    float top = ratio * viewHeight - thumbHeightPx / 2f;
    top = Math.max(0f, Math.min(top, viewHeight - thumbHeightPx));
    thumb.setTranslationY(top);

    float bubbleTop = top + thumbHeightPx / 2f - bubbleHeightPx / 2f;
    bubbleTop = Math.max(0f, Math.min(bubbleTop, viewHeight - bubbleHeightPx));
    bubble.setTranslationY(bubbleTop);

    int percent = Math.round(ratio * 100f);
    if (percent != shownPercent) {
      shownPercent = percent;
      bubble.setText(percent + "%");
    }
  }
}
