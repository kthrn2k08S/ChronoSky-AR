package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Concrete celestial body representing Earth's Moon computed offline via Julian Date lunar ephemeris.
 */
public class Moon extends CelestialBody {

    private static final double J2000_JULIAN_DATE = 2451545.0;

    private double raHours;
    private double decDeg;
    private double illuminationPercent;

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
        double d = AstronomicalConverter.toJulianDate(utcMillis) - J2000_JULIAN_DATE;

        // Mean orbital elements of the Moon
        double l0 = normalizeDeg(218.316 + 13.176396 * d);
        double m = Math.toRadians(normalizeDeg(134.963 + 13.064993 * d));
        double f = Math.toRadians(normalizeDeg(93.272 + 13.229350 * d));

        double eclLonDeg = l0 + 6.289 * Math.sin(m);
        double eclLatDeg = 5.128 * Math.sin(f);

        double eclLonRad = Math.toRadians(eclLonDeg);
        double eclLatRad = Math.toRadians(eclLatDeg);
        double epsRad = Math.toRadians(23.439 - 0.0000004 * d);

        double sinDec = Math.sin(eclLatRad) * Math.cos(epsRad)
                + Math.cos(eclLatRad) * Math.sin(epsRad) * Math.sin(eclLonRad);
        double decRad = Math.asin(Math.max(-1.0, Math.min(1.0, sinDec)));

        double y = Math.sin(eclLonRad) * Math.cos(epsRad) - Math.tan(eclLatRad) * Math.sin(epsRad);
        double x = Math.cos(eclLonRad);
        this.raHours = normalizeDeg(Math.toDegrees(Math.atan2(y, x))) / 15.0;
        this.decDeg = Math.toDegrees(decRad);

        // Approximate illuminated fraction from Sun-Moon elongation
        double[] sunEq = AstronomicalConverter.computeSunEquatorial(utcMillis);
        double elongationDeg = Math.abs(normalizeDeg(eclLonDeg) - sunEq[2]);
        this.illuminationPercent = 50.0 * (1.0 - Math.cos(Math.toRadians(elongationDeg)));

        double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                raHours, decDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        setHorizontalCoordinates(azEl[0], azEl[1]);
    }

    private static double normalizeDeg(double deg) {
        double r = deg % 360.0;
        return r < 0.0 ? r + 360.0 : r;
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }

    public double getIlluminationPercent() {
        return illuminationPercent;
    }
}
