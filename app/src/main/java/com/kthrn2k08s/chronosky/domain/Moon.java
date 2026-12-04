package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.SolarSystemCalculator;

/**
 * Concrete celestial body representing Earth's Moon computed offline via topocentric
 * lunar ephemeris, tracking exact elongation, waxing/waning phase classification, and
 * observer-zenith bright-limb tilt.
 */
public class Moon extends CelestialBody {

    private double raHours;
    private double decDeg;
    private double distanceKm = 384400.0;
    private double elongationDeg;
    private double illuminationPercent;
    private boolean waxing = true;
    private String phaseName = "Waxing Crescent";
    private double brightLimbAngleFromZenithDeg;
    private double sunAzimuthDeg;
    private double sunElevationDeg;

    public Moon() {
        super(
                "moon_luna",
                "Moon",
                -12.74,
                "Earth's natural satellite, orbiting every 27.32 days sidereally and cycling through phases every 29.53 days."
        );
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.MOON;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        SolarSystemCalculator.LunarEphemeris ephem = SolarSystemCalculator.computeMoonEphemeris(
                observerLatDeg, observerLonDeg, observerAltMeters, utcMillis
        );
        this.raHours = ephem.raHours;
        this.decDeg = ephem.decDeg;
        this.distanceKm = ephem.distanceKm;
        this.elongationDeg = ephem.elongationDeg;
        this.illuminationPercent = ephem.illuminationPercent;
        this.waxing = ephem.waxing;
        this.phaseName = ephem.phaseName;
        this.brightLimbAngleFromZenithDeg = ephem.brightLimbAngleFromZenithDeg;
        this.sunAzimuthDeg = ephem.sunAzimuthDeg;
        this.sunElevationDeg = ephem.sunElevationDeg;
        double dynamicMag = -2.5 - 10.24 * (illuminationPercent / 100.0);
        setMagnitude(dynamicMag);
        setHorizontalCoordinates(ephem.azimuthDeg, ephem.elevationDeg);
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }

    public double getDistanceKm() {
        return distanceKm;
    }

    public double getElongationDeg() {
        return elongationDeg;
    }

    public double getIlluminationPercent() {
        return illuminationPercent;
    }

    public boolean isWaxing() {
        return waxing;
    }

    public String getPhaseName() {
        return phaseName;
    }

    public double getBrightLimbAngleFromZenithDeg() {
        return brightLimbAngleFromZenithDeg;
    }

    public double getSunAzimuthDeg() {
        return sunAzimuthDeg;
    }

    public double getSunElevationDeg() {
        return sunElevationDeg;
    }
}
