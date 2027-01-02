package net.murat.gui;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Utility class for generating and managing application directories. Ensures all required folders
 * exist before the application starts writing data.
 */
public class GenerateFolders {

  private static final String TAG = "GenerateFolders";

  /** Private constructor to prevent instantiation. */
  private GenerateFolders() {
    // Utility class, no instances allowed
  }

  /**
   * Creates necessary folders for the application. Uses mkdirs() to ensure parent directories are
   * also created if they don't exist.
   *
   * @param MAINPATH The base path where the folders should be created.
   */
  public static void generateFolders(String MAINPATH) {
    File f = new File(MAINPATH + "/carets");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer/textures");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer/textures/emoji");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer/scenes");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer/images");
    if (!f.exists()) f.mkdirs();

    f = new File(MAINPATH + "/carets/raytracer/info");
    if (!f.exists()) f.mkdirs();

    // New folder for video outputs
    f = new File(MAINPATH + "/carets/raytracer/movies");
    if (!f.exists()) f.mkdirs();

    // New folder for custom fonts (e.g., for WordMaterial)
    f = new File(MAINPATH + "/carets/raytracer/ttf");
    if (!f.exists()) f.mkdirs();
  }

  /**
   * Copies the default asset files to the application's working directory.
   *
   * <p>Rules:
   *
   * <ul>
   *   <li>settings.txt is user specific: it is copied only if it does not exist at the target. An
   *       existing settings.txt is never touched or overwritten.
   *   <li>All other files must stay unchanged: they are copied if missing, skipped if the target is
   *       byte-identical to the asset, and overwritten if the target differs in any way.
   * </ul>
   *
   * @param context The application context used to access the AssetsManager.
   * @param MAINPATH The base application path (e.g., Download/carets/raytracer).
   */
  public static void copyAssetsToDownload(Context context, String MAINPATH) {
    AssetManager assetManager = context.getAssets();

    // --- info/ ---
    // 1. Application settings (user specific: never overwritten if it already exists)
    copySingleAsset(assetManager, "settings.txt", MAINPATH + "/info/settings.txt");
    // 2. Full reference documentation
    copySingleAssetIfChanged(assetManager, "reference.txt", MAINPATH + "/info/reference.txt");
    // 2a. Prompt language, default word table (fixed: refreshed whenever it differs)
    copySingleAssetIfChanged(
        assetManager, "prompt_lexicon.txt", MAINPATH + "/info/prompt_lexicon.txt");
    // 2b. Prompt language, the user's own words (user specific: never overwritten)
    copySingleAsset(assetManager, "prompt_user.txt", MAINPATH + "/info/prompt_user.txt");
    // 3. Arabic Latin chars guide
    copySingleAssetIfChanged(
        assetManager, "ar_lt_charGuide.txt", MAINPATH + "/info/ar_lt_charGuide.txt");
    // 4. Generated Material guide
    copySingleAssetIfChanged(
        assetManager,
        "generated_material_guide.txt",
        MAINPATH + "/info/generated_material_guide.txt");
    // 5. CSG scene guide (Turkish PDF)
    copySingleAssetIfChanged(
        assetManager, "csg_sahne_rehberi.pdf", MAINPATH + "/info/csg_sahne_rehberi.pdf");
    // 6. CSG scene guide (English PDF)
    copySingleAssetIfChanged(
        assetManager, "csg_scene_guide.pdf", MAINPATH + "/info/csg_scene_guide.pdf");

    // --- scenes/ ---
    // 7. Sample scene (sphere + checkerboard floor)
    copySingleAssetIfChanged(assetManager, "sample.txt", MAINPATH + "/scenes/sample.txt");
    // 8. Empty new-scene template used by the "N: New Scene" action
    copySingleAssetIfChanged(assetManager, "aaTemplate.txt", MAINPATH + "/scenes/aaTemplate.txt");
    // 9. Quick-start scene (plane + checkerboard + 2 lights)
    copySingleAssetIfChanged(assetManager, "template.txt", MAINPATH + "/scenes/template.txt");
    // 10.
    copySingleAssetIfChanged(assetManager, "overlays.txt", MAINPATH + "/scenes/overlays.txt");

    // Example prompt for the "Prompt:" language (refreshed whenever it changes)
    copySingleAssetIfChanged(
        assetManager, "promptExample.txt", MAINPATH + "/scenes/promptExample.txt");

    // --- scenes/ (CSG examples) ---
    // 11. Union CSG example
    copySingleAssetIfChanged(
        assetManager, "csgUnionExample.txt", MAINPATH + "/scenes/csgUnionExample.txt");
    // 12. Difference CSG example
    copySingleAssetIfChanged(
        assetManager, "csgDifferenceExample.txt", MAINPATH + "/scenes/csgDifferenceExample.txt");
    // 13. Intersection CSG example
    copySingleAssetIfChanged(
        assetManager,
        "csgIntersectionExample.txt",
        MAINPATH + "/scenes/csgIntersectionExample.txt");

    // 14 - 24.
    copySingleAssetIfChanged(
        assetManager, "complexCSG_01.txt", MAINPATH + "/scenes/complexCSG_01.txt");
    copySingleAssetIfChanged(
        assetManager, "complexCSG_02.txt", MAINPATH + "/scenes/complexCSG_02.txt");
    copySingleAssetIfChanged(
        assetManager, "complexCSG_03.txt", MAINPATH + "/scenes/complexCSG_03.txt");
    copySingleAssetIfChanged(
        assetManager, "complexCSG_04.txt", MAINPATH + "/scenes/complexCSG_04.txt");
    copySingleAssetIfChanged(
        assetManager, "simpleInnerCSG.txt", MAINPATH + "/scenes/simpleInnerCSG.txt");
    copySingleAssetIfChanged(
        assetManager, "simple2InnerCSG.txt", MAINPATH + "/scenes/simple2InnerCSG.txt");  
   copySingleAssetIfChanged(
        assetManager, "revolution_en_guide.txt", MAINPATH + "/info/revolution_en_guide.txt");
   copySingleAssetIfChanged(
        assetManager, "revolution_tr_guide.txt", MAINPATH + "/info/revolution_tr_guide.txt");
  copySingleAssetIfChanged(
        assetManager, "tube_guide.txt", MAINPATH + "/info/tube_guide.txt");
  copySingleAssetIfChanged(
        assetManager, "puredielectric_guide.txt", MAINPATH + "/info/puredielectric_guide.txt");
  copySingleAssetIfChanged(
        assetManager, "gem_quadric_guide.txt", MAINPATH + "/info/gem_quadric_guide.txt");
  }

  /**
   * Copies an asset to the destination only if the destination is missing or its content differs
   * from the asset byte by byte. Identical files are left untouched.
   *
   * <p>Used for files that must stay unchanged. Do not use it for user specific files such as
   * settings.txt; use {@link #copySingleAsset} for those.
   *
   * @param assetManager The AssetManager instance.
   * @param assetName The name of the file inside the assets folder.
   * @param destPath The absolute destination path.
   */
  private static void copySingleAssetIfChanged(
      AssetManager assetManager, String assetName, String destPath) {
    File destFile = new File(destPath);

    // Same content: nothing to do
    if (destFile.exists() && isSameContent(assetManager, assetName, destFile)) {
      Log.d(TAG, "Asset unchanged, skipping: " + destPath);
      return;
    }

    // Different content: remove the old file so copySingleAsset can write the fresh one
    if (destFile.exists()) {
      if (!destFile.delete()) {
        Log.e(TAG, "Could not replace existing file: " + destPath);
        return;
      }
      Log.d(TAG, "Asset differs, replacing: " + destPath);
    }

    // Target is missing now (or was missing from the start): plain copy
    copySingleAsset(assetManager, assetName, destPath);
  }

  /**
   * Compares an asset with a file on disk byte by byte. Stops at the first difference.
   *
   * @param assetManager The AssetManager instance.
   * @param assetName The name of the file inside the assets folder.
   * @param destFile The file on disk to compare with.
   * @return true only if both have exactly the same length and the same content. On any error the
   *     result is false, so the asset gets copied.
   */
  private static boolean isSameContent(AssetManager assetManager, String assetName, File destFile) {
    InputStream a = null;
    InputStream b = null;

    try {
      a = new BufferedInputStream(assetManager.open(assetName));
      b = new BufferedInputStream(new FileInputStream(destFile));

      int x;
      int y;
      do {
        x = a.read();
        y = b.read();
        // Different byte, or one of the files ended earlier than the other
        if (x != y) {
          return false;
        }
      } while (x != -1);

      // Both streams ended together with no difference
      return true;

    } catch (IOException e) {
      Log.e(TAG, "Compare failed for: " + assetName, e);
      return false;
    } finally {
      // Close streams silently
      if (a != null) {
        try {
          a.close();
        } catch (IOException ignored) {
        }
      }
      if (b != null) {
        try {
          b.close();
        } catch (IOException ignored) {
        }
      }
    }
  }

  /**
   * Helper method to copy a single asset file to a specific absolute path.
   *
   * <p>Works with any file type (plain text, PDF, images, etc.) because it copies raw bytes through
   * InputStream/OutputStream rather than treating the content as text.
   *
   * <p>If the destination already exists, nothing is done and the file is never overwritten.
   *
   * @param assetManager The AssetManager instance.
   * @param assetName The name of the file inside the assets folder.
   * @param destPath The absolute destination path.
   */
  private static void copySingleAsset(
      AssetManager assetManager, String assetName, String destPath) {
    File destFile = new File(destPath);

    // Do nothing if the file already exists (Do not overwrite user changes)
    if (destFile.exists()) {
      Log.d(TAG, "Asset already exists, skipping: " + destPath);
      return;
    }

    InputStream in = null;
    OutputStream out = null;

    try {
      in = assetManager.open(assetName);

      // Ensure the parent directory exists just in case
      File parentDir = destFile.getParentFile();
      if (parentDir != null && !parentDir.exists()) {
        parentDir.mkdirs();
      }

      out = new FileOutputStream(destFile);
      byte[] buffer = new byte[4096];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
      }
      out.flush();
      Log.d(TAG, "Asset copied successfully: " + destPath);

    } catch (IOException e) {
      Log.e(TAG, "Failed to copy asset: " + assetName, e);
    } finally {
      // Close streams silently
      if (in != null) {
        try {
          in.close();
        } catch (IOException ignored) {
        }
      }
      if (out != null) {
        try {
          out.close();
        } catch (IOException ignored) {
        }
      }
    }
  }
}
