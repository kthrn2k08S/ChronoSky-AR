package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Concrete celestial body representing a Solar System planet (Mercury, Venus, Mars, Jupiter, Saturn).
 * Computes real-time geocentric RA/Dec and topocentric Azimuth/Elevation from J2000 Keplerian
 * heliocentric orbital elements relative to Earth's live orbital position.
 */
public class Planet extends CelestialBody {

    private static final double J2000_JULIAN_DATE = 2451545.0;

    // Earth J2000 orbital elements
    private static final double EARTH_A_AU = 1.000000;
    private static final double EARTH_E = 0.016709;
    private static final double EARTH_W_DEG = 282.9404;
    private static final double EARTH_M0_DEG = 356.0470;
    private static final double EARTH_N_DEG_PER_DAY = 0.9856002585;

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
        double daysSinceJ2000 = AstronomicalConverter.toJulianDate(utcMillis) - J2000_JULIAN_DATE;

        // 1. Earth heliocentric ecliptic rectangular coordinates (AU)
        double earthM = Math.toRadians(normalizeDeg(EARTH_M0_DEG + EARTH_N_DEG_PER_DAY * daysSinceJ2000));
        double earthE = solveKepler(earthM, EARTH_E);
        double earthXv = EARTH_A_AU * (Math.cos(earthE) - EARTH_E);
        double earthYv = EARTH_A_AU * (Math.sqrt(1.0 - EARTH_E * EARTH_E) * Math.sin(earthE));
        double earthV = Math.atan2(earthYv, earthXv);
        double earthR = Math.hypot(earthXv, earthYv);
        double earthLon = earthV + Math.toRadians(EARTH_W_DEG);
        double xe = earthR * Math.cos(earthLon);
        double ye = earthR * Math.sin(earthLon);

        // 2. Target planet heliocentric ecliptic rectangular coordinates (AU)
        double mRad = Math.toRadians(normalizeDeg(meanAnomalyAtJ2000Deg + meanMotionDegPerDay * daysSinceJ2000));
        double eccAnom = solveKepler(mRad, eccentricity);
        double xv = semiMajorAxisAu * (Math.cos(eccAnom) - eccentricity);
        double yv = semiMajorAxisAu * (Math.sqrt(1.0 - eccentricity * eccentricity) * Math.sin(eccAnom));
        double v = Math.atan2(yv, xv);
        double r = Math.hypot(xv, yv);

        double nodeRad = Math.toRadians(ascendingNodeDeg);
        double wRad = Math.toRadians(argPerihelionDeg);
        double incRad = Math.toRadians(inclinationDeg);

        double u = v + wRad;
        double cosNode = Math.cos(nodeRad);
        double sinNode = Math.sin(nodeRad);
        double cosU = Math.cos(u);
        double sinU = Math.sin(u);
        double cosInc = Math.cos(incRad);
        double sinInc = Math.sin(incRad);

        double xh = r * (cosNode * cosU - sinNode * sinU * cosInc);
        double yh = r * (sinNode * cosU + cosNode * sinU * cosInc);
        double zh = r * (sinU * sinInc);

        // 3. Geocentric ecliptic coordinates (AU)
        double xg = xh - xe;
        double yg = yh - ye;
        double zg = zh;
        this.distanceAu = Math.sqrt(xg * xg + yg * yg + zg * zg);

        // 4. Rotate geocentric ecliptic -> geocentric equatorial using obliquity of the ecliptic
        double obliquityRad = Math.toRadians(23.4393 - 3.563e-7 * daysSinceJ2000);
        double cosEps = Math.cos(obliquityRad);
        double sinEps = Math.sin(obliquityRad);

        double xEq = xg;
        double yEq = yg * cosEps - zg * sinEps;
        double zEq = yg * sinEps + zg * cosEps;

        double raRad = Math.atan2(yEq, xEq);
        double decRad = Math.atan2(zEq, Math.hypot(xEq, yEq));

        this.raHours = normalizeDeg(Math.toDegrees(raRad)) / 15.0;
        this.decDeg = Math.toDegrees(decRad);

        double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                raHours, decDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        setHorizontalCoordinates(azEl[0], azEl[1]);
    }

    private static double solveKepler(double mRad, double e) {
        double E = mRad + e * Math.sin(mRad) * (1.0 + e * Math.cos(mRad));
        for (int i = 0; i < 10; i++) {
            double f = E - e * Math.sin(E) - mRad;
            double fp = 1.0 - e * Math.cos(E);
            double d = f / fp;
            E -= d;
            if (Math.abs(d) < 1e-9) {
                break;
            }
        }
        return E;
    }

    private static double normalizeDeg(double deg) {
        double res = deg % 360.0;
        return res < 0.0 ? res + 360.0 : res;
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
