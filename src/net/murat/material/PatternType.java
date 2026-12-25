package net.murat.material;

import java.util.Locale;

/**
 * Enum defining the available procedural pattern types for {@link GeneratedMaterial}. Each pattern
 * uses the surface point coordinates and/or surface normal to generate a color variation between
 * {@code color1} and {@code color2}.
 *
 * <p>Supports case-insensitive lookup via {@link #fromString(String)} so both uppercase and
 * lowercase identifiers (e.g., "HEXAGON", "hexagon", "Wood_Rings") are seamlessly resolved.
 */
public enum PatternType {
  // ===== ORIGINAL CORE PATTERNS =====

  /** Solid color - uses only color1, ignores color2. */
  SOLID,

  /** Checkerboard pattern - alternating squares based on projected coordinates. */
  CHECKERBOARD,

  /** Vertical gradient - transitions from bottom to top based on normal's Y component. */
  VERTICAL_GRADIENT,

  /** Horizontal gradient - transitions from left to right based on normal's X component. */
  HORIZONTAL_GRADIENT,

  /** Radial gradient - concentric bands radiating outward from the origin. */
  RADIAL_GRADIENT,

  /** Wood rings - simulated tree growth rings with organic noise distortion. */
  WOOD_RINGS,

  /** Marble veins - organic turbulent vein-like patterns. */
  MARBLE,

  /** Brick pattern - staggered rectangular bricks separated by mortar lines. */
  BRICK,

  /** Stripes - alternating parallel sinusoidal or sharp bands. */
  STRIPES,

  /** Dots - regular grid of circular spots. */
  DOTS,

  /** Value noise - smooth procedural 3D/2D value noise. */
  NOISE,

  /** Fractal noise - multi-octave fractional Brownian motion (fBm) noise for rich detail. */
  FRACTAL,

  // ===== EXTENDED PROCEDURAL PATTERNS =====

  /** Hexagon/honeycomb pattern - tessellated hexagonal cells with distinct borders. */
  HEXAGON,

  /**
   * Voronoi/cellular pattern - organic cellular tiles resembling stone cobbles or cracked earth.
   */
  VORONOI,

  /** Camouflage pattern - multi-layered organic blotches driven by 3D fractal noise. */
  CAMOUFLAGE,

  /** Waves/ripples pattern - undulating sinusoidal wave interference across the surface. */
  WAVES,

  /** Grid/wireframe pattern - crisp intersecting coordinate lines over a solid background. */
  GRID,

  /** Zebra/tiger stripes - organic noise-warped alternating bands. */
  ZEBRA,

  /** Granite/speckled pattern - fine high-frequency mineral grain speckles. */
  GRANITE,

  /**
   * Spiral pattern - continuous logarithmic/Archimedean spiral twisting outward from the center.
   */
  SPIRAL;

  /**
   * Parses a string into a {@link PatternType} in a case-insensitive manner. Trims leading and
   * trailing whitespace and normalizes spaces or hyphens to underscores.
   *
   * @param value the pattern type name (e.g., "hexagon", "HEXAGON", "wood rings", "Wood-Rings")
   * @return the matching {@link PatternType}, or {@link #SOLID} if null, empty, or unrecognized
   */
  public static PatternType fromString(String value) {
    if (value == null) {
      return SOLID;
    }
    String normalized = value.trim().replace('-', '_').replace(' ', '_').toUpperCase(Locale.ROOT);
    if (normalized.isEmpty()) {
      return SOLID;
    }
    try {
      return PatternType.valueOf(normalized);
    } catch (IllegalArgumentException ex) {
      return SOLID;
    }
  }
}
