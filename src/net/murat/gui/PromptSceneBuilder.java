package net.murat.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a short English or Turkish sentence into an elenaRT scene text. There is no AI and no
 * network: a word table (PromptLexicon, read from info/prompt_lexicon.txt and info/prompt_user.txt)
 * maps words to shapes, materials, colors, sizes, relations and environments, and a layout step
 * places the objects. The result is plain scene text for SceneParser.
 */
public class PromptSceneBuilder {

  /** Supplies the template bodies. The real version delegates to Utilities. */
  public interface TemplateSource {
    String shape(String type);

    String material(String type);
  }

  private static final int MAX_TOKENS = 200;
  private static final int MAX_OBJECTS = 24;
  private static final int MAX_COUNT = 12;

  /** Longest file name base, so that base + ".txt" never exceeds 32 characters. */
  private static final int MAX_NAME_BASE = 28;

  private static final Pattern COLOR_KEY =
      Pattern.compile("(?m)^\\s*(\\w*[Cc]olor\\w*|albedo)\\s*=\\s*0[xX][0-9A-Fa-f]+\\s*;");

  // ---------------------------------------------------------------------
  // Parsed objects
  // ---------------------------------------------------------------------
  private static class Obj {
    PromptLexicon.Entry shape;
    PromptLexicon.Entry mat;
    List<Integer> colors = new ArrayList<Integer>();
    double colorScale = 1.0;
    double size = 1.0;

    /** Relation of this object to the NEXT object named in the prompt: on, behind or front. */
    String rel;

    /** The object that rel refers to. */
    Obj target;

    boolean placed;
    double x;
    double z;

    /** Text and image for text materials; null means "keep the template value". */
    String text;

    String image;

    /** Offset in world units given by SHIFT words ("near" = toward the camera = +z). */
    double shiftX;
    double shiftY;
    double shiftZ;

    /** World y of the bottom of the object. */
    double bottom;

    double hw() {
      return shape.optDouble("hw", 1.0) * size;
    }

    double height() {
      return shape.optDouble("h", 2.0) * size;
    }

    boolean originAtBase() {
      return "base".equalsIgnoreCase(shape.opt("origin", "center"));
    }

    /** Distance from the shape origin down to its bottom. */
    double originToBottom() {
      String below = shape.opt("below", "");
      if (below.length() > 0) {
        try {
          return Double.parseDouble(below) * size;
        } catch (NumberFormatException e) {
          // fall through to origin=
        }
      }
      return originAtBase() ? 0.0 : height() / 2.0;
    }

    /** World y for the translate() of this shape. */
    double originY() {
      return bottom + originToBottom();
    }
  }

  private final TemplateSource templates;
  private final PromptLexicon lex;

  public PromptSceneBuilder(TemplateSource templates, PromptLexicon lexicon) {
    this.templates = templates;
    this.lex = lexicon;
  }

  /** Returns true when the editor text is a prompt: it starts with "prompt:" in any letter case. */
  public static boolean isPrompt(String text) {
    if (text == null) return false;
    String t = text.trim().toLowerCase(Locale.ROOT);
    return t.startsWith("prompt:");
  }

  /**
   * Returns the sentence after the "prompt:" prefix. The prompt may continue on the next lines, but
   * it ends at the first empty line, at a comment line (#), at "-END-" or at a line with a brace,
   * so a scene that already stands below the prompt is never taken as part of it. The caller then
   * writes a completely new scene over the whole editor text.
   */
  public static String promptBody(String text) {
    String t = text.trim();
    int c = t.indexOf(':');
    String rest = (c < 0) ? t : t.substring(c + 1);
    String[] lines = rest.split("\\r?\\n");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();
      if (i > 0) {
        if (line.length() == 0 || line.startsWith("#") || line.equals("-END-")
            || line.indexOf('{') >= 0 || line.indexOf('}') >= 0) {
          break;
        }
        sb.append(' ');
      }
      sb.append(line);
    }
    return sb.toString().trim();
  }

  /**
   * Suggests a scene file name from the prompt: ASCII letters and digits only, words joined with
   * underscores, at most 5 words and 32 characters including ".txt", e.g.
   * "gold_sphere_wooden_floor.txt".
   */
  String sceneFileName(String prompt) {
    String[] words = PromptLexicon.key(prompt).split(" ");
    StringBuilder sb = new StringBuilder();
    int used = 0;
    for (int i = 0; i < words.length && used < 5; i++) {
      String w = words[i];
      if (w.length() == 0) continue;
      PromptLexicon.Entry e = lex.exact(w);
      if (e != null && e.kind.equals("STOP")) continue;
      if (sb.length() + w.length() + 1 > MAX_NAME_BASE) {
        if (sb.length() == 0) sb.append(w.substring(0, MAX_NAME_BASE)); // one very long word
        break;
      }
      if (sb.length() > 0) sb.append('_');
      sb.append(w);
      used++;
    }
    if (sb.length() == 0) sb.append("prompt_scene");
    return sb.append(".txt").toString();
  }

  /**
   * Builds the full scene text for a prompt. The prompt itself is kept at the top of the scene as
   * "# prompt:" comment lines, which SceneParser ignores. Unknown words and lexicon warnings are
   * listed in comment lines too, so the user sees what to add to info/prompt_user.txt.
   *
   * @return the scene text, or null when no word of the prompt was recognized
   */
  public String build(String prompt) {
    // Text in quotes is taken out first and kept as typed (case, Turkish letters, symbols).
    List<String> quoted = new ArrayList<String>();
    Matcher qm = Pattern.compile("[\"\u201C\u201D]([^\"\u201C\u201D]*)[\"\u201C\u201D]").matcher(prompt);
    StringBuffer qb = new StringBuffer();
    while (qm.find()) {
      quoted.add(qm.group(1));
      qm.appendReplacement(qb, Matcher.quoteReplacement(" qqtext" + (quoted.size() - 1) + "qq "));
    }
    qm.appendTail(qb);
    String[] tokens = PromptLexicon.key(qb.toString()).split(" ");
    int tokenCount = Math.min(tokens.length, MAX_TOKENS);

    List<Obj> objs = new ArrayList<Obj>();
    PromptLexicon.Entry floorMat = null;
    List<Integer> floorColors = new ArrayList<Integer>();
    double floorScale = 1.0;
    PromptLexicon.Entry env = null;
    List<String> unknown = new ArrayList<String>();
    int known = 0;

    PromptLexicon.Entry pMat = null;
    List<Integer> pColors = new ArrayList<Integer>();
    double pScale = 1.0;
    double pSize = 1.0;
    int pCount = 1;
    String pRel = null;
    String pPostRel = null;
    double[] pShift = new double[3];
    String pText = null;
    String pImage = null;
    String floorText = null;
    String floorImage = null;
    String lastKind = "";
    List<Obj> lastGroup = new ArrayList<Obj>();
    boolean afterFloor = false;
    gap = DEFAULT_GAP;

    int i = 0;
    while (i < tokenCount) {
      if (tokens[i].length() == 0) {
        i++;
        continue;
      }
      if (tokens[i].matches("qqtext[0-9]+qq")) {
        // "text in quotes": belongs to the shape or floor just named, else to the next shape.
        String q = quoted.get(Integer.parseInt(tokens[i].substring(6, tokens[i].length() - 2)));
        known++;
        if (lastKind.equals("SHAPE") && !lastGroup.isEmpty()) {
          for (int g = 0; g < lastGroup.size(); g++) lastGroup.get(g).text = q;
        } else if (lastKind.equals("FLOOR")) {
          floorText = q;
        } else {
          pText = q;
        }
        i++;
        continue;
      }
      // Longest phrase first (up to MAX_PHRASE_WORDS words), then a single word.
      PromptLexicon.Entry hit = null;
      int used = 1;
      for (int n = Math.min(PromptLexicon.MAX_PHRASE_WORDS, tokenCount - i); n >= 2; n--) {
        StringBuilder sb = new StringBuilder(tokens[i]);
        for (int k = 1; k < n; k++) sb.append(' ').append(tokens[i + k]);
        PromptLexicon.Entry e = lex.exact(sb.toString());
        if (e != null) {
          hit = e;
          used = n;
          break;
        }
      }
      if (hit == null) {
        String tok = tokens[i];
        if (tok.matches("[0-9]{1,3}")) {
          int num = Integer.parseInt(tok);
          if (num >= 1 && num <= MAX_COUNT) pCount = num;
          known++;
          i++;
          continue;
        }
        hit = lex.word(tok);
      }
      i += used;

      if (hit == null) {
        unknown.add(tokens[i - 1]);
        continue;
      }
      String kind = hit.kind;
      if (!kind.equals("STOP")) known++;

      if (kind.equals("IMAGE")) {
        String img = hit.primary.equalsIgnoreCase("none") ? "" : hit.primary;
        if (lastKind.equals("SHAPE") && !lastGroup.isEmpty()) {
          for (int g = 0; g < lastGroup.size(); g++) lastGroup.get(g).image = img;
        } else if (lastKind.equals("FLOOR")) {
          floorImage = img;
        } else {
          pImage = img;
        }
        continue;
      }
      if (!kind.equals("STOP")) lastKind = kind;

      if (kind.equals("MAT")) {
        pMat = hit;
      } else if (kind.equals("COLOR")) {
        pColors.add(Integer.valueOf(PromptLexicon.parseColor(hit.primary)));
      } else if (kind.equals("MOD")) {
        pScale *= hit.optDouble("scale", Double.parseDouble(hit.primary));
      } else if (kind.equals("SIZE")) {
        pSize *= Double.parseDouble(hit.primary);
      } else if (kind.equals("NUM")) {
        pCount = Math.max(1, Math.min(MAX_COUNT, (int) Double.parseDouble(hit.primary)));
      } else if (kind.equals("SHIFT")) {
        String[] xyz = hit.primary.trim().split("\\s+");
        for (int k = 0; k < 3; k++) pShift[k] += Double.parseDouble(xyz[k]);
      } else if (kind.equals("GAP")) {
        gap = Double.parseDouble(hit.primary);
      } else if (kind.equals("REL")) {
        pRel = hit.primary;
      } else if (kind.equals("RELP")) {
        // Two Turkish patterns:
        //   "B'nin üstünde A"   : a shape follows the relation word, so that NEXT shape A relates
        //                         to the last object B ("kırmızı kürenin üstünde küçük koni").
        //   "A, B'nin üstünde," : nothing but filler follows, and B has a genitive ending, so the
        //                         second last object A relates to the last object B.
        String prev = (i - used - 1 >= 0) ? tokens[i - used - 1] : "";
        boolean genitive = isGenitive(prev);
        if (!afterFloor && !"beside".equals(hit.primary)) {
          if (!objs.isEmpty() && shapeFollows(tokens, i, tokenCount)) {
            pPostRel = hit.primary;
          } else if (genitive && objs.size() >= 2) {
            Obj b = objs.get(objs.size() - 1);
            Obj a = objs.get(objs.size() - 2);
            if (a.rel == null) {
              a.rel = hit.primary;
              a.target = b;
            }
          }
        }
        afterFloor = false;
      } else if (kind.equals("ENV")) {
        env = hit;
      } else if (kind.equals("FLOOR")) {
        floorMat = pMat;
        floorColors = pColors;
        floorScale = pScale;
        if (pText != null) floorText = pText;
        if (pImage != null) floorImage = pImage;
        pText = null;
        pImage = null;
        pMat = null;
        pColors = new ArrayList<Integer>();
        pScale = 1.0;
        pSize = 1.0;
        pCount = 1;
        pShift = new double[3];
        pRel = null; // "on the floor" needs no relation
        afterFloor = true;
      } else if (kind.equals("SHAPE")) {
        afterFloor = false;
        Obj before = objs.isEmpty() ? null : objs.get(objs.size() - 1);
        lastGroup = new ArrayList<Obj>();
        for (int n = 0; n < pCount && objs.size() < MAX_OBJECTS; n++) {
          Obj o = new Obj();
          o.shape = hit;
          o.mat = pMat;
          o.colors = pColors;
          o.colorScale = pScale;
          o.size = pSize;
          o.text = pText;
          o.image = pImage;
          lastGroup.add(o);
          o.shiftX = pShift[0];
          o.shiftY = pShift[1];
          o.shiftZ = pShift[2];
          if (n == 0 && before != null && pPostRel != null) {
            // "B üstünde A": this new object relates to the object named before the relation word.
            o.rel = pPostRel;
            o.target = before;
          }
          if (n == 0 && before != null && pRel != null && !"beside".equals(pRel)) {
            // "A on B": the earlier object A rests on, or stands behind, the later object B.
            before.rel = pRel;
            before.target = o;
          }
          objs.add(o);
        }
        pMat = null;
        pColors = new ArrayList<Integer>();
        pScale = 1.0;
        pSize = 1.0;
        pCount = 1;
        pRel = null;
        pPostRel = null;
        pText = null;
        pImage = null;
        pShift = new double[3];
      }
    }

    if (known == 0) return null;
    if (objs.isEmpty()) return null;

    layout(objs);

    StringBuilder head = new StringBuilder();
    String[] plines = prompt.trim().split("\\r?\\n");
    for (int p = 0; p < plines.length; p++) {
      head.append("# prompt: ").append(plines[p].trim()).append('\n');
    }
    head.append("# =============\n");
    head.append("# ").append(sceneFileName(prompt)).append('\n');
    head.append("# =============\n");
    if (!unknown.isEmpty()) {
      head.append("# unknown words (add them to info/prompt_user.txt): ");
      for (int u = 0; u < unknown.size() && u < 12; u++) {
        if (u > 0) head.append(", ");
        head.append(unknown.get(u));
      }
      head.append('\n');
    }
    List<String> warns = lex.getWarnings();
    for (int w = 0; w < warns.size() && w < 5; w++) {
      head.append("# lexicon warning: ").append(warns.get(w)).append('\n');
    }
    head.append('\n');
    return head.toString() + assemble(objs, floorMat, floorColors, floorScale, floorText, floorImage, env);
  }

  // ---------------------------------------------------------------------
  // Layout: everything stands on the floor at y = 0
  // ---------------------------------------------------------------------
  /**
   * Looks ahead from token index start: true if a shape word comes next, possibly after colors,
   * sizes, counts, materials, shifts and filler words.
   */
  private boolean shapeFollows(String[] tokens, int start, int count) {
    for (int j = start; j < count; j++) {
      String tok = tokens[j];
      if (tok.length() == 0) continue;
      if (tok.matches("[0-9]{1,3}")) continue;
      if (j + 1 < count) {
        PromptLexicon.Entry ph = lex.exact(tok + " " + tokens[j + 1]);
        if (ph != null) {
          if (ph.kind.equals("SHAPE")) return true;
          j++;
          if (ph.kind.equals("MAT") || ph.kind.equals("COLOR") || ph.kind.equals("MOD")
              || ph.kind.equals("SIZE") || ph.kind.equals("NUM") || ph.kind.equals("SHIFT")
              || ph.kind.equals("STOP")) continue;
          return false;
        }
      }
      PromptLexicon.Entry e = lex.word(tok);
      if (e == null) return false;
      if (e.kind.equals("SHAPE")) return true;
      if (e.kind.equals("MAT") || e.kind.equals("COLOR") || e.kind.equals("MOD")
          || e.kind.equals("SIZE") || e.kind.equals("NUM") || e.kind.equals("SHIFT")
          || e.kind.equals("STOP")) continue;
      return false;
    }
    return false;
  }

  /** True if a (folded) Turkish token looks like a genitive form such as "kürenin". */
  private boolean isGenitive(String tok) {
    if (tok.length() < 4) return false;
    if (tok.endsWith("nin") || tok.endsWith("nun")) return true;
    if (tok.endsWith("in") || tok.endsWith("un")) {
      PromptLexicon.Entry e = lex.word(tok);
      return e != null && e.kind.equals("SHAPE");
    }
    return false;
  }

  /** Space between neighbouring objects; GAP words change it for the whole prompt. */
  private double gap = DEFAULT_GAP;

  private static final double DEFAULT_GAP = 0.5;

  /** Moves a just-placed object by its SHIFT offset (objects related to it follow it). */
  private static void applyShift(Obj o) {
    o.x += o.shiftX;
    o.z += o.shiftZ;
    o.bottom += o.shiftY;
  }

  private void layout(List<Obj> objs) {
    // 1) Objects without a relation share one row on the floor.
    double cursor = 0.0;
    boolean first = true;
    for (int i = 0; i < objs.size(); i++) {
      Obj o = objs.get(i);
      if (o.rel != null) continue;
      if (!first) cursor += gap + o.hw();
      o.x = cursor;
      o.z = 0.0;
      o.bottom = 0.0;
      o.placed = true;
      applyShift(o);
      cursor += o.hw();
      first = false;
    }
    // 2) Related objects are placed once their target stands; repeat for chains (A on B on C).
    boolean progress = true;
    while (progress) {
      progress = false;
      for (int i = 0; i < objs.size(); i++) {
        Obj o = objs.get(i);
        if (o.placed || o.target == null || !o.target.placed) continue;
        Obj t = o.target;
        if ("on".equals(o.rel)) {
          o.x = t.x;
          o.z = t.z;
          o.bottom = t.bottom + t.height();
        } else if ("behind".equals(o.rel)) {
          o.x = t.x;
          o.z = t.z - t.hw() - o.hw() - gap;
          o.bottom = 0.0;
        } else if ("left".equals(o.rel)) {
          o.x = t.x - t.hw() - o.hw() - gap;
          o.z = t.z;
          o.bottom = 0.0;
        } else if ("right".equals(o.rel)) {
          o.x = t.x + t.hw() + o.hw() + gap;
          o.z = t.z;
          o.bottom = 0.0;
        } else {
          o.x = t.x;
          o.z = t.z + t.hw() + o.hw() + gap;
          o.bottom = 0.0;
        }
        o.placed = true;
        applyShift(o);
        progress = true;
      }
    }
    // 3) A relation cycle ("A on B on A") leaves objects unplaced: put them in the row.
    for (int i = 0; i < objs.size(); i++) {
      Obj o = objs.get(i);
      if (o.placed) continue;
      cursor += gap + o.hw();
      o.x = cursor;
      o.z = 0.0;
      o.bottom = 0.0;
      o.placed = true;
      applyShift(o);
      cursor += o.hw();
    }
  }

  // ---------------------------------------------------------------------
  // Scene assembly
  // ---------------------------------------------------------------------
  private String assemble(
      List<Obj> objs,
      PromptLexicon.Entry floorMat,
      List<Integer> floorColors,
      double floorScale,
      String floorText,
      String floorImage,
      PromptLexicon.Entry env) {
    double minX = 1e9;
    double maxX = -1e9;
    double maxY = 0;
    for (int i = 0; i < objs.size(); i++) {
      Obj o = objs.get(i);
      minX = Math.min(minX, o.x - o.hw());
      maxX = Math.max(maxX, o.x + o.hw());
      maxY = Math.max(maxY, o.bottom + o.height());
    }
    double cx = (minX + maxX) / 2.0;
    double halfW = Math.max((maxX - minX) / 2.0, maxY / 2.0) + 1.0;
    double dist = halfW / Math.tan(Math.toRadians(30.0)) + 1.5;

    String bg = (env != null) ? env.opt("bg", "0xFF87CEEB") : "0xFF87CEEB";
    String ambColor = (env != null) ? env.opt("ambColor", "0xFFFFFFFF") : "0xFFFFFFFF";
    double ambI = (env != null) ? env.optDouble("ambI", 0.6) : 0.6;
    String ptColor = (env != null) ? env.opt("ptColor", "0xFFFFFFFF") : "0xFFFFFFFF";
    double ptI = (env != null) ? env.optDouble("ptI", 1.0) : 1.0;

    StringBuilder sb = new StringBuilder();
    sb.append("# Camera Settings\n");
    sb.append("Camera mainCamera {\n");
    sb.append("    position = P(" + f(cx) + ", " + f(maxY * 0.6 + 1.5) + ", " + f(dist) + ");\n");
    sb.append("    lookAt = P(" + f(cx) + ", " + f(maxY * 0.35) + ", 0.000);\n");
    sb.append("    upVector = V(0.00, 1.00, 0.00);\n    fov = 60.00;\n    orthographic = false;\n");
    sb.append("    maxRecursionDepth = 3;\n    ssGridCount = 1;\n    extraDepth = 0;\n");
    sb.append("    extraSampling = 0;\n    renderThreads = 1;\n");
    sb.append("    firstAnimationPoint = P(0.00, 0.00, 0.00);\n");
    sb.append("    secondAnimationPoint = P(0.00, 0.00, 0.00);\n");
    sb.append("    reflective = true;\n    refractive = true;\n    shadowsEnabled = true;\n");
    sb.append("    selfShadowsEnabled = false;\n    useBackgroundColor = false;\n}\n\n");

    sb.append("# Renderer Settings\n");
    sb.append("Renderer Settings {\n    width = 512;\n    height = 512;\n");
    sb.append("    backgroundColor = " + bg + ";\n}\n\n");

    // Marker lines: the editor inserts new lights, shapes and overlays relative to them.
    sb.append("# Lighting\n");
    sb.append("MuratAmbientLight ambient {\n        name = ambient;\n");
    sb.append("        color = " + ambColor + ";\n        intensity = " + f(ambI) + ";\n");
    sb.append("        firstAnimationIntensity = 0.0;\n        secondAnimationIntensity = 0.0;\n");
    sb.append("        positionDelta = [0.0, 0.0, 0.0];\n        colorDelta = [0, 0, 0, 0];\n    }\n\n");

    sb.append("MuratPointLight point {\n        name = point;\n");
    sb.append("        position = P(" + f(cx + 3) + ", 8.000, 5.000);\n");
    sb.append("        color = " + ptColor + ";\n        intensity = " + f(ptI) + ";\n");
    sb.append("        firstAnimationIntensity = 0.0;\n        secondAnimationIntensity = 0.0;\n");
    sb.append("        positionDelta = [0.0, 0.0, 0.0];\n        colorDelta = [0, 0, 0, 0];\n");
    sb.append("        constantAttenuation = 1.0;\n        linearAttenuation = 0.1;\n");
    sb.append("        quadraticAttenuation = 0.01;\n    }\n\n");

    sb.append("# Geometries/Shapes\n");
    // Floor: a checkerboard unless the prompt names another material.
    String planeBody = templates.shape("Plane");
    planeBody = setKey(planeBody, "name", "plane");
    planeBody = setKey(planeBody, "transform", transform(0, 0, 0));
    sb.append(
        shapeBlock(
            "Plane", "plane", planeBody, floorMat, floorColors, floorScale, "Checkerboard",
            "color1,color2", true, null, floorText, floorImage));

    for (int i = 0; i < objs.size(); i++) {
      Obj o = objs.get(i);
      String type = o.shape.primary;
      String name = type.toLowerCase(Locale.ROOT) + (i + 1);
      String body = templates.shape(type);
      body = setKey(body, "name", name);
      body = setKey(body, "transform", transform(o.x, o.originY(), o.z));
      body = applyShapeSet(body, o);
      sb.append(
          shapeBlock(
              type, name, body, o.mat, o.colors, o.colorScale, "Diffuse", "color", false,
              Integer.valueOf(0xFFCCCCCC), o.text, o.image));
    }
    sb.append("# Overlays\n\n");
    sb.append("-END-\n");
    return sb.toString();
  }

  /** Applies the set=key:expr,key:expr option of a SHAPE entry. */
  private String applyShapeSet(String body, Obj o) {
    // arr.key=n n n ... : a list of numbers (a Revolution profile) scaled by the size word.
    for (java.util.Map.Entry<String, String> e : o.shape.opts.entrySet()) {
      if (!e.getKey().startsWith("arr.")) continue;
      String key = e.getKey().substring(4);
      String[] nums = e.getValue().trim().split("\\s+");
      StringBuilder arr = new StringBuilder("[");
      for (int i = 0; i < nums.length; i++) {
        if (nums[i].length() == 0) continue;
        double v;
        try {
          v = Double.parseDouble(nums[i]) * o.size;
        } catch (NumberFormatException ex) {
          continue;
        }
        if (arr.length() > 1) arr.append(", ");
        arr.append(f(v));
      }
      arr.append(']');
      body = setKey(body, key, arr.toString());
    }
    String set = o.shape.opt("set", "");
    if (set.length() == 0) return body;
    String[] pairs = set.split(",");
    for (int i = 0; i < pairs.length; i++) {
      int c = pairs[i].indexOf(':');
      if (c < 0) continue;
      String key = pairs[i].substring(0, c).trim();
      String expr = pairs[i].substring(c + 1).trim();
      if (expr.equalsIgnoreCase("true") || expr.equalsIgnoreCase("false")) {
        // Boolean keys (for example Revolution "smooth") are written as true or false.
        body = setKey(body, key, expr.toLowerCase(Locale.ROOT));
      } else {
        body = setKey(body, key, f(eval(expr, o)));
      }
    }
    return body;
  }

  /** Evaluates "{hw}*0.5" style expressions: factors joined by '*'. */
  private static double eval(String expr, Obj o) {
    double v = 1.0;
    String[] terms = expr.split("\\*");
    for (int i = 0; i < terms.length; i++) {
      String t = terms[i].trim();
      double x;
      if (t.equals("{s}")) x = o.size;
      else if (t.equals("{hw}")) x = o.hw();
      else if (t.equals("{w}")) x = 2.0 * o.hw();
      else if (t.equals("{h}")) x = o.height();
      else {
        try {
          x = Double.parseDouble(t);
        } catch (NumberFormatException e) {
          x = 1.0;
        }
      }
      v *= x;
    }
    return v;
  }

  /**
   * One shape block with its material, built from the templates.
   *
   * <p>Color words before a material are applied like this: with color=a,b (same color for every
   * key) the last color word goes into all keys; with colors=a,b (one color per key) the colors
   * fill the keys from the right, so "black red checkerboard" gives color1 = black and color2 =
   * red, while "red checkerboard" changes color2 only. With palette=a,b,c the colors fill the keys
   * from the left: one color changes the first key, two colors the first two keys, and so on.
   */
  private String shapeBlock(
      String type,
      String name,
      String body,
      PromptLexicon.Entry mat,
      List<Integer> colors,
      double colorScale,
      String defaultType,
      String defaultKeys,
      boolean defaultSequential,
      Integer defaultColor,
      String text,
      String image) {
    String mType = defaultType;
    String keyList = defaultKeys;
    boolean sequential = defaultSequential;
    boolean explicitKeys = true;
    boolean leftAligned = false;
    Integer preset = defaultColor;
    String set = "";
    if (mat != null) {
      mType = mat.primary;
      preset = null;
      String pal = mat.opt("palette", "");
      String seq = mat.opt("colors", "");
      String same = mat.opt("color", "");
      if (pal.length() > 0) {
        keyList = pal;
        sequential = true;
        leftAligned = true;
      } else if (seq.length() > 0) {
        keyList = seq;
        sequential = true;
      } else if (same.length() > 0) {
        keyList = same;
        sequential = false;
      } else {
        keyList = null; // find a color key in the template
        sequential = false;
        explicitKeys = false;
      }
      String v = mat.opt("value", "");
      if (v.length() > 0) preset = Integer.valueOf(PromptLexicon.parseColor(v));
      set = mat.opt("set", "");
    }

    String mBody = templates.material(mType);
    if (mBody == null) mBody = "";

    List<Integer> use = new ArrayList<Integer>();
    if (colors != null && !colors.isEmpty()) {
      use.addAll(colors);
    } else if (preset != null) {
      use.add(preset);
    }
    if (!use.isEmpty()) {
      String[] keys;
      if (keyList == null) {
        keys = new String[] {findColorKey(mBody)};
      } else {
        keys = keyList.split(",");
      }
      if (sequential) {
        // colors= fills the keys from the right, palette= from the left.
        int n = use.size();
        int k = keys.length;
        for (int j = 0; j < Math.min(n, k); j++) {
          int ci = leftAligned ? j : n - 1 - j;
          int ki = leftAligned ? j : k - 1 - j;
          String key = keys[ki].trim();
          if (key.length() > 0) {
            int argb = scaleColor(use.get(ci).intValue(), colorScale);
            mBody = setKeyIfPresent(mBody, key, hex(argb), explicitKeys);
          }
        }
      } else {
        int argb = scaleColor(use.get(use.size() - 1).intValue(), colorScale);
        for (int j = 0; j < keys.length; j++) {
          String key = keys[j].trim();
          if (key.length() > 0) mBody = setKeyIfPresent(mBody, key, hex(argb), explicitKeys);
        }
      }
    }
    if (set.length() > 0) {
      String[] pairs = set.split(",");
      for (int i = 0; i < pairs.length; i++) {
        int c = pairs[i].indexOf(':');
        if (c < 0) continue;
        mBody = setKey(mBody, pairs[i].substring(0, c).trim(), pairs[i].substring(c + 1).trim());
      }
    }

    mBody = applyOverlay(mBody, text, image);

    StringBuilder sb = new StringBuilder();
    sb.append(type).append(' ').append(name).append(" {\n");
    sb.append(indent(body, "    ")).append("\n\n");
    sb.append("    material = ").append(mType).append(' ').append(name).append("_mat {\n");
    sb.append(indent(mBody, "        ")).append("\n    };\n}\n\n");
    return sb.toString();
  }

  /** Name of the first color-like key of a material template, or "" when there is none. */
  private static String findColorKey(String mBody) {
    Matcher m = COLOR_KEY.matcher(mBody);
    while (m.find()) {
      String k = m.group(1);
      String lk = k.toLowerCase(Locale.ROOT);
      if (lk.contains("specular") || lk.contains("emission") || lk.contains("shadow")) continue;
      return k;
    }
    return "";
  }

  private static int scaleColor(int argb, double scale) {
    if (scale == 1.0) return argb;
    int a = (argb >>> 24) & 0xFF;
    int r = clamp(((argb >> 16) & 0xFF) * scale);
    int g = clamp(((argb >> 8) & 0xFF) * scale);
    int b = clamp((argb & 0xFF) * scale);
    return (a << 24) | (r << 16) | (g << 8) | b;
  }

  private static int clamp(double v) {
    return (int) Math.max(0, Math.min(255, Math.round(v)));
  }

  private static String hex(int argb) {
    return "0x" + String.format(Locale.ROOT, "%08X", argb);
  }

  private static String transform(double x, double y, double z) {
    return "translate(" + f(x) + ", " + f(y) + ", " + f(z) + ") * rotate(0, 0, 0) * scale(1, 1, 1)";
  }

  /**
   * Writes quoted prompt text and an image into a material that has such keys. The text goes to the
   * first of text, overlayText, word; the image goes to imagePath (an emoji code such as
   * [u+1f42a], an image path, or empty for no image). Materials without those keys are left alone.
   */
  private static String applyOverlay(String mBody, String text, String image) {
    if (text != null) {
      String[] keys = {"text", "overlayText", "word"};
      for (int i = 0; i < keys.length; i++) {
        if (hasKey(mBody, keys[i])) {
          mBody = setStringKey(mBody, keys[i], text);
          break;
        }
      }
    }
    if (image != null && hasKey(mBody, "imagePath")) {
      mBody = setStringKey(mBody, "imagePath", image);
    }
    return mBody;
  }

  private static boolean hasKey(String body, String key) {
    return Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=").matcher(body).find();
  }

  /** Like setKey for a text value: keeps the quotes if the template value had them. */
  private static String setStringKey(String body, String key, String value) {
    String clean = value.replace(';', ',').replace('{', '(').replace('}', ')').replace('\n', ' ');
    Matcher m =
        Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*([^;\\n]*);").matcher(body);
    boolean quoted = m.find() && m.group(1).trim().startsWith("\"");
    if (quoted) clean = "\"" + clean.replace('"', '\'') + "\"";
    return setKey(body, key, clean);
  }

  /** Replaces "key = old;" with "key = value;". The key is added when missing. */
  static String setKey(String body, String key, String value) {
    Pattern pat = Pattern.compile("(?m)^(\\s*" + Pattern.quote(key) + "\\s*=\\s*)[^;\\n]*;");
    Matcher m = pat.matcher(body);
    if (m.find()) {
      return m.replaceFirst(Matcher.quoteReplacement(m.group(1) + value + ";"));
    }
    return body + "\n" + key + " = " + value + ";";
  }

  /** Like setKey, but a key that is not in the template is added only when explicit is true. */
  private static String setKeyIfPresent(String body, String key, String value, boolean explicit) {
    if (!explicit) {
      Pattern pat = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=");
      if (!pat.matcher(body).find()) return body;
    }
    return setKey(body, key, value);
  }

  private static String indent(String s, String pad) {
    String[] lines = s.split("\n");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < lines.length; i++) {
      if (i > 0) sb.append('\n');
      sb.append(lines[i].length() == 0 ? "" : pad + lines[i].trim());
    }
    return sb.toString();
  }

  private static String f(double v) {
    return String.format(Locale.ROOT, "%.3f", v);
  }
}
