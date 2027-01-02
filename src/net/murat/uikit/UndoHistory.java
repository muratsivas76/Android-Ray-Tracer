package net.murat.uikit;

import java.util.ArrayList;

/**
 * Bounded undo and redo history for whole-text snapshots, with no Android classes.
 *
 * <p>Before the text of an editor is replaced, the caller records the old text with {@link
 * #record(String, int)}. {@link #undo(String, int)} then hands back the last recorded text and
 * keeps the current one for {@link #redo(String, int)}. A new record clears the redo list, like in
 * any editor. The history is bounded twice: by the number of steps and by the total number of
 * characters of all stored snapshots; the oldest snapshots are dropped first.
 */
public final class UndoHistory {

  /** One stored state of the text: the text itself and the caret position. */
  public static final class Snapshot {
    public final String text;
    public final int caret;

    Snapshot(String text, int caret) {
      this.text = text;
      this.caret = caret;
    }
  }

  private final ArrayList<Snapshot> undoList = new ArrayList<Snapshot>();
  private final ArrayList<Snapshot> redoList = new ArrayList<Snapshot>();
  private final int maxSteps;
  private final long maxChars;

  /**
   * Creates a history.
   *
   * @param maxSteps highest number of undo steps (and of redo steps) kept
   * @param maxChars highest total number of characters of all snapshots kept
   */
  public UndoHistory(int maxSteps, long maxChars) {
    this.maxSteps = Math.max(1, maxSteps);
    this.maxChars = Math.max(1L, maxChars);
  }

  /** Stores the text as it is before a change. An identical previous step is not stored twice. */
  public void record(String text, int caret) {
    if (text == null) {
      text = "";
    }
    redoList.clear();
    int n = undoList.size();
    if (n > 0 && undoList.get(n - 1).text.equals(text)) {
      return;
    }
    undoList.add(new Snapshot(text, Math.max(0, caret)));
    trim();
  }

  /**
   * Takes the last recorded text and remembers the current one for redo.
   *
   * @return the text to show now, or null when there is nothing to undo
   */
  public Snapshot undo(String currentText, int currentCaret) {
    int n = undoList.size();
    if (n == 0) {
      return null;
    }
    Snapshot s = undoList.remove(n - 1);
    redoList.add(new Snapshot(currentText == null ? "" : currentText, Math.max(0, currentCaret)));
    trim();
    return s;
  }

  /**
   * Takes the last undone text back and remembers the current one for undo.
   *
   * @return the text to show now, or null when there is nothing to redo
   */
  public Snapshot redo(String currentText, int currentCaret) {
    int n = redoList.size();
    if (n == 0) {
      return null;
    }
    Snapshot s = redoList.remove(n - 1);
    undoList.add(new Snapshot(currentText == null ? "" : currentText, Math.max(0, currentCaret)));
    trim();
    return s;
  }

  public boolean canUndo() {
    return !undoList.isEmpty();
  }

  public boolean canRedo() {
    return !redoList.isEmpty();
  }

  public int undoSize() {
    return undoList.size();
  }

  public int redoSize() {
    return redoList.size();
  }

  /** Forgets everything. */
  public void clear() {
    undoList.clear();
    redoList.clear();
  }

  private void trim() {
    while (undoList.size() > maxSteps) {
      undoList.remove(0);
    }
    while (redoList.size() > maxSteps) {
      redoList.remove(0);
    }
    while (totalChars() > maxChars && (undoList.size() + redoList.size()) > 1) {
      if (!undoList.isEmpty()) {
        undoList.remove(0);
      } else {
        redoList.remove(0);
      }
    }
  }

  private long totalChars() {
    long sum = 0L;
    for (int i = 0; i < undoList.size(); i++) {
      sum += undoList.get(i).text.length();
    }
    for (int i = 0; i < redoList.size(); i++) {
      sum += redoList.get(i).text.length();
    }
    return sum;
  }

  @Override
  public String toString() {
    return "UndoHistory[undo=" + undoList.size() + ", redo=" + redoList.size() + "]";
  }
}
