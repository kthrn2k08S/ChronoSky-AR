package com.kthrn2k08s.chronosky.sensor;

import android.graphics.PointF;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * CameraX ImageAnalysis.Analyzer that detects bright star-like point sources
 * in the live YUV luminance plane for Visible-mode celestial alignment.
 * Handles sensor rotation so returned coordinates are normalized [0..1] in display space.
 */
public class CameraBrightSpotAnalyzer implements ImageAnalysis.Analyzer {

    public interface Listener {
        void onBrightSpotsDetected(List<PointF> normalizedPoints);
    }

    private static final int GRID_STEP = 8;
    private static final int BRIGHT_THRESHOLD_DELTA = 55;
    private static final int MIN_ABSOLUTE_LUMA = 175;
    private static final int MAX_SPOTS = 32;

    private final Listener listener;
    private volatile boolean enabled = false;

    public CameraBrightSpotAnalyzer(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            listener.onBrightSpotsDetected(new ArrayList<>());
        }
    }

    @Override
    public void analyze(@NonNull ImageProxy image) {
        try {
            if (!enabled) {
                return;
            }
            ImageProxy.PlaneProxy yPlane = image.getPlanes()[0];
            ByteBuffer buffer = yPlane.getBuffer();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowStride = yPlane.getRowStride();
            int rotation = image.getImageInfo().getRotationDegrees();

            // Compute frame average luma on a coarse grid to adapt to ambient sky brightness
            long lumaSum = 0;
            int sampleCount = 0;
            for (int y = 0; y < height; y += GRID_STEP * 2) {
                int rowOffset = y * rowStride;
                for (int x = 0; x < width; x += GRID_STEP * 2) {
                    lumaSum += (buffer.get(rowOffset + x) & 0xFF);
                    sampleCount++;
                }
            }
            int meanLuma = sampleCount > 0 ? (int) (lumaSum / sampleCount) : 0;
            int dynamicThreshold = Math.max(MIN_ABSOLUTE_LUMA, meanLuma + BRIGHT_THRESHOLD_DELTA);

            List<PointF> spots = new ArrayList<>();
            for (int y = GRID_STEP; y < height - GRID_STEP && spots.size() < MAX_SPOTS; y += GRID_STEP) {
                int rowOffset = y * rowStride;
                for (int x = GRID_STEP; x < width - GRID_STEP && spots.size() < MAX_SPOTS; x += GRID_STEP) {
                    int luma = buffer.get(rowOffset + x) & 0xFF;
                    if (luma >= dynamicThreshold) {
                        // Confirm local peak vs neighbors
                        int up = buffer.get((y - GRID_STEP) * rowStride + x) & 0xFF;
                        int down = buffer.get((y + GRID_STEP) * rowStride + x) & 0xFF;
                        int left = buffer.get(rowOffset + (x - GRID_STEP)) & 0xFF;
                        int right = buffer.get(rowOffset + (x + GRID_STEP)) & 0xFF;
                        if (luma >= up && luma >= down && luma >= left && luma >= right) {
                            spots.add(mapToDisplayNormalized(x, y, width, height, rotation));
                        }
                    }
                }
            }
            listener.onBrightSpotsDetected(spots);
        } finally {
            image.close();
        }
    }

    private static PointF mapToDisplayNormalized(int x, int y, int w, int h, int rotationDegrees) {
        float nx = (float) x / w;
        float ny = (float) y / h;
        switch (rotationDegrees) {
            case 90:
                return new PointF(1.0f - ny, nx);
            case 180:
                return new PointF(1.0f - nx, 1.0f - ny);
            case 270:
                return new PointF(ny, 1.0f - nx);
            default:
                return new PointF(nx, ny);
        }
    }
}
