package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Pure-Java model of a Stellarium Western constellation PNG illustration anchored by
 * 3 Hipparcos (HIP) reference stars for affine/perspective Matrix.setPolyToPoly warping.
 */
public final class ConstellationArt {

    public static final class Anchor {
        private final int hipId;
        private final float imageX;
        private final float imageY;
        private final double raHours;
        private final double decDeg;
        private double azimuthDeg;
        private double elevationDeg;

        public Anchor(int hipId, float imageX, float imageY, double raHours, double decDeg) {
            this.hipId = hipId;
            this.imageX = imageX;
            this.imageY = imageY;
            this.raHours = raHours;
            this.decDeg = decDeg;
        }

        void updateHorizontal(double observerLatDeg, double observerLonDeg, long utcMillis) {
            double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                    raHours, decDeg, observerLatDeg, observerLonDeg, utcMillis
            );
            this.azimuthDeg = azEl[0];
            this.elevationDeg = azEl[1];
        }

        public int getHipId() {
            return hipId;
        }

        public float getImageX() {
            return imageX;
        }

        public float getImageY() {
            return imageY;
        }

        public double getAzimuthDeg() {
            return azimuthDeg;
        }

        public double getElevationDeg() {
            return elevationDeg;
        }
    }

    private final String assetPath;
    private final int imageWidth;
    private final int imageHeight;
    private final Anchor anchor1;
    private final Anchor anchor2;
    private final Anchor anchor3;

    public ConstellationArt(
            String assetPath,
            int imageWidth,
            int imageHeight,
            Anchor anchor1,
            Anchor anchor2,
            Anchor anchor3
    ) {
        this.assetPath = assetPath;
        this.imageWidth = imageWidth;
        this.imageHeight = imageHeight;
        this.anchor1 = anchor1;
        this.anchor2 = anchor2;
        this.anchor3 = anchor3;
    }

    public void updateAnchorHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            long utcMillis
    ) {
        anchor1.updateHorizontal(observerLatDeg, observerLonDeg, utcMillis);
        anchor2.updateHorizontal(observerLatDeg, observerLonDeg, utcMillis);
        anchor3.updateHorizontal(observerLatDeg, observerLonDeg, utcMillis);
    }

    public String getAssetPath() {
        return assetPath;
    }

    public int getImageWidth() {
        return imageWidth;
    }

    public int getImageHeight() {
        return imageHeight;
    }

    public Anchor getAnchor1() {
        return anchor1;
    }

    public Anchor getAnchor2() {
        return anchor2;
    }

    public Anchor getAnchor3() {
        return anchor3;
    }
}
