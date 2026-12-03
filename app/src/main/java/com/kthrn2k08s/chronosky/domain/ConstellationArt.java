package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Pure-Java model of a constellation's illustrated SVG silhouette artwork anchored
 * by two J2000 reference stars and corresponding local normalized artwork coordinates.
 */
public final class ConstellationArt {

    private final String abbreviation;
    private final double anchor1RaHours;
    private final double anchor1DecDeg;
    private final double anchor2RaHours;
    private final double anchor2DecDeg;
    private final float localX1;
    private final float localY1;
    private final float localX2;
    private final float localY2;
    private final String svgPath;

    private double anchor1AzimuthDeg;
    private double anchor1ElevationDeg;
    private double anchor2AzimuthDeg;
    private double anchor2ElevationDeg;

    public ConstellationArt(
            String abbreviation,
            double anchor1RaHours,
            double anchor1DecDeg,
            double anchor2RaHours,
            double anchor2DecDeg,
            float localX1,
            float localY1,
            float localX2,
            float localY2,
            String svgPath
    ) {
        this.abbreviation = abbreviation;
        this.anchor1RaHours = anchor1RaHours;
        this.anchor1DecDeg = anchor1DecDeg;
        this.anchor2RaHours = anchor2RaHours;
        this.anchor2DecDeg = anchor2DecDeg;
        this.localX1 = localX1;
        this.localY1 = localY1;
        this.localX2 = localX2;
        this.localY2 = localY2;
        this.svgPath = svgPath;
    }

    public void updateAnchorHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            long utcMillis
    ) {
        double[] azEl1 = AstronomicalConverter.equatorialToHorizontal(
                anchor1RaHours, anchor1DecDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        this.anchor1AzimuthDeg = azEl1[0];
        this.anchor1ElevationDeg = azEl1[1];

        double[] azEl2 = AstronomicalConverter.equatorialToHorizontal(
                anchor2RaHours, anchor2DecDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        this.anchor2AzimuthDeg = azEl2[0];
        this.anchor2ElevationDeg = azEl2[1];
    }

    public String getAbbreviation() {
        return abbreviation;
    }

    public float getLocalX1() {
        return localX1;
    }

    public float getLocalY1() {
        return localY1;
    }

    public float getLocalX2() {
        return localX2;
    }

    public float getLocalY2() {
        return localY2;
    }

    public String getSvgPath() {
        return svgPath;
    }

    public double getAnchor1AzimuthDeg() {
        return anchor1AzimuthDeg;
    }

    public double getAnchor1ElevationDeg() {
        return anchor1ElevationDeg;
    }

    public double getAnchor2AzimuthDeg() {
        return anchor2AzimuthDeg;
    }

    public double getAnchor2ElevationDeg() {
        return anchor2ElevationDeg;
    }
}
