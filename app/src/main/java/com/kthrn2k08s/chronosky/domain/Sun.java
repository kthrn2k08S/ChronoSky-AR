package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.SolarSystemCalculator;

/**
 * Concrete celestial body representing the Sun, computed offline via Julian Date ephemeris.
 * Drives day/twilight/night dome shading transitions and renders along the ecliptic.
 */
public class Sun extends CelestialBody {

    private double raHours;
    private double decDeg;
    private double eclipticLonDeg;
    private double distanceAu;

    public Sun() {
        super(
                "sun_sol",
                "Sun (Sol)",
                -26.74,
                "Our G2V main-sequence star. Its apparent elevation relative to your horizon governs astronomical twilight and daytime sky dome scattering."
        );
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.SUN;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        SolarSystemCalculator.SolarEphemeris ephem = SolarSystemCalculator.computeSunEphemeris(
                observerLatDeg, observerLonDeg, utcMillis
        );
        this.raHours = ephem.raHours;
        this.decDeg = ephem.decDeg;
        this.eclipticLonDeg = ephem.eclipticLonDeg;
        this.distanceAu = ephem.distanceAu;
        setHorizontalCoordinates(ephem.azimuthDeg, ephem.elevationDeg);
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }

    public double getEclipticLonDeg() {
        return eclipticLonDeg;
    }

    public double getDistanceAu() {
        return distanceAu;
    }
}
