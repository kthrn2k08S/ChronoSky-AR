package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.SolarSystemCalculator;

/**
 * Concrete celestial body representing a Solar System planet (Mercury through Neptune).
 * Computes real-time topocentric RA/Dec, dynamic apparent visual magnitude, and Azimuth/Elevation
 * from J2000 Keplerian heliocentric orbital elements via {@link SolarSystemCalculator}.
 */
public class Planet extends CelestialBody {

    private final String colorHex;
    private final int diameterKm;
    private final double orbitalPeriodDays;
    private final int moonsCount;
    private final int meanTempC;
    private final double semiMajorAxisAu;
    private final double eccentricity;
    private final double inclinationDeg;
    private final double ascendingNodeDeg;
    private final double argPerihelionDeg;
    private final double meanAnomalyAtJ2000Deg;
    private final double meanMotionDegPerDay;
    private final double baseMagnitude;

    private double distanceAu;
    private double raHours;
    private double decDeg;

    public Planet(
            String id,
            String name,
            double magnitude,
            String colorHex,
            int diameterKm,
            double orbitalPeriodDays,
            int moonsCount,
            int meanTempC,
            double semiMajorAxisAu,
            double eccentricity,
            double inclinationDeg,
            double ascendingNodeDeg,
            double argPerihelionDeg,
            double meanAnomalyAtJ2000Deg,
            double meanMotionDegPerDay,
            String description
    ) {
        super(id, name, magnitude, description);
        this.baseMagnitude = magnitude;
        this.colorHex = colorHex;
        this.diameterKm = diameterKm;
        this.orbitalPeriodDays = orbitalPeriodDays;
        this.moonsCount = moonsCount;
        this.meanTempC = meanTempC;
        this.semiMajorAxisAu = semiMajorAxisAu;
        this.eccentricity = eccentricity;
        this.inclinationDeg = inclinationDeg;
        this.ascendingNodeDeg = ascendingNodeDeg;
        this.argPerihelionDeg = argPerihelionDeg;
        this.meanAnomalyAtJ2000Deg = meanAnomalyAtJ2000Deg;
        this.meanMotionDegPerDay = meanMotionDegPerDay;
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.PLANET;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        SolarSystemCalculator.PlanetEphemeris ephem = SolarSystemCalculator.computePlanetEphemeris(
                getId(),
                semiMajorAxisAu,
                eccentricity,
                inclinationDeg,
                ascendingNodeDeg,
                argPerihelionDeg,
                meanAnomalyAtJ2000Deg,
                meanMotionDegPerDay,
                baseMagnitude,
                observerLatDeg,
                observerLonDeg,
                observerAltMeters,
                utcMillis
        );
        this.distanceAu = ephem.distanceAu;
        this.raHours = ephem.raHours;
        this.decDeg = ephem.decDeg;
        setMagnitude(ephem.apparentMagnitude);
        setHorizontalCoordinates(ephem.azimuthDeg, ephem.elevationDeg);
    }

    public String getColorHex() {
        return colorHex;
    }

    public int getDiameterKm() {
        return diameterKm;
    }

    public double getOrbitalPeriodDays() {
        return orbitalPeriodDays;
    }

    public int getMoonsCount() {
        return moonsCount;
    }

    public int getMeanTempC() {
        return meanTempC;
    }

    public double getSemiMajorAxisAu() {
        return semiMajorAxisAu;
    }

    public double getDistanceAu() {
        return distanceAu;
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }
}
