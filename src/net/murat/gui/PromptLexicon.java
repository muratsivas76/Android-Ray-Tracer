package net.murat.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Word table of the prompt language. It is read from plain text, so words can be added, changed or
 * removed without compiling: info/prompt_lexicon.txt (fixed default) is read first, then
 * info/prompt_user.txt (the user's own lines, which win over the default).
 *
 * <p>Line format: {@code KIND | spec | word, word, ...}. Comment lines start with '#'. A bad line
 * is skipped and reported in {@link #getWarnings()}; it never spoils the other lines.
 */
public class PromptLexicon {

  /** One lexicon entry: what a word means. */
  public static class Entry {
    public final String kind;
    public final String primary;
    public final Map<String, String> opts;

    Entry(String kind, String primary, Map<String, String> opts) {
      this.kind = kind;
      this.primary = primary;
      this.opts = opts;
    }

    public String opt(String key, String def) {
      String v = opts.get(key);
      return (v == null) ? def : v;
    }

    public double optDouble(String key, double def) {
      String v = opts.get(key);
      if (v == null) return def;
      try {
        return Double.parseDouble(v.trim());
      } catch (NumberFormatException e) {
        return def;
      }
    }
  }

  private static final String[] KINDS = {
    "SHAPE", "MAT", "COLOR", "MOD", "SIZE", "NUM", "REL", "RELP", "ENV", "FLOOR", "STOP", "REMOVE",
    "SHIFT", "GAP", "IMAGE"
  };

  /** Largest number of words in one lexicon phrase. */
  public static final int MAX_PHRASE_WORDS = 4;

  private final Map<String, Entry> map = new HashMap<String, Entry>();
  private final List<String> warnings = new ArrayList<String>();

  /** Single-word keys, kept for fuzzy matching. */
  private final List<String> singleKeys = new ArrayList<String>();

  private boolean singleKeysDirty = true;

  /** Lowercases and maps Turkish letters to ASCII so both languages share one table. */
  public static String fold(String s) {
    String t = s.toLowerCase(Locale.ROOT).replace("\u0307", "");
    StringBuilder sb = new StringBuilder(t.length());
    for (int i = 0; i < t.length(); i++) {
      char c = t.charAt(i);
      switch (c) {
        case '\u0131':
          c = 'i';
          break;
        case '\u015f':
          c = 's';
          break;
        case '\u011f':
          c = 'g';
          break;
        case '\u00fc':
          c = 'u';
          break;
        case '\u00f6':
          c = 'o';
          break;
        case '\u00e7':
          c = 'c';
          break;
        default:
          break;
      }
      sb.append(c);
    }
    return sb.toString();
  }

  /** Folds a word or phrase to its lookup key: ASCII letters and digits, single spaces. */
  static String key(String phrase) {
    return fold(phrase).replaceAll("[^a-z0-9 ]", " ").trim().replaceAll("\\s+", " ");
  }

  public List<String> getWarnings() {
    return warnings;
  }

  public int size() {
    return map.size();
  }

  /** Adds the lines of one lexicon text. Later texts override earlier ones. */
  public void load(String text, String sourceName) {
    if (text == null) return;
    String[] lines = text.split("\\r?\\n");
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();
      if (line.length() == 0 || line.startsWith("#")) continue;
      if (line.charAt(0) == '\uFEFF') line = line.substring(1).trim();
      String err = parseLine(line);
      if (err != null) {
        warnings.add(sourceName + " line " + (i + 1) + ": " + err);
      }
    }
  }

  private String parseLine(String line) {
    String[] parts = line.split("\\|", 3);
    if (parts.length < 3) return "expected KIND | spec | words";
    String kind = parts[0].trim().toUpperCase(Locale.ROOT);
    boolean ok = false;
    for (int i = 0; i < KINDS.length; i++) {
      if (KINDS[i].equals(kind)) ok = true;
    }
    if (!ok) return "unknown kind '" + parts[0].trim() + "'";

    String[] words = parts[2].split(",");
    List<String> keys = new ArrayList<String>();
    for (int i = 0; i < words.length; i++) {
      String k = key(words[i]);
      if (k.length() == 0) continue;
      if (k.split(" ").length > MAX_PHRASE_WORDS) return "phrase too long: " + words[i].trim();
      keys.add(k);
    }
    if (keys.isEmpty()) return "no words";

    if (kind.equals("REMOVE")) {
      for (int i = 0; i < keys.size(); i++) {
        map.remove(keys.get(i));
      }
      singleKeysDirty = true;
      return null;
    }

    // Spec: first item without '=' is the primary value; the rest are key=value pairs.
    String primary = "";
    Map<String, String> opts = new LinkedHashMap<String, String>();
    String[] items = parts[1].split(";");
    for (int i = 0; i < items.length; i++) {
      String it = items[i].trim();
      if (it.length() == 0) continue;
      int eq = it.indexOf('=');
      if (eq < 0) {
        if (i == 0) primary = it;
        else return "bad spec item '" + it + "'";
      } else {
        opts.put(it.substring(0, eq).trim(), it.substring(eq + 1).trim());
      }
    }

    String bad = validate(kind, primary, opts);
    if (bad != null) return bad;

    Entry e = new Entry(kind, primary, opts);
    for (int i = 0; i < keys.size(); i++) {
      map.put(keys.get(i), e);
    }
    singleKeysDirty = true;
    return null;
  }

  private static String validate(String kind, String primary, Map<String, String> opts) {
    try {
      if (kind.equals("SHAPE") || kind.equals("MAT")) {
        if (primary.length() == 0) return kind + " needs a template type";
      } else if (kind.equals("COLOR")) {
        parseColor(primary);
      } else if (kind.equals("SIZE") || kind.equals("NUM") || kind.equals("MOD")) {
        Double.parseDouble(primary.length() > 0 ? primary : opts.get("scale"));
      } else if (kind.equals("REL") || kind.equals("RELP")) {
        if (!(primary.equals("on")
            || primary.equals("beside")
            || primary.equals("behind")
            || primary.equals("front")
            || primary.equals("left")
            || primary.equals("right"))) {
          return "relation must be on, beside, behind, front, left or right";
        }
      } else if (kind.equals("SHIFT")) {
        String[] xyz = primary.trim().split("\\s+");
        if (xyz.length != 3) return "SHIFT needs three numbers: x y z";
        for (int k = 0; k < 3; k++) Double.parseDouble(xyz[k]);
      } else if (kind.equals("IMAGE")) {
        if (primary.length() == 0) return "IMAGE needs an image path, an emoji code or none";
      } else if (kind.equals("GAP")) {
        if (Double.parseDouble(primary) < 0.0) return "GAP must not be negative";
      } else if (kind.equals("ENV")) {
        if (primary.length() == 0) return "ENV needs a name";
      }
    } catch (RuntimeException ex) {
      return "bad value '" + primary + "'";
    }
    return null;
  }

  /** Parses 0xAARRGGBB (or 0xRRGGBB) to an int. */
  public static int parseColor(String s) {
    String t = s.trim();
    if (t.startsWith("0x") || t.startsWith("0X")) t = t.substring(2);
    long v = Long.parseLong(t, 16);
    if (t.length() <= 6) v |= 0xFF000000L;
    return (int) v;
  }

  /** Adds a material type name as a word of its own, unless the lexicon already has it. */
  public void addImplicitMaterials(String[] types) {
    if (types == null) return;
    for (int i = 0; i < types.length; i++) {
      String k = key(types[i]);
      if (k.length() == 0 || k.equals("custom") || k.equals("triangle")) continue;
      if (!map.containsKey(k)) {
        map.put(k, new Entry("MAT", types[i], new LinkedHashMap<String, String>()));
        singleKeysDirty = true;
      }
      String k2 = k + "material";
      if (!map.containsKey(k2)) {
        map.put(k2, new Entry("MAT", types[i], new LinkedHashMap<String, String>()));
        singleKeysDirty = true;
      }
    }
  }

  /** Exact lookup of a word or phrase key. */
  public Entry exact(String key) {
    return map.get(key);
  }

  /**
   * Looks up one word: exact, then the longest known prefix (Turkish and English endings: zeminde
   * to zemin, spheres to sphere), then a close spelling (one or two wrong letters).
   */
  public Entry word(String token) {
    Entry e = map.get(token);
    if (e != null) return e;
    for (int k = token.length() - 1; k >= 3; k--) {
      if (token.length() - k > 5) break;
      e = map.get(token.substring(0, k));
      if (e != null) return e;
    }
    return fuzzy(token);
  }

  private Entry fuzzy(String token) {
    int n = token.length();
    if (n < 5) return null;
    int maxDist = (n >= 8) ? 2 : 1;
    if (singleKeysDirty) {
      singleKeys.clear();
      for (String k : map.keySet()) {
        if (k.indexOf(' ') < 0) singleKeys.add(k);
      }
      singleKeysDirty = false;
    }
    String best = null;
    int bestDist = maxDist + 1;
    for (int i = 0; i < singleKeys.size(); i++) {
      String k = singleKeys.get(i);
      if (Math.abs(k.length() - n) > maxDist || k.length() < 4) continue;
      int d = distance(token, k, bestDist - 1);
      if (d < bestDist || (d == bestDist && best != null && k.compareTo(best) < 0)) {
        bestDist = d;
        best = k;
      }
    }
    return (best == null) ? null : map.get(best);
  }

  /** Edit distance with an early exit once it is larger than limit. */
  static int distance(String a, String b, int limit) {
    int n = a.length();
    int m = b.length();
    int[] prev = new int[m + 1];
    int[] cur = new int[m + 1];
    for (int j = 0; j <= m; j++) prev[j] = j;
    for (int i = 1; i <= n; i++) {
      cur[0] = i;
      int rowMin = cur[0];
      for (int j = 1; j <= m; j++) {
        int cost = (a.charAt(i - 1) == b.charAt(j - 1)) ? 0 : 1;
        cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
        if (cur[j] < rowMin) rowMin = cur[j];
      }
      if (rowMin > limit + 1) return limit + 2;
      int[] t = prev;
      prev = cur;
      cur = t;
    }
    return prev[m];
  }
}
