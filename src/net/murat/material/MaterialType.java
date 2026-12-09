package net.murat.material;

import java.util.Locale;

/**
 * Enum defining the primary and extended material categories. Each type maps to physical shading
 * presets used by the material generator and shading engines.
 *
 * <p>Supports case-insensitive lookup via {@link #fromString(String)} so both uppercase and
 * lowercase identifiers (e.g., "METAL", "metal", "Brushed_Metal") are seamlessly resolved.
 */
public enum MaterialType {
  // ===== ORIGINAL CORE TYPES =====

  /**
   * Standard plastic material - matte to glossy finish. Default: moderate reflectivity, no
   * transparency, medium shininess.
   */
  PLASTIC,

  /**
   * Metallic material - highly reflective, conductive appearance. Default: high reflectivity, low
   * roughness, strong Fresnel effect.
   */
  METAL,

  /**
   * Glass/transparent material - refractive, partially reflective. Default: high transparency, IOR
   * ~1.5, soft silhouette Fresnel effect.
   */
  GLASS,

  /**
   * Snow globe style - vertical gradient (white top, green bottom). Default: matte, rough, gradient
   * pattern.
   */
  SNOW_GLOBE,

  /**
   * Carpet/fabric material - soft, matte, patterned. Default: zero reflectivity, high roughness,
   * checkerboard pattern.
   */
  CARPET,

  /**
   * Wood material - ring patterns, moderate reflectivity. Default: wood ring pattern, semi-gloss
   * finish.
   */
  WOOD,

  /**
   * Marble material - veined patterns, polished finish. Default: marble pattern, moderate
   * reflectivity, low roughness.
   */
  MARBLE,

  /**
   * Leather material - matte, slightly rough, soft appearance. Default: low reflectivity, moderate
   * roughness.
   */
  LEATHER,

  /**
   * Fabric/cloth material - very matte, soft rim sheen, minimal specular. Default: zero
   * reflectivity, maximum roughness.
   */
  FABRIC,

  /**
   * Rubber material - very matte, soft, non-reflective. Default: zero reflectivity, high roughness,
   * minimal specular.
   */
  RUBBER,

  // ===== EXTENDED METALLIC & MINERAL TYPES =====

  /**
   * Gold material - warm conductive metal with strong color-tinted specular highlights.
   */
  GOLD,

  /**
   * Copper/bronze material - reddish conductive metal with rich tinted reflections.
   */
  COPPER,

  /**
   * Chrome/mirror-like metal - ultra-smooth conductive surface with crisp highlights.
   */
  CHROME,

  /**
   * Brushed metal - satin metallic finish with broader, diffused anisotropic-like highlights.
   */
  BRUSHED_METAL,

  /**
   * Ceramic/porcelain material - glazed dielectric surface with high diffuse and crisp white
   * specular highlights.
   */
  CERAMIC,

  /**
   * Natural stone/concrete material - rough, porous dielectric surface with strong diffuse and
   * very low specular.
   */
  STONE,

  // ===== EXTENDED TEXTILE & TRANSLUCENT-LOOK TYPES =====

  /**
   * Velvet material - soft fibrous surface with pronounced grazing-angle rim sheen and minimal
   * direct specular.
   */
  VELVET,

  /**
   * Silk/satin fabric - smooth textile with gentle tinted specular sheen and soft rim highlights.
   */
  SILK,

  /**
   * Wax/candle material - soft matte-satin surface with elevated ambient scatter feel.
   */
  WAX,

  /**
   * Jade/mineral gemstone - smooth semi-translucent look with soft specular and subtle rim glow.
   */
  JADE,

  /**
   * Ice/frost material - bright, crisp dielectric surface with cool rim highlights and smooth
   * specular response.
   */
  ICE,

  /**
   * Emissive/glowing material - high self-illumination (ambient) so the surface remains bright
   * even in shadowed areas.
   */
  EMISSIVE,

  // ===== CUSTOM TYPE =====

  /** Custom user-defined material. All parameters must be explicitly set by the user. */
  CUSTOM;

  /**
   * Parses a string into a {@link MaterialType} in a case-insensitive manner. Trims leading and
   * trailing whitespace and normalizes spaces or hyphens to underscores.
   *
   * @param value the material type name (e.g., "metal", "METAL", "brushed metal", "Brushed-Metal")
   * @return the matching {@link MaterialType}, or {@link #PLASTIC} if null, empty, or unrecognized
   */
  public static MaterialType fromString(String value) {
    if (value == null) {
      return PLASTIC;
    }
    String normalized = value.trim().replace('-', '_').replace(' ', '_').toUpperCase(Locale.ROOT);
    if (normalized.isEmpty()) {
      return PLASTIC;
    }
    try {
      return MaterialType.valueOf(normalized);
    } catch (IllegalArgumentException ex) {
      return PLASTIC;
    }
  }
  
}
