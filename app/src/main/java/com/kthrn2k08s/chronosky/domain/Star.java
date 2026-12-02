package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Concrete celestial body representing a cataloged star with J2000 equatorial coordinates.
 */
public class Star extends CelestialBody {

    private final String designation;
    private final double raHours;
    private final double decDeg;
    private final String spectralType;
    private final double distanceLightYears;
    private final String constellation;

    public Star(
            String id,
            String name,
            String designation,
            double raHours,
            double decDeg,
            double magnitude,
            String spectralType,
            double distanceLightYears,
            String constellation,
            String description
    ) {
        super(id, name, magnitude, description);
        this.designation = designation;
        this.raHours = raHours;
        this.decDeg = decDeg;
        this.spectralType = spectralType;
        this.distanceLightYears = distanceLightYears;
        this.constellation = constellation;
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.STAR;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                raHours, decDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        setHorizontalCoordinates(azEl[0], azEl[1]);
    }

    public String getDesignation() {
        return designation;
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }

    public String getSpectralType() {
        return spectralType;
    }

    public double getDistanceLightYears() {
        return distanceLightYears;
    }

    public String getConstellation() {
        return constellation;
    }
}
