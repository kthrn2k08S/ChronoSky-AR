package com.kthrn2k08s.chronosky.sensor;

import android.graphics.Bitmap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;

/**
 * Real-time CameraX {@link ImageAnalysis.Analyzer} that performs open-sky segmentation
 * using YUV luminance/chrominance sky cues, local gradient smoothness, and device horizon
 * pitch heuristics. Produces a double-buffered, temporally smoothed 48x64 ARGB alpha mask used by
 * {@code SkyOverlayView} ({@code PorterDuff.Mode.DST_IN}) to strictly occlude indoor
 * ceilings, walls, trees, and terrain silhouettes in {@code Visible Only} camera mode.
 */
public class SkySegmentationAnalyzer implements ImageAnalysis.Analyzer {

    public interface Listener {
        void onSkyMaskUpdated(@Nullable Bitmap maskBitmap, float openSkyFraction);
    }

    public static final int MASK_WIDTH = 48;
    public static final int MASK_HEIGHT = 64;

    private final Listener listener;
    private final Bitmap[] maskBuffers = new Bitmap[]{
            Bitmap.createBitmap(MASK_WIDTH, MASK_HEIGHT, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(MASK_WIDTH, MASK_HEIGHT, Bitmap.Config.ARGB_8888)
    };
    private int writeBufferIndex = 0;
    private final float[] rawProb = new float[MASK_WIDTH * MASK_HEIGHT];
    private final float[] blurredProb = new float[MASK_WIDTH * MASK_HEIGHT];
    private final float[] smoothedProb = new float[MASK_WIDTH * MASK_HEIGHT];
    private final int[] argbPixels = new int[MASK_WIDTH * MASK_HEIGHT];

    private volatile boolean enabled = false;
    private volatile float cameraPitchDeg = 35f;
    private volatile float verticalFovDeg = 60f;
    private volatile boolean hasAnalyzedValidFrame = false;

    public SkySegmentationAnalyzer(@NonNull Listener listener) {
        this.listener = listener;
        resetBuffersToDefaultOpenSky();
    }

    private void resetBuffersToDefaultOpenSky() {
        java.util.Arrays.fill(smoothedProb, 1.0f);
        java.util.Arrays.fill(argbPixels, 0xFFFFFFFF);
        maskBuffers[0].setPixels(argbPixels, 0, MASK_WIDTH, 0, 0, MASK_WIDTH, MASK_HEIGHT);
        maskBuffers[1].setPixels(argbPixels, 0, MASK_WIDTH, 0, 0, MASK_WIDTH, MASK_HEIGHT);
        hasAnalyzedValidFrame = false;
    }

    public boolean hasAnalyzedValidFrame() {
        return hasAnalyzedValidFrame;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            resetBuffersToDefaultOpenSky();
            listener.onSkyMaskUpdated(null, 0.0f);
        }
    }

    public void updateCameraOrientation(float pitchDeg, float fovDeg) {
        this.cameraPitchDeg = pitchDeg;
        this.verticalFovDeg = fovDeg;
    }

    @Override
    public void analyze(@NonNull ImageProxy image) {
        try {
            processImageFrame(image);
        } finally {
            image.close();
        }
    }

    private void processImageFrame(@NonNull ImageProxy image) {
        if (!enabled) {
            return;
        }
        ImageProxy.PlaneProxy[] planes = image.getPlanes();
        if (planes.length < 3) {
            return;
        }

        ImageProxy.PlaneProxy yPlane = planes[0];
        ImageProxy.PlaneProxy uPlane = planes[1];
        ImageProxy.PlaneProxy vPlane = planes[2];

        ByteBuffer yBuf = yPlane.getBuffer();
        ByteBuffer uBuf = uPlane.getBuffer();
        ByteBuffer vBuf = vPlane.getBuffer();

        int width = image.getWidth();
        int height = image.getHeight();
        int yRowStride = yPlane.getRowStride();
        int uvRowStride = uPlane.getRowStride();
        int uvPixelStride = uPlane.getPixelStride();
        int vRowStride = vPlane.getRowStride();
        int vPixelStride = vPlane.getPixelStride();
        int rotation = image.getImageInfo().getRotationDegrees();

        float pitchDeg = this.cameraPitchDeg;
        float fovDeg = this.verticalFovDeg;

        // Sample portrait-oriented 48x64 grid mapped back to sensor buffer coordinates
        for (int my = 0; my < MASK_HEIGHT; my++) {
            float ny = (my + 0.5f) / MASK_HEIGHT; // 0 = top of screen, 1 = bottom
            float pixelElDeg = pitchDeg + (0.5f - ny) * fovDeg;

            for (int mx = 0; mx < MASK_WIDTH; mx++) {
                float nx = (mx + 0.5f) / MASK_WIDTH;
                int cellIdx = my * MASK_WIDTH + mx;

                // Strictly mask out everything noticeably below the astronomical horizon
                if (pixelElDeg < -6.0f) {
                    rawProb[cellIdx] = 0.0f;
                    continue;
                }

                // Convert display (nx, ny) -> sensor (sx, sy) inverting rotation
                int sx;
                int sy;
                switch (rotation) {
                    case 90:
                        sx = Math.min(width - 2, Math.max(1, (int) (ny * (width - 1))));
                        sy = Math.min(height - 2, Math.max(1, (int) ((1.0f - nx) * (height - 1))));
                        break;
                    case 180:
                        sx = Math.min(width - 2, Math.max(1, (int) ((1.0f - nx) * (width - 1))));
                        sy = Math.min(height - 2, Math.max(1, (int) ((1.0f - ny) * (height - 1))));
                        break;
                    case 270:
                        sx = Math.min(width - 2, Math.max(1, (int) ((1.0f - ny) * (width - 1))));
                        sy = Math.min(height - 2, Math.max(1, (int) (nx * (height - 1))));
                        break;
                    default:
                        sx = Math.min(width - 2, Math.max(1, (int) (nx * (width - 1))));
                        sy = Math.min(height - 2, Math.max(1, (int) (ny * (height - 1))));
                        break;
                }

                int yIdx = sy * yRowStride + sx;
                int yCenter = yBuf.get(yIdx) & 0xFF;

                // 4-neighbor gradient texture check to detect foliage, buildings, and indoor fixtures
                int step = 3;
                int sxL = Math.max(0, sx - step);
                int sxR = Math.min(width - 1, sx + step);
                int syU = Math.max(0, sy - step);
                int syD = Math.min(height - 1, sy + step);
                int yL = yBuf.get(sy * yRowStride + sxL) & 0xFF;
                int yR = yBuf.get(sy * yRowStride + sxR) & 0xFF;
                int yU = yBuf.get(syU * yRowStride + sx) & 0xFF;
                int yD = yBuf.get(syD * yRowStride + sx) & 0xFF;
                int localGrad = Math.max(Math.abs(yL - yR), Math.abs(yU - yD));

                int uvx = sx >> 1;
                int uvy = sy >> 1;
                int cb = uBuf.get(uvy * uvRowStride + uvx * uvPixelStride) & 0xFF;
                int cr = vBuf.get(uvy * vRowStride + uvx * vPixelStride) & 0xFF;

                rawProb[cellIdx] = classifyOpenSkyProbability(yCenter, cb, cr, localGrad, pixelElDeg);
            }
        }

        // Spatial 3x3 smoothing + temporal EMA for flicker-free occlusion boundaries
        float skySum = 0f;
        for (int my = 0; my < MASK_HEIGHT; my++) {
            for (int mx = 0; mx < MASK_WIDTH; mx++) {
                float acc = 0f;
                int count = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = my + dy;
                    if (yy < 0 || yy >= MASK_HEIGHT) {
                        continue;
                    }
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = mx + dx;
                        if (xx < 0 || xx >= MASK_WIDTH) {
                            continue;
                        }
                        acc += rawProb[yy * MASK_WIDTH + xx];
                        count++;
                    }
                }
                blurredProb[my * MASK_WIDTH + mx] = acc / count;
            }
        }

        for (int i = 0; i < argbPixels.length; i++) {
            float s = 0.60f * smoothedProb[i] + 0.40f * blurredProb[i];
            smoothedProb[i] = s;
            skySum += s;
            int alpha = Math.max(0, Math.min(255, (int) (s * 255f)));
            argbPixels[i] = (alpha << 24) | 0x00FFFFFF;
        }

        Bitmap outBitmap = maskBuffers[writeBufferIndex];
        outBitmap.setPixels(argbPixels, 0, MASK_WIDTH, 0, 0, MASK_WIDTH, MASK_HEIGHT);
        writeBufferIndex = 1 - writeBufferIndex;
        hasAnalyzedValidFrame = true;
        listener.onSkyMaskUpdated(outBitmap, skySum / argbPixels.length);
    }

    /**
     * Classifies open sky vs indoor ceiling/wall/foliage/building occlusion.
     * Warm tungsten indoor walls & textured surfaces return 0.0; clear blue sky, twilight sky,
     * and smooth dark night sky above horizon return smoothly towards 1.0.
     */
    private static float classifyOpenSkyProbability(int luma, int cb, int cr, int localGrad, float pixelElDeg) {
        // Textured foliage, buildings, ceiling seams, bricks -> occluded
        if (localGrad >= 18) {
            return 0.0f;
        }
        float textureScore = 1.0f - Math.min(1.0f, Math.max(0f, (localGrad - 6) / 12.0f));

        // Smooth horizon rolloff near 0 deg
        float horizonScore = Math.max(0f, Math.min(1.0f, (pixelElDeg + 3.0f) / 7.0f));

        // Warm tungsten/beige indoor ceiling or wall (red-yellow cast without blue Rayleigh excess)
        int blueDominance = cb - cr;
        if (luma > 68 && cr > cb + 3) {
            return 0.0f;
        }

        float skyCue;
        if (luma <= 52) {
            // Dark night sky: uniform dark background (rejects textured trees/buildings via textureScore)
            skyCue = (cr <= 136) ? 1.0f : 0.25f;
        } else if (blueDominance >= 6 && luma >= 55) {
            // Clear daytime / deep twilight blue sky (Rayleigh Cb > Cr)
            skyCue = Math.min(1.0f, (blueDominance - 4) / 14.0f + 0.35f);
        } else if (luma >= 155 && blueDominance >= -1 && pixelElDeg > 18.0f && localGrad <= 6) {
            // Bright uniform outdoor overcast sky high above horizon
            skyCue = 0.75f;
        } else {
            // Mid-brightness grey/indoor painted wall or white ceiling under ambient room light
            skyCue = 0.0f;
        }

        return Math.max(0.0f, Math.min(1.0f, skyCue * textureScore * horizonScore));
    }
}
