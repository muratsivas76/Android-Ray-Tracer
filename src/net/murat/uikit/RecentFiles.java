package net.murat.uikit;

import java.util.ArrayList;

/**
 * A short list of recently used files, newest first, with no Android classes. A file is kept as
 * the string form of its Uri plus a display name. Nothing is stored on disk: the list lives only
 * as long as the object does.
 */
public final class RecentFiles {

  private final ArrayList<String> uris = new ArrayList<String>();
  private final ArrayList<String> names = new ArrayList<String>();
  private final int max;

  /** Creates a list that keeps at most {@code max} files. */
  public RecentFiles(int max) {
    this.max = Math.max(1, max);
  }

  /** Puts the file on top of the list. A file that is already in the list only moves up. */
  public void add(String uri, String name) {
    if (uri == null || uri.isEmpty()) {
      return;
    }
    int old = uris.indexOf(uri);
    if (old >= 0) {
      uris.remove(old);
      names.remove(old);
    }
    uris.add(0, uri);
    names.add(0, (name == null || name.isEmpty()) ? uri : name);
    while (uris.size() > max) {
      uris.remove(uris.size() - 1);
      names.remove(names.size() - 1);
    }
  }

  public int size() {
    return uris.size();
  }

  public boolean isEmpty() {
    return uris.isEmpty();
  }

  public String getUri(int index) {
    return uris.get(index);
  }

  public String getName(int index) {
    return names.get(index);
  }

  /** Removes the file at the index, for example when it cannot be opened any more. */
  public void remove(int index) {
    if (index >= 0 && index < uris.size()) {
      uris.remove(index);
      names.remove(index);
    }
  }

  /** The display names, newest first. */
  public String[] getNames() {
    return names.toArray(new String[names.size()]);
  }

  @Override
  public String toString() {
    return "RecentFiles" + names;
  }
}
