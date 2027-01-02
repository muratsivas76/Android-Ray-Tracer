# 🎨 Murat Ray Tracer — Android

> *Pure Java, Zero Dependencies, Garbage-Friendly — now on Android, with a prompt language*

## 📖 Overview

**Murat Ray Tracer** is a hobbyist, open-source ray tracer originally written in **pure Java** for desktop. This repository is the **Android port** of the same engine, adapted to run on Android API 29–36 with a minimal framework UI.

The desktop Swing GUI was replaced with a simple two-pane layout: a generated image on top, a scene text editor below. The **scene parser is preserved**, so the full expressive power of the `.txt` scene format is available on the phone — procedural materials, CSG, multiple lights, animation, and all.

New in this version: a small **prompt language**. Type a sentence such as `Prompt: big gold sphere on a black red checkerboard floor, small blue cube, green cone, at sunset` into the editor and the app turns it into a scene file, fully offline, using word tables you can extend yourself. See [Prompt language](#-prompt-language).

The core philosophy is unchanged: **pure Java, no AndroidX, no Gradle wrappers, no lambdas, no external libraries**. Everything is compiled from the command line with `javac`, `d8`, `aapt2`, and `apksigner`.

---

## ✨ Features

- **100% Pure Java core** – The renderer, math, materials, lights, and shapes are the same code as the desktop version. Only AWT/Swing/ImageIO touchpoints were adapted.
- **No AndroidX, no Kotlin** – Framework APIs only (`Activity`, `Bitmap`, `Canvas`, `AssetManager`).
- **Garbage-Friendly Design** – Hot paths are zero-allocation; scratch pools and target-parameter matrix/vector methods are preserved.
- **82 Material Types** – Procedural textures (checkerboard, marble, wood, fractal noise), several glass and dielectric materials, metals, text and image materials, and many regional patterns (Turkish tile, Nordic weave, Ebru marbling, kilim and more).
- **12 Light Types** – Ambient, point, directional, spot, area, sphere, tube, projector, bioluminescent, black hole, fractal, pulsating.
- **19 Shape Types** – Plane, Sphere, Box, Disc, Cone, Cylinder, Torus, TorusKnot, Tube, Revolution (lathe), Gyroid, Gem, Quadric, Letter, EmojiBillboard, Triangle, and 3 CSG combiners (Union, Intersection, Difference).
- **Prompt language** – Describe a scene in English or Turkish and get a scene file. The vocabulary lives in editable text files, so no recompiling is needed to teach it new words.
- **Emoji and image overlays** – Emoji written as `[u+1f42a]` (or a flag such as `[u+1f1f9][u+1f1f7]`) are drawn as images, from PNG files in `textures/emoji/` when present, otherwise from Unicode. Text and image overlays work in several materials.
- **Transparent backgrounds** – Renders with a transparent background are saved as PNG and previewed on a checkerboard; other renders are saved as JPG.
- **Multi-threaded rendering** – A scene can ask for more render threads with `renderThreads` in its Camera block. The upper limit is set in `settings.txt`.
- **Animation** – Scene objects, lights and the camera can carry first and second animation states; the Animation menu renders a frame sequence from them.
- **Powerful Scene Parser** – The full `.txt` scene format works on Android. Load, edit, and re-render directly on the device.
- **Add / Change Material / Delete Object** – Insert shapes, materials, and lights from built-in templates, swap a material for another type, or delete a block by name.
- **Custom Fonts** – Drop a `.ttf` into `ttf/` and use it in text-based materials.
- **Video Export** – Convert a sequence of rendered images into an MP4 (H.264) via `MediaCodec`.
- **CSG Support** – Union, intersection, and difference, including nested CSG (experimental, same as desktop).

---

## 🗣️ Prompt language

The prompt language turns a short description into a normal scene file. It uses no network and no AI model: a small interpreter looks words up in word tables and builds the scene from the app's own shape and material templates.

**How to use it**

1. Type a line that starts with `Prompt:` (any letter case) in the scene editor.
2. Press **Generate**. The editor now holds the generated scene. Your prompt is kept on top as `# prompt:` comment lines, followed by a suggested file name (at most 32 characters).
3. Press **Generate** again to render. You can fine-tune the scene text first, it is an ordinary scene file.

When the editor text does not start with `Prompt:`, the app behaves as before.

**Examples**

```
Prompt: big gold sphere on a black red checkerboard floor, small blue cube, green cone, at sunset
Prompt: altın küre ahşap zeminin üstünde, yanında küçük kırmızı küp, gün batımı
Prompt: iki yakın cini küre, turkuaz çini zemin
Prompt: tea glass on a silver plate, night
Prompt: büyük glasstext küre "ELENA" deve
```

**What it understands**

| Group | Examples |
|-------|----------|
| Shapes | sphere, cube, cone, cylinder, disc, torus (ring), knot, gem, egg, and lathe shapes such as tea glass, vase, goblet, bowl, plate, minaret, bottle, bell |
| Materials | every material type name, plus synonyms: gold, silver, bronze, copper, glass, wood, marble, tile (çini), nazar, ice, water and more |
| Colors and sizes | red, navy, turquoise, dark, light, big, huge, tiny, `very big`, counts such as `three` or `3` |
| Relations | on, beside, behind, in front of, left of, right of (Turkish: üstünde, yanında, arkasında, önünde, solunda, sağında) |
| Placement | near, far, high (move the next shape); `close together`, `touching`, `far apart` (spacing) |
| Environments | day, night, sunset, dawn, studio, space, snowy, desert, underwater, candlelight, neon |
| Text and images | `"quoted text"` goes into the text of a text material; words such as camel, heart, star or a country flag set its image |

English is the main language, Turkish is supported as well. Turkish letters and plain ASCII letters are treated the same, word endings are understood, and small typos are tolerated.

**Teaching it new words**

Two text files live in `Download/carets/raytracer/info/`:

| File | Role |
|------|------|
| `prompt_lexicon.txt` | The default word table. It is replaced when the app changes, do not edit it. |
| `prompt_user.txt` | Your own words. It is read after the default table, so your lines win. It is created once and **never overwritten**. |

Lines look like `KIND | spec | word, word, ...`. For example:

```
SIZE  | 2.2 | very big, çok büyük
COLOR | 0xFF4B2E83 | royal purple
ENV   | cave; bg=0xFF050505; ambI=0.2; ptI=0.6 | cave, mağara
REMOVE | | planet
```

Both files are read every time you use `Prompt:`, so there is no need to restart the app or recompile. The format is explained in the header of `prompt_lexicon.txt`. A sample prompt is copied to `scenes/promptExample.txt`.

If a word is not known, it is listed at the top of the generated scene as `# unknown words (add them to info/prompt_user.txt): ...`.

**Safe-keeping your own words**

At every start the app compares `prompt_user.txt` with a snapshot (`prompt_user.bak`). If it has changed, you are asked whether to copy it, with a date and time stamp, into the `Download` folder. Old copies are never deleted.

---

## 📱 Android UI

The app is deliberately minimal. The top bar offers four actions, the bottom bar four more:

| Top Bar | Action |
|---------|--------|
| **MENU** | Opens the menu (see below) |
| **Movie MP4** | Convert selected JPGs to an MP4 (choose FPS) |
| **Save Image** | Save the rendered bitmap to `Download/carets/raytracer/images/` |
| **Generate** | Parse the scene (or the `Prompt:`) and render it in the background |

| Bottom Bar | Action |
|------------|--------|
| **Add** | Insert a shape / material / light template, a CSG block, an overlay, or start a new scene |
| **Set** | Temporarily change editor font, size, colors, line spacing |
| **Select Scn** | Pick a scene `.txt` file from storage |
| **Save Scn** | Save the edited scene back to the file |

| Menu item | Action |
|-----------|--------|
| **Theme** | Change the color theme |
| **Clear All** | Clear the editor |
| **Show Text File** | Show a text file (guides, references) in a scrollable, copyable dialog |
| **Trim Final** | Remove trailing whitespace from every line |
| **Change Find Term**, **Find**, **Regex** | Search and replace in the editor |
| **Animation** | Render a frame sequence from the animation keys of the scene |
| **Change Material** | Replace the material of a named block with another material type |
| **Delete Object** | Remove a named shape, light, CSG or material block |
| **Share** | Share the scene text with another app |
| **Exit** | Clean shutdown |

The screen is split vertically:
- **Top half** – the rendered image (`ImageView`)
- **Bottom half** – the scene text editor (`MEditor`, monospace)

Rendering runs off the UI thread; a translucent overlay with *"Rendering…"* blocks interaction while the frame is being produced.

---

## 📂 Project Structure (Android port)

```
src/
├── net/murat/
│   ├── shape/       # Primitives: Sphere, Box, Plane, Torus, Revolution, Gem, Mesh, CSG, ...
│   ├── material/    # 82 material types + OurFontFactory
│   ├── light/       # 12 light sources
│   ├── math/        # Vector3, Point3, Matrix3/4, Ray, Intersection, AABB
│   ├── lovert/      # Camera, Scene, MuratRayTracer (core renderer)
│   ├── uikit/       # MEditor, MFilePicker, MOptionPane, MColorPicker
│   ├── util/        # Color utilities
│   └── gui/         # Android Activity, SceneParser, GenerateFolders, Utilities,
│                    # PromptLexicon, PromptSceneBuilder
```

Everything outside `uikit/` and `gui/` is shared with the desktop version.

---

## 🚀 Build

No Gradle. No Android Studio. Build from the command line with the included `make.sh`:

```bash
./make.sh
```

The script compiles the Java sources against `android.jar`, converts to DEX with `d8`, packages with `aapt2`, and signs with `apksigner`. The output is `bin/RayTracer.apk`.

Requirements:
- Android SDK with `build-tools` and `platforms/android-36`
- A keystore (`RayTracer.keystore`, not committed for security)
- Java 8+ JDK (the code itself stays Java 8 compatible)

The app needs "All files access" (see `management.txt` for the steps); its working folder is `Download/carets/raytracer/`.

---

## 📜 Scene File Format

Scenes are plain text:

```
Camera mainCamera {
    position = P(0.00, 1.00, 5.00);
    lookAt = P(0.00, 0.00, -5.00);
    fov = 60.0;
}

Renderer Settings {
    width = 640;
    height = 480;
    backgroundColor = 0xFF0000FF;
}

# Lighting
MuratAmbientLight muratAmbient {
    name = ambient;
    color = 0xFFFFFFFF;
    intensity = 1.0;
}

# Geometries/Shapes
Sphere sphere {
    radius = 2.0;
    transform = translate(0.000, 0.500, 0.000) * rotate(0.000, 0.000, 0.000) * scale(1.000, 1.000, 1.000);
    material = BrunostCheese brunostcheese {
        cheeseColor = 0xFFD2691E;
        caramelColor = 0xFFFFA500;
        caramelAmount = 0.5;
    };
}

-END-
```

Lines starting with `#` are comments. The complete format is described in `info/reference.txt`.

On first launch, the app copies its example and guide files into `Download/carets/raytracer/`:

| File | Location | Purpose |
|------|----------|---------|
| `settings.txt` | `info/` | Renderer limits (size, depth, supersampling, threads) and editor visual settings. Never overwritten. |
| `reference.txt` | `info/` | Full scene-format reference |
| `prompt_lexicon.txt` | `info/` | Default word table of the prompt language (refreshed on change) |
| `prompt_user.txt` | `info/` | Your own prompt words (never overwritten) |
| `*_guide.txt`, `*Guide.txt`, CSG guides (`.pdf`) | `info/` | Guides for Revolution, Tube, Gem and Quadric, Generated material, PureDielectric, letters and CSG |
| `sample.txt` | `scenes/` | Sphere + checkerboard floor example |
| `aaTemplate.txt` | `scenes/` | Empty scene used by "New Scene" |
| `template.txt` | `scenes/` | Quick-start scene (plane + checkerboard + 2 lights) |
| `overlays.txt` | `scenes/` | Text and image overlay example |
| `promptExample.txt` | `scenes/` | Example for the prompt language |
| CSG examples | `scenes/` | Union, difference, intersection, complex and nested CSG scenes |

---

## 🛠️ Technologies

- **Pure Java** (source/target 8), compiled with `javac`
- **Android SDK** (API 29 min, API 36 target), `d8`, `aapt2`, `apksigner`
- **No AndroidX, no Gradle, no Kotlin, no lambdas**

---

## ⚠️ Known Issues & Limitations

The same limitations as the desktop version apply to the core engine. Android-specific notes:

| Issue | Description |
|-------|-------------|
| **Render resolution** | The limits in `settings.txt` (default up to 640×512, depth 4, supersampling 2) are tuned for average phones. Raising them makes rendering slower, and very high values may trigger an ANR. |
| **Render threads** | More threads render faster but heat the device and use more memory (each thread keeps its own copy of the scene). Limit is `maxRenderThreads` in `settings.txt`. |
| **Video resolution** | Capped for performance, even if `settings.txt` allows more. |
| **MEditor focus** | After rendering, the editor may lose focus on some devices. Tap the editor to regain it. |
| **CSG Operations** | Union, intersection, difference work inconsistently with complex geometry (unchanged from desktop). |
| **Mesh Transform** | Mesh shapes cannot be reliably transformed after loading (unchanged). |
| **TorusKnot Mesh** | Degenerate triangles (`f 1 1 2`). Use ray marching instead (unchanged). |
| **Dielectric Material** | Not perfectly rendered; some artifacts may appear (unchanged). |
| **Performance** | Ray marching shapes (Torus, TorusKnot, Revolution) are significantly slower than analytic shapes — especially on mobile. |
| **Prompt language** | It is a word-table interpreter, not an AI model: it only understands words that are in the tables. Unknown words are listed at the top of the generated scene. |
| **Custom Shape/Material/Light** | Not supported on mobile; the parser returns `null` for `Custom` types. |
| **Deprecated shapes** | `Ellipsoid`, `Hyperboloid`, `Paraboloid` classes are still present in `src/` but are not exposed in the UI or the parser. Kept for reference. |

---

## 🖼️ Sample Renders

Sample renders live in the `images/` directory, produced with this engine on Android. A demo video (`movies/demo.mp4`) shows a sequence of renders.

---

## 🤝 Contributing

This is a personal hobby project, but contributions are welcome:

1. Fork the repository.
2. Create a branch for your fix/feature.
3. Submit a pull request with a clear description.

Good places to start:
- Words for the prompt language (`prompt_lexicon.txt`): synonyms and translations in more languages are very welcome.
- CSG implementation (accuracy and performance)
- Mesh transformation and persistence
- Dielectric material refinement
- Background render thread polish (cancellation, progress reporting)
- Landscape layout (currently portrait-only)

---

## 📄 License

**GNU General Public License v3.0.**

You are free to:
- Use, modify, and distribute this software
- Use it for personal or commercial purposes (with proper attribution)

You must:
- Disclose the source code of any derivative works
- License derivatives under the same GPLv3 terms
- Include the original copyright and license notices

See the [LICENSE](LICENSE) file for full details.

---

## 🙏 Acknowledgments

- **Murat İNAN** – Creator and maintainer. The project began as a desktop Java ray tracer and was ported to Android.
- **AI assistance** – A great deal of effort went into this project from several AI assistants, for both the desktop engine and the Android port:

| Tool | Role |
|------|------|
| **Claude** (Anthropic) | New shapes and materials (such as Revolution, Gyroid, Tube), Android adaptation, algorithm explanations, and the prompt language |
| **DeepSeek** | Code generation, optimization suggestions |
| **Google Gemini** | Architecture discussions |
| **Qwen** | Development assistance |
| **ChatGPT** (OpenAI) | Debugging and problem-solving in the early days of the project |

- The **open-source community** – For inspiring and enabling projects like this
- All contributors and testers

---

## 📬 Contact

For questions, suggestions, or feedback:
- Open an issue on GitHub
- Contact the maintainer directly

---

*Happy Ray Tracing — now on Android, and now with prompts!* 🎨📱
