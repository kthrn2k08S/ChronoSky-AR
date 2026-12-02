package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Concrete celestial body representing an Earth-orbiting satellite.
 * Computes real-time topocentric Azimuth, Elevation, Slant Range, and Altitude
 * from Keplerian orbital elements without any mock or static coordinates.
 */
public class Satellite extends CelestialBody {

    private static final double MU_EARTH_KM3_S2 = 398600.4418;
    private static final double EARTH_RADIUS_KM = 6378.137;
    private static final double EARTH_FLATTENING = 1.0 / 298.257223563;
    private static final double EARTH_E2 = EARTH_FLATTENING * (2.0 - EARTH_FLATTENING);
    private static final double J2 = 1.08262668e-3;
    private static final double SECONDS_PER_DAY = 86400.0;

    private final int noradId;
    private final String category;
    private final String agency;
    private final long epochMillis;
    private final double inclinationDeg;
    private final double raanDeg;
    private final double eccentricity;
    private final double argPerigeeDeg;
    private final double meanAnomalyDeg;
    private final double meanMotionRevPerDay;

    private double slantRangeKm;
    private double altitudeKm;
    private double velocityKmS;

    public static final class TrajectoryPoint {
        public final double azimuthDeg;
        public final double elevationDeg;

        public TrajectoryPoint(double azimuthDeg, double elevationDeg) {
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
        }
    }

    public Satellite(
            String id,
            String name,
            int noradId,
            String category,
            String agency,
            double magnitude,
            long epochMillis,
            double inclinationDeg,
            double raanDeg,
            double eccentricity,
            double argPerigeeDeg,
            double meanAnomalyDeg,
            double meanMotionRevPerDay,
            String description
    ) {
        super(id, name, magnitude, description);
        this.noradId = noradId;
        this.category = category;
        this.agency = agency;
        this.epochMillis = epochMillis;
        this.inclinationDeg = inclinationDeg;
        this.raanDeg = raanDeg;
        this.eccentricity = eccentricity;
        this.argPerigeeDeg = argPerigeeDeg;
        this.meanAnomalyDeg = meanAnomalyDeg;
        this.meanMotionRevPerDay = meanMotionRevPerDay;
    }

    /**
     * Parses standard NORAD Two-Line Element (TLE) strings into a Keplerian-propagated Satellite.
     */
    public static Satellite fromTle(
            String id,
            String name,
            int noradId,
            String category,
            String agency,
            double magnitude,
            String tleLine1,
            String tleLine2,
            String description
    ) {
        // Line 1 columns 19-32 (0-based 18..32): YYDDD.DDDDDDDD epoch
        int epochYear2Digit = Integer.parseInt(tleLine1.substring(18, 20).trim());
        int fullYear = epochYear2Digit >= 57 ? 1900 + epochYear2Digit : 2000 + epochYear2Digit;
        double dayOfYear = Double.parseDouble(tleLine1.substring(20, 32).trim());
        Instant yearStart = ZonedDateTime.of(fullYear, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant();
        long epochMillis = yearStart.toEpochMilli() + Math.round((dayOfYear - 1.0) * SECONDS_PER_DAY * 1000.0);

        // Line 2 standard fixed-column fields
        double inclinationDeg = Double.parseDouble(tleLine2.substring(8, 16).trim());
        double raanDeg = Double.parseDouble(tleLine2.substring(17, 25).trim());
        double eccentricity = Double.parseDouble("0." + tleLine2.substring(26, 33).trim());
        double argPerigeeDeg = Double.parseDouble(tleLine2.substring(34, 42).trim());
        double meanAnomalyDeg = Double.parseDouble(tleLine2.substring(43, 51).trim());
        double meanMotionRevPerDay = Double.parseDouble(tleLine2.substring(52, 63).trim());

        return new Satellite(
                id, name, noradId, category, agency, magnitude,
                epochMillis, inclinationDeg, raanDeg, eccentricity,
                argPerigeeDeg, meanAnomalyDeg, meanMotionRevPerDay, description
        );
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.SATELLITE;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double[] result = propagateAt(observerLatDeg, observerLonDeg, observerAltMeters, utcMillis);
        this.slantRangeKm = result[2];
        this.altitudeKm = result[3];
        this.velocityKmS = result[4];
        setHorizontalCoordinates(result[0], result[1]);
    }

    /**
     * Predicts an orbital trajectory arc around the given timestamp without mutating
     * this satellite's current coordinates.
     */
    public List<TrajectoryPoint> predictTrajectory(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long centerUtcMillis
    ) {
        // LEO satellites move fast (~90 min period -> +/- 12 min arc); GEO/IGSO move slowly (+/- 90 min)
        boolean isHighOrbit = meanMotionRevPerDay < 3.0;
        long halfWindowMs = isHighOrbit ? 90L * 60_000L : 12L * 60_000L;
        int steps = 24;
        long stepMs = (halfWindowMs * 2L) / steps;

        List<TrajectoryPoint> arc = new ArrayList<>(steps + 1);
        for (int i = 0; i <= steps; i++) {
            long t = (centerUtcMillis - halfWindowMs) + (i * stepMs);
            double[] pos = propagateAt(observerLatDeg, observerLonDeg, observerAltMeters, t);
            arc.add(new TrajectoryPoint(pos[0], pos[1]));
        }
        return arc;
    }

    /**
     * Pure Keplerian + J2 secular propagation returning [azDeg, elDeg, slantRangeKm, altKm, velKmS].
     */
    public double[] propagateAt(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double dtSeconds = (utcMillis - epochMillis) / 1000.0;

        // Mean motion n in rad/s
        double nRadPerSec = (meanMotionRevPerDay * 2.0 * Math.PI) / SECONDS_PER_DAY;
        // Semi-major axis a in km via Kepler's Third Law: a = (mu / n^2)^(1/3)
        double aKm = Math.cbrt(MU_EARTH_KM3_S2 / (nRadPerSec * nRadPerSec));

        double incRad = Math.toRadians(inclinationDeg);
        double pKm = aKm * (1.0 - eccentricity * eccentricity);

        // First-order J2 secular nodal & apsidal precession rates (rad/s)
        double cosInc = Math.cos(incRad);
        double j2Factor = 1.5 * J2 * Math.pow(EARTH_RADIUS_KM / pKm, 2.0) * nRadPerSec;
        double raanDot = -j2Factor * cosInc;
        double argPerigeeDot = j2Factor * (2.0 - 2.5 * Math.pow(Math.sin(incRad), 2.0));

        double raanRad = Math.toRadians(raanDeg) + raanDot * dtSeconds;
        double argPerigeeRad = Math.toRadians(argPerigeeDeg) + argPerigeeDot * dtSeconds;
        double meanAnomalyRad = normalizeRad(Math.toRadians(meanAnomalyDeg) + nRadPerSec * dtSeconds);

        // Solve Kepler's Equation M = E - e * sin(E) via Newton-Raphson
        double eccentricAnomaly = solveKepler(meanAnomalyRad, eccentricity);

        // True anomaly nu
        double sinE = Math.sin(eccentricAnomaly);
        double cosE = Math.cos(eccentricAnomaly);
        double sqrtOneMinusE2 = Math.sqrt(Math.max(0.0, 1.0 - eccentricity * eccentricity));
        double trueAnomaly = Math.atan2(sqrtOneMinusE2 * sinE, cosE - eccentricity);

        // Orbital radius r (km) and vis-viva speed (km/s)
        double rKm = aKm * (1.0 - eccentricity * cosE);
        double velKmS = Math.sqrt(Math.max(0.0, MU_EARTH_KM3_S2 * (2.0 / rKm - 1.0 / aKm)));
        double altKm = rKm - EARTH_RADIUS_KM;

        // Argument of latitude u = omega + nu
        double u = argPerigeeRad + trueAnomaly;
        double cosU = Math.cos(u);
        double sinU = Math.sin(u);
        double cosRaan = Math.cos(raanRad);
        double sinRaan = Math.sin(raanRad);
        double sinInc = Math.sin(incRad);

        // ECI position vector (km)
        double xEci = rKm * (cosRaan * cosU - sinRaan * sinU * cosInc);
        double yEci = rKm * (sinRaan * cosU + cosRaan * sinU * cosInc);
        double zEci = rKm * (sinU * sinInc);

        // Rotate ECI -> ECEF using Greenwich Mean Sidereal Time (GMST)
        double gmstRad = AstronomicalConverter.computeGmstRad(utcMillis);
        double cosGmst = Math.cos(gmstRad);
        double sinGmst = Math.sin(gmstRad);

        double xEcef = cosGmst * xEci + sinGmst * yEci;
        double yEcef = -sinGmst * xEci + cosGmst * yEci;
        double zEcef = zEci;

        // Observer ECEF position (WGS-84)
        double obsLatRad = Math.toRadians(observerLatDeg);
        double obsLonRad = Math.toRadians(observerLonDeg);
        double obsAltKm = observerAltMeters / 1000.0;

        double sinLat = Math.sin(obsLatRad);
        double cosLat = Math.cos(obsLatRad);
        double sinLon = Math.sin(obsLonRad);
        double cosLon = Math.cos(obsLonRad);

        double primeVerticalN = EARTH_RADIUS_KM / Math.sqrt(1.0 - EARTH_E2 * sinLat * sinLat);
        double obsX = (primeVerticalN + obsAltKm) * cosLat * cosLon;
        double obsY = (primeVerticalN + obsAltKm) * cosLat * sinLon;
        double obsZ = (primeVerticalN * (1.0 - EARTH_E2) + obsAltKm) * sinLat;

        // Range vector in ECEF
        double dx = xEcef - obsX;
        double dy = yEcef - obsY;
        double dz = zEcef - obsZ;

        // Transform ECEF range vector to Topocentric East-North-Up (ENU)
        double east = -sinLon * dx + cosLon * dy;
        double north = -sinLat * cosLon * dx - sinLat * sinLon * dy + cosLat * dz;
        double up = cosLat * cosLon * dx + cosLat * sinLon * dy + sinLat * dz;

        double rangeKm = Math.sqrt(east * east + north * north + up * up);
        double azDeg = ((Math.toDegrees(Math.atan2(east, north)) % 360.0) + 360.0) % 360.0;
        double elDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, up / Math.max(1e-6, rangeKm)))));

        return new double[]{azDeg, elDeg, rangeKm, altKm, velKmS};
    }

    private static double solveKepler(double meanAnomalyRad, double ecc) {
        double E = ecc < 0.8 ? meanAnomalyRad : Math.PI;
        for (int i = 0; i < 12; i++) {
            double f = E - ecc * Math.sin(E) - meanAnomalyRad;
            double fPrime = 1.0 - ecc * Math.cos(E);
            double delta = f / fPrime;
            E -= delta;
            if (Math.abs(delta) < 1e-10) {
                break;
            }
        }
        return E;
    }

    private static double normalizeRad(double angle) {
        double twoPi = 2.0 * Math.PI;
        double res = angle % twoPi;
        return res < 0 ? res + twoPi : res;
    }

    public int getNoradId() {
        return noradId;
    }

    public String getCategory() {
        return category;
    }

    public String getAgency() {
        return agency;
    }

    public double getInclinationDeg() {
        return inclinationDeg;
    }

    public double getEccentricity() {
        return eccentricity;
    }

    public double getMeanMotionRevPerDay() {
        return meanMotionRevPerDay;
    }

    public long getEpochMillis() {
        return epochMillis;
    }

    public double getSlantRangeKm() {
        return slantRangeKm;
    }

    public double getAltitudeKm() {
        return altitudeKm;
    }

    public double getVelocityKmS() {
        return velocityKmS;
    }
}
