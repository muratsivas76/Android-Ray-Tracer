package net.murat.uikit;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * MFilePicker is a lightweight, customizable file picker for Android (API 29+). It features
 * multi-selection support, fluent MIME type filtering, and direct lifecycle bridging.
 *
 * @author Murat
 */
public class MFilePicker {

  public static final int MERGE_REQUEST_CODE = 101;
  public static final int SPLIT_REQUEST_CODE = 102;
  public static final int OPEN_REQUEST_CODE = 103;
  public static final int SAVE_REQUEST_CODE = 104;
  public static final int SAVE_ENC_REQUEST_CODE = 105;
  public static final int OPEN_ENC_REQUEST_CODE = 106;
  public static final int SAVE_SEGMENT_REQUEST_CODE = 107;
  public static final int SEARCH_CONTENT_REQUEST_CODE = 108;
  public static final int COMPRESS_IMAGE_REQUEST_CODE = 109;

  // MFilePicker.java sınıfının içine sabit olarak:
  public static final String[] IMAGE_MIME_TYPES = {"image/jpeg", "image/jpg", "image/png"};

  // Comprehensive MIME type filter mapped 1:1 with mimeExtensions array
  public static final String[] MIME_TYPES = {
    // General text and documentation
    "text/plain",
    "text/markdown",
    "text/plain",
    "text/plain",
    "text/comma-separated-values",
    "text/tab-separated-values",
    // Java, Kotlin, and Android environment
    "text/x-java",
    "text/x-kotlin",
    "text/x-kotlin",
    "text/plain",
    "text/x-manifest",
    "text/plain",
    "text/x-groovy",
    // C, C++, C# and Microsoft eco-system
    "text/x-csrc",
    "text/x-c++src",
    "text/x-chdr",
    "text/x-c++hdr",
    "text/x-csharp",
    "text/x-csharp",
    "text/plain",
    // Web technologies and modern scripts
    "text/html",
    "text/html",
    "text/css",
    "application/javascript",
    "text/javascript",
    "application/typescript",
    "text/javascript",
    "text/javascript",
    "application/json",
    "text/xml",
    "text/plain",
    "application/x-httpd-php",
    "text/plain",
    "text/plain",
    "image/svg+xml",
    "text/css",
    "text/x-sass",
    "text/x-scss",
    // Multi-purpose programming languages
    "text/x-python",
    "text/x-python",
    "text/x-ruby",
    "text/x-go",
    "text/rust",
    "text/x-swift",
    "application/dart",
    "text/x-lua",
    "text/x-rsrc",
    "text/x-perl",
    "text/x-perl",
    "application/x-sh",
    // Configuration, environment, and system scripting
    "text/plain",
    "text/plain",
    "text/plain",
    "text/yaml",
    "text/yaml",
    "text/plain",
    "text/plain",
    "application/x-bat",
    "application/x-bat",
    "application/x-powershell",
    // Database queries and developer utilities
    "text/x-sql",
    "text/plain",
    "text/plain",
    "text/x-diff",
    "text/x-diff"
  };

  private final Activity hostActivity;
  private final List<String> mimeTypes = new ArrayList<String>();
  private boolean multiSelectionEnabled = false;

  // Stores the primary selected Uri and the full list for multi-selection
  private Uri selectedUri = null;

  /** Last file chosen with this picker. Kept only while the app lives; never stored on disk. */
  private Uri lastPickedUri = null;
  private List<Uri> selectedUris = new ArrayList<Uri>();

  // Optional initial directory URI for the file picker dialog.
  private Uri initialDirectoryUri = null;

  /**
   * Constructor that firmly binds the library instance to your active Activity.
   *
   * @param hostActivity Your active Activity context.
   */
  public MFilePicker(Activity hostActivity) {
    if (hostActivity == null) {
      throw new IllegalArgumentException("Host Activity cannot be null");
    }
    this.hostActivity = hostActivity;
    // Default filter allows all file types
    this.mimeTypes.add("*/*");
  }

  /**
   * Sets the initial directory that the system file picker will open in. The provided path is
   * expected to be an absolute filesystem path that lives under the primary external storage (e.g.,
   * /storage/emulated/0/Download/...). The path is translated into a SAF (Storage Access Framework)
   * URI. If translation fails (unsupported device or path), the call is silently ignored and the
   * file picker will open in its default location.
   *
   * @param absolutePath Absolute filesystem path of the desired starting directory.
   * @return This instance for method chaining.
   */
  public MFilePicker setInitialDirectory(String absolutePath) {
    if (absolutePath == null || absolutePath.trim().isEmpty()) {
      return this;
    }

    try {
      String path = absolutePath.trim();

      // Normalize: strip common absolute storage prefixes so we can rebuild
      // the relative path under the primary external storage root.
      String relativePath = path;

      // Typical external paths on modern Android:
      //   /storage/emulated/0/Download/...
      //   /storage/emulated/0/Android/data/<pkg>/files/Download/...
      //   /sdcard/Download/...
      String[] prefixes = {"/storage/emulated/0/", "/sdcard/", "/mnt/sdcard/"};
      for (String prefix : prefixes) {
        if (relativePath.startsWith(prefix)) {
          relativePath = relativePath.substring(prefix.length());
          break;
        }
      }

      // Build the SAF tree URI for the primary volume.
      // Format: content://com.android.externalstorage.documents/tree/primary%3A<relative>
      String treeUriString =
          "content://com.android.externalstorage.documents/tree/primary%3A"
              + Uri.encode(relativePath);

      this.initialDirectoryUri = Uri.parse(treeUriString);

    } catch (Exception e) {
      // Silently ignore translation failures
      this.initialDirectoryUri = null;
    }

    return this;
  }

  /**
   * Overwrites the entire MIME type list with a new array of filters.
   *
   * @param newMimeTypes Array of MIME type strings (e.g., {"image/*", "application/pdf"}).
   * @return This instance for method chaining.
   */
  public MFilePicker setMimeTypes(String[] newMimeTypes) {
    this.mimeTypes.clear();
    if (newMimeTypes != null) {
      for (int i = 0; i < newMimeTypes.length; i++) {
        if (newMimeTypes[i] != null && !newMimeTypes[i].isEmpty()) {
          this.mimeTypes.add(newMimeTypes[i]);
        }
      }
    }
    if (this.mimeTypes.isEmpty()) {
      this.mimeTypes.add("*/*");
    }
    return this;
  }

  /**
   * Appends a single MIME type filter to the existing configuration list. Handles wildcard
   * overrides intelligently without clearing valid states.
   *
   * @param mimeType Single MIME type string (e.g., "text/plain").
   * @return This instance for method chaining.
   */
  public MFilePicker addMimeType(String mimeType) {
    if (mimeType == null || mimeType.isEmpty()) {
      return this;
    }

    // If the general wildcard is explicitly added, it supersedes all specific filters
    if (mimeType.equals("*/*")) {
      this.mimeTypes.clear();
      this.mimeTypes.add("*/*");
      return this;
    }

    // Adding a specific filter removes the general wildcard to avoid bypassing it
    this.mimeTypes.remove("*/*");

    // Avoid duplicate entries
    if (!this.mimeTypes.contains(mimeType)) {
      this.mimeTypes.add(mimeType);
    }

    // Safety fallback: ensure the list is never left empty
    if (this.mimeTypes.isEmpty()) {
      this.mimeTypes.add("*/*");
    }

    return this;
  }

  /**
   * Retrieves the currently configured list of MIME type filters as a standard array.
   *
   * @return Array of MIME type strings.
   */
  public String[] getMimeTypes() {
    return this.mimeTypes.toArray(new String[this.mimeTypes.size()]);
  }

  /**
   * Enables or disables multiple file selection.
   *
   * @param enabled True to allow selecting multiple files, false for single selection.
   * @return This instance for method chaining.
   */
  public MFilePicker setMultiSelectionEnabled(boolean enabled) {
    this.multiSelectionEnabled = enabled;
    return this;
  }

  /**
   * Checks if multiple file selection is currently enabled.
   *
   * @return True if multi-selection is active.
   */
  public boolean isMultiSelectionEnabled() {
    return this.multiSelectionEnabled;
  }

  /**
   * Triggers the system file manager to open/select existing files.
   *
   * @param code Request code to identify the result in onActivityResult.
   */
  public void showOpenDialog(int code) {
    resetSelectionState();
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    // Write access lets the host save the opened file again without asking for a new place.
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);

    if (this.multiSelectionEnabled) {
      intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    }

    applyMimeTypesToIntent(intent);
    applyInitialDirectoryToIntent(intent);
    this.hostActivity.startActivityForResult(intent, code);
  }

  /**
   * Triggers the system file manager to create/save a new file.
   *
   * @param code Request code to identify the result in onActivityResult.
   */
  public void showSaveDialog(int code) {
    resetSelectionState();
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);

    applyMimeTypesToIntent(intent);
    applyInitialDirectoryToIntent(intent);
    this.hostActivity.startActivityForResult(intent, code);
  }

  /**
   * Bridges the host Activity's onActivityResult data into the library state. Handles both single
   * selection (getData) and multi-selection (getClipData).
   *
   * @param requestCode The request code passed to startActivityForResult.
   * @param resultCode The result code returned by the child activity.
   * @param data The Intent carrying the result URI payload.
   * @return True if one or more valid Uris were successfully captured.
   */
  public boolean handleResult(int requestCode, int resultCode, Intent data) {
    if (resultCode != Activity.RESULT_OK || data == null) {
      return false;
    }

    resetSelectionState();

    // Case A: Multiple files selected — walk through the ClipData item list
    if (data.getClipData() != null) {
      ClipData clipData = data.getClipData();
      for (int i = 0; i < clipData.getItemCount(); i++) {
        Uri uri = clipData.getItemAt(i).getUri();
        if (uri != null) {
          this.selectedUris.add(uri);
        }
      }
    }
    // Case B: Single file selected — grab the direct Uri from the intent
    else if (data.getData() != null) {
      this.selectedUris.add(data.getData());
    }

    // Bind the primary Uri to the convenience accessor if anything was captured
    if (!this.selectedUris.isEmpty()) {
      this.selectedUri = this.selectedUris.get(0);
      this.lastPickedUri = this.selectedUri;
      return true;
    }

    return false;
  }

  /**
   * Returns the primary selected Uri (first item in multi-selection).
   *
   * @return The selected content Uri, or null if nothing was selected.
   */
  public Uri getSelectedUri() {
    return this.selectedUri;
  }

  /**
   * Returns all selected Uris during a multi-selection operation.
   *
   * @return List of selected content Uris, or an empty list if nothing was selected.
   */
  public List<Uri> getSelectedUris() {
    return this.selectedUris;
  }

  /**
   * Opens an InputStream for the primary selected file via ContentResolver. This is the correct
   * approach for content:// Uris on API 29+.
   *
   * @return InputStream for the selected file.
   * @throws FileNotFoundException if no file is selected or the Uri cannot be opened.
   */
  public InputStream getSelectedInputStream() throws FileNotFoundException {
    if (this.selectedUri == null) {
      throw new FileNotFoundException("No file has been selected yet.");
    }
    return this.hostActivity.getContentResolver().openInputStream(this.selectedUri);
  }

  /**
   * Opens an InputStream for any given Uri via ContentResolver. Useful for iterating over
   * multi-selection results manually.
   *
   * @param uri The content Uri to open.
   * @return InputStream for the given Uri.
   * @throws FileNotFoundException if the Uri cannot be opened.
   */
  public InputStream getInputStreamForUri(Uri uri) throws FileNotFoundException {
    if (uri == null) {
      throw new FileNotFoundException("Provided Uri is null.");
    }
    return this.hostActivity.getContentResolver().openInputStream(uri);
  }

  /** Clears all previously captured selection state before a new dialog is launched. */
  private void resetSelectionState() {
    this.selectedUri = null;
    this.selectedUris.clear();
  }

  /**
   * Applies the configured MIME type filters to the given Intent. Uses EXTRA_MIME_TYPES for
   * multiple filters, setType for a single one.
   */
  private void applyMimeTypesToIntent(Intent intent) {
    if (this.mimeTypes.size() == 1) {
      intent.setType(this.mimeTypes.get(0));
    } else {
      // Umbrella type required when passing EXTRA_MIME_TYPES
      intent.setType("*/*");
      intent.putExtra(
          Intent.EXTRA_MIME_TYPES, this.mimeTypes.toArray(new String[this.mimeTypes.size()]));
    }
  }

  /**
   * Attaches the optional initial directory URI to the given Intent. Uses
   * DocumentsContract.EXTRA_INITIAL_URI. If the initial URI was not configured or translation
   * failed, this method does nothing.
   *
   * <p>The system file picker may ignore this hint depending on device vendor, Android version, or
   * the active documents provider. That is acceptable — we treat this as a best-effort feature and
   * never surface errors to the user.
   */
  private void applyInitialDirectoryToIntent(Intent intent) {
    // The folder of the last chosen file wins over the configured start folder.
    Uri start = folderOf(this.lastPickedUri);
    if (start == null) {
      start = this.initialDirectoryUri;
    }
    if (start == null) {
      return;
    }
    try {
      intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, start);
    } catch (Exception ignored) {
      // Silently ignore: the device does not support EXTRA_INITIAL_URI.
    }
  }

  /**
   * Builds the document Uri of the folder that holds the given file. Only the external storage
   * provider is understood; for every other provider (or on any problem) null is returned and the
   * configured start folder is used instead.
   */
  private static Uri folderOf(Uri file) {
    if (file == null) {
      return null;
    }
    try {
      if (!"com.android.externalstorage.documents".equals(file.getAuthority())) {
        return null;
      }
      String docId = DocumentsContract.getDocumentId(file);
      int slash = docId.lastIndexOf('/');
      if (slash <= 0) {
        return null;
      }
      String parentId = docId.substring(0, slash);
      return DocumentsContract.buildDocumentUri(file.getAuthority(), parentId);
    } catch (Exception e) {
      return null;
    }
  }
}
