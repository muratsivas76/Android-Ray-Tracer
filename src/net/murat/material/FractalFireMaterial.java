package net.murat.material;

import net.murat.light.Light;
import net.murat.light.LightProperties;
import net.murat.light.MuratAmbientLight;
import net.murat.math.*;

/**
 * FractalFireMaterial - Procedural fire with Julia set fractal. Zero-allocation using packed ARGB
 * integers.
 *
 * <p>Strengthening notes: 1. Smooth iteration count removes the color bands. 2. Fire glows by
 * itself (emissive): the ambient light call returns only the glowing part and the other lights
 * add their lit part, so the dark side is not black any more. 3. whiteHot pushes the hottest areas
 * towards yellow-white. 4. time pins the animation to a fixed moment, so every frame of a render
 * (and every light call of one pixel) sees the same fire; a negative time keeps the old real time
 * animation. 5. localSpace makes the fire follow the object when it is moved or rotated.
 */
public class FractalFireMaterial implements Material {
  private static final double LN2 = Math.log(2.0);

  private int iterations;
  private double chaos;
  private double scale;
  private double speed;
  private final long startTime;

  /** Fixed animation time in seconds, negative = real time since creation. */
  private double time = -1.0;

  /** Share of the fire color that glows by itself, 0..1. */
  private double emissive = 0.4;

  /** How much the hottest areas turn yellow-white, 0..1. */
  private double whiteHot = 0.35;

  /** Smooth (continuous) iteration count instead of integer bands. */
  private boolean smooth = true;

  /** Use object local coordinates, so the fire moves with the object. */
  private boolean localSpace = false;

  private Matrix4 objectInverseTransform = null;

  // ===== GC DOSTU: PRE-ALLOCATED TEMP OBJECTS =====
  private final Vector3 tempLightDir = new Vector3();
  private final Point3 tempLocalPoint = new Point3();
  private final LightProperties tempLightProps = new LightProperties();

  public FractalFireMaterial(int iterations, double chaos, double scale, double speed) {
    this.iterations = Math.max(5, Math.min(30, iterations));
    this.chaos = Math.max(0.1, Math.min(2.0, chaos));
    this.scale = Math.max(0.5, Math.min(3.0, scale));
    this.speed = Math.max(0.1, Math.min(2.0, speed));
    this.startTime = System.currentTimeMillis();
  }

  @Override
  public int getColorAt(Point3 point, Vector3 normal, Light light, Point3 viewerPos) {
    // 1. Time-based animation
    double anim;
    if (time >= 0.0) {
      anim = time * 0.5 * speed;
    } else {
      anim = (System.currentTimeMillis() - startTime) * 0.0005 * speed;
    }

    // 2. Position, world or object local
    double px = point.x;
    double py = point.y;
    double pz = point.z;
    if (localSpace && objectInverseTransform != null) {
      objectInverseTransform.transformPoint(point, tempLocalPoint);
      px = tempLocalPoint.x;
      py = tempLocalPoint.y;
      pz = tempLocalPoint.z;
    }

    // 3. Scale the point and offset from center
    double x = (px - 0.5) * scale;
    double y = (py - 0.5) * scale;
    double z = (pz - 0.5) * scale * 0.5;

    // 4. Dynamic chaos parameters
    double cx = -0.7 + Math.sin(anim * 0.7) * chaos;
    double cy = 0.27 + Math.cos(anim * 0.5) * chaos;
    double cz = Math.sin(anim * 0.3) * chaos * 0.5;

    // 5. 3D Fractal calculation (Julia Set)
    int i;
    for (i = 0; i < iterations; i++) {
      double xSq = x * x;
      double ySq = y * y;
      double zSq = z * z;

      if ((xSq + ySq + zSq) > 4.0) {
        break;
      }

      double nx = xSq - ySq - zSq + cx;
      double ny = 2.0 * x * y + cy;
      double nz = 2.0 * x * z + cz;
      x = nx;
      y = ny;
      z = nz;
    }

    // 6. Smooth iteration count
    double iter = i;
    if (smooth && i < iterations) {
      double r2 = x * x + y * y + z * z;
      double logZn = 0.5 * Math.log(r2);
      double nu = Math.log(logZn / LN2) / LN2;
      iter = i + 1.0 - nu;
      iter = iter < 0.0 ? 0.0 : (iter > iterations ? iterations : iter);
    }

    // 7. Color palette (fire-like tones)
    double ratio = iter / iterations;
    double rRatio = 0.3 + ratio * 3.0;
    double gRatio = ratio * 1.5;
    double hot = ratio * 3.0 - 2.0;
    double bRatio = ratio * 0.3 + whiteHot * (hot < 0.0 ? 0.0 : (hot > 1.0 ? 1.0 : hot));

    int r = (int) (255.0 * (rRatio > 1.0 ? 1.0 : rRatio));
    int g = (int) (255.0 * (gRatio > 1.0 ? 1.0 : gRatio));
    int b = (int) (255.0 * (bRatio > 1.0 ? 1.0 : bRatio));

    // 8. Lighting - ZERO ALLOCATION
    if (light != null) {
      LightProperties.getLightProperties(light, point, tempLightProps);

      if (light instanceof MuratAmbientLight) {
        // The glowing part does not depend on any light direction.
        r = (int) (r * emissive);
        g = (int) (g * emissive);
        b = (int) (b * emissive);
      } else {
        tempLightDir.set(tempLightProps.direction);

        double dot = normal.dot(tempLightDir);
        double dotClamp = dot > 0.2 ? dot : 0.2;
        double intensity = tempLightProps.intensity;
        double lit = (1.0 - emissive) * dotClamp * intensity;

        r = (int) (r * lit);
        g = (int) (g * lit);
        b = (int) (b * lit);

        // Apply light color
        int lightR = (tempLightProps.color >> 16) & 0xFF;
        int lightG = (tempLightProps.color >> 8) & 0xFF;
        int lightB = tempLightProps.color & 0xFF;

        r = r * lightR / 255;
        g = g * lightG / 255;
        b = b * lightB / 255;
      }
    }

    // 9. Final color adjustments (more vibrant)
    r += 20;
    g += 10;
    b -= 10;

    r = r > 255 ? 255 : (r < 0 ? 0 : r);
    g = g > 255 ? 255 : (g < 0 ? 0 : g);
    b = b > 255 ? 255 : (b < 0 ? 0 : b);

    return (0xFF000000 | (r << 16) | (g << 8) | b);
  }

  // ===== SETTERS/GETTERS =====

  public int getIterations() {
    return iterations;
  }

  public void setIterations(int iterations) {
    this.iterations = Math.max(5, Math.min(30, iterations));
  }

  public double getChaos() {
    return chaos;
  }

  public void setChaos(double chaos) {
    this.chaos = Math.max(0.1, Math.min(2.0, chaos));
  }

  public double getScale() {
    return scale;
  }

  public void setScale(double scale) {
    this.scale = Math.max(0.5, Math.min(3.0, scale));
  }

  public double getSpeed() {
    return speed;
  }

  public void setSpeed(double speed) {
    this.speed = Math.max(0.1, Math.min(2.0, speed));
  }

  public double getTime() {
    return time;
  }

  public void setTime(double time) {
    this.time = time;
  }

  public double getEmissive() {
    return emissive;
  }

  public void setEmissive(double emissive) {
    this.emissive = Math.max(0.0, Math.min(1.0, emissive));
  }

  public double getWhiteHot() {
    return whiteHot;
  }

  public void setWhiteHot(double whiteHot) {
    this.whiteHot = Math.max(0.0, Math.min(1.0, whiteHot));
  }

  public boolean isSmooth() {
    return smooth;
  }

  public void setSmooth(boolean smooth) {
    this.smooth = smooth;
  }

  public boolean isLocalSpace() {
    return localSpace;
  }

  public void setLocalSpace(boolean localSpace) {
    this.localSpace = localSpace;
  }

  @Override
  public double getReflectivity() {
    return 0.1;
  }

  @Override
  public double getIndexOfRefraction() {
    return 1.0;
  }

  @Override
  public double getTransparency() {
    return 0.0;
  }

  @Override
  public void setObjectTransform(Matrix4 tm) {
    this.objectInverseTransform = tm;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("FractalFireMaterial ffire {\n");
    sb.append("        iterations = ").append(iterations).append(";\n");
    sb.append("        chaos = ").append(chaos).append(";\n");
    sb.append("        scale = ").append(scale).append(";\n");
    sb.append("        speed = ").append(speed).append(";\n");
    sb.append("        emissive = ").append(emissive).append(";\n");
    sb.append("        whiteHot = ").append(whiteHot).append(";\n");
    sb.append("        smooth = ").append(smooth).append(";\n");
    sb.append("        localSpace = ").append(localSpace).append(";\n");
    if (time >= 0.0) {
      sb.append("        time = ").append(time).append(";\n");
    }
    sb.append("    }");
    return sb.toString();
  }
}
