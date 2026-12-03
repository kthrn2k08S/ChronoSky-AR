package com.kthrn2k08s.chronosky;

import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.ConstellationArt;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;
import com.kthrn2k08s.chronosky.location.GnssTelemetry;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

import org.junit.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AstronomicalMathTest {

    @Test
    public void testPolarisElevationMatchesObserverLatitude() {
        // Polaris (Dec ~ 89.264 deg) should have elevation within ~1 deg of observer latitude
        Star polaris = new Star(
                "star_polaris", "Polaris", "Alpha Ursae Minoris",
                2.5303, 89.2641, 1.98, "F7Ib", 433.0, "Ursa Minor", "North Star"
        );
        double observerLat = 28.6139; // New Delhi latitude
        double observerLon = 77.2090;
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();

        polaris.updateHorizontalCoordinates(observerLat, observerLon, 216.0, utcMillis);

        assertEquals(observerLat, polaris.getElevationDeg(), 1.0);
        assertTrue(polaris.isVisibleAboveHorizon());
    }

    @Test
    public void testKeplerianSatellitePropagationProducesValidOrbit() {
        long epoch = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();
        Satellite iss = new Satellite(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, epoch, 51.6416, 247.4627, 0.0006703, 130.5360,
                325.0288, 15.49815350, "ISS"
        );

        long now = Instant.parse("2026-12-02T12:00:00Z").toEpochMilli();
        iss.updateHorizontalCoordinates(12.9716, 77.5946, 920.0, now);

        // ISS orbital altitude is ~400-430 km and speed ~7.66 km/s
        assertTrue("Altitude should be in LEO range", iss.getAltitudeKm() > 380.0 && iss.getAltitudeKm() < 460.0);
        assertTrue("Velocity should be ~7.66 km/s", iss.getVelocityKmS() > 7.4 && iss.getVelocityKmS() < 7.9);
        assertTrue("Azimuth in [0, 360)", iss.getAzimuthDeg() >= 0.0 && iss.getAzimuthDeg() < 360.0);
        assertTrue("Elevation in [-90, 90]", iss.getElevationDeg() >= -90.0 && iss.getElevationDeg() <= 90.0);
    }

    @Test
    public void testProjectionDirectlyAheadMapsToScreenCenter() {
        // Identity rotation matrix: device +Z points Up (Zenith), -Z points Down (Nadir),
        // +Y points North, +X points East.
        // Rotate 90 deg around X so rear camera (-Z_device) points North (+Y_world) at Horizon (El=0):
        // Row 0 (X_world=East): (1, 0, 0)
        // Row 1 (Y_world=North): (0, 0, -1)
        // Row 2 (Z_world=Up): (0, 1, 0)
        float[] rotLookingNorthHorizon = new float[]{
                1f, 0f, 0f,
                0f, 0f, -1f,
                0f, 1f, 0f
        };
        float[] out = new float[2];
        boolean visible = AstronomicalConverter.projectHorizontalToScreen(
                0.0, 0.0, rotLookingNorthHorizon, 1080, 2400, 60.0, out
        );
        assertTrue(visible);
        assertEquals(540f, out[0], 1.0f);
        assertEquals(1200f, out[1], 1.0f);
    }

    @Test
    public void testSatelliteTrajectoryArcPredictionCountAndBounds() {
        long epoch = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();
        Satellite iss = new Satellite(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, epoch, 51.6416, 247.4627, 0.0006703, 130.5360,
                325.0288, 15.49815350, "ISS"
        );
        long now = Instant.parse("2026-12-02T12:00:00Z").toEpochMilli();
        List<Satellite.TrajectoryPoint> arc = iss.predictTrajectory(28.6139, 77.2090, 216.0, now);

        assertEquals(25, arc.size());
        for (Satellite.TrajectoryPoint pt : arc) {
            assertTrue(pt.azimuthDeg >= 0.0 && pt.azimuthDeg < 360.0);
            assertTrue(pt.elevationDeg >= -90.0 && pt.elevationDeg <= 90.0);
        }
    }

    @Test
    public void testBelowHorizonStarFlaggedForForecastMode() {
        // Canopus (Dec -52.7 deg) is always below horizon from northern high-latitude observer (65 deg N)
        Star canopus = new Star(
                "star_canopus", "Canopus", "Alpha Carinae",
                6.3992, -52.6957, -0.74, "A9II", 310.0, "Carina", "Southern star"
        );
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        canopus.updateHorizontalCoordinates(65.0, 25.0, 10.0, utcMillis);

        assertFalse(canopus.isVisibleAboveHorizon());
        assertTrue(canopus.getElevationDeg() < 0.0);
    }

    @Test
    public void testPlanetHeliocentricToHorizontalProducesValidCoordinates() {
        Planet jupiter = new Planet(
                "planet_jupiter", "Jupiter", -2.4, "#FDBA74", 139820,
                4332.59, 95, -110,
                5.20256, 0.048498, 1.3030, 100.4542, 273.8777,
                19.8950, 0.0830853001, "Jupiter"
        );
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        jupiter.updateHorizontalCoordinates(28.6139, 77.2090, 216.0, utcMillis);

        // Jupiter distance from Earth is roughly between 3.9 and 6.5 AU
        assertTrue(jupiter.getDistanceAu() > 3.9 && jupiter.getDistanceAu() < 6.5);
        assertTrue(jupiter.getAzimuthDeg() >= 0.0 && jupiter.getAzimuthDeg() < 360.0);
        assertTrue(jupiter.getElevationDeg() >= -90.0 && jupiter.getElevationDeg() <= 90.0);

        double[] eclipticPoint = AstronomicalConverter.eclipticToHorizontal(
                90.0, 0.0, 28.6139, 77.2090, utcMillis
        );
        assertTrue(eclipticPoint[0] >= 0.0 && eclipticPoint[0] < 360.0);
    }

    @Test
    public void testActivePositioningConstellationPriority() {
        GnssTelemetry navicTelemetry = new GnssTelemetry(20, 12, 4, 3, 8, 2, 0, 0);
        assertTrue(navicTelemetry.isNavicDetected());
        assertEquals("NavIC 4 • GPS 8", navicTelemetry.formatConciseBadge());
        assertTrue(navicTelemetry.formatDetailedBreakdown().contains("GLONASS      : 2"));

        GnssTelemetry fallbackTelemetry = new GnssTelemetry(18, 10, 0, 0, 6, 4, 3, 0);
        assertFalse(fallbackTelemetry.isNavicDetected());
        assertEquals("No NavIC • GPS 6", fallbackTelemetry.formatConciseBadge());

        GnssTelemetry searchingTelemetry = new GnssTelemetry(0, 0, 0, 0, 0, 0, 0, 0);
        assertEquals("Searching…", searchingTelemetry.formatConciseBadge());

        assertEquals("N", AstronomicalConverter.azimuthToCardinal(0.0));
        assertEquals("SE", AstronomicalConverter.azimuthToCardinal(142.0));
        assertEquals("NW", AstronomicalConverter.azimuthToCardinal(315.0));
        assertEquals("N", AstronomicalConverter.azimuthToCardinal(359.0));
    }

    @Test
    public void testIssTleParsingAndKeplerianPropagation() {
        String tle1 = "1 25544U 98067A   26335.50000000  .00016717  00000-0  30124-3 0  9995";
        String tle2 = "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.49815350484210";
        Satellite iss = Satellite.fromTle(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, tle1, tle2, "ISS"
        );

        assertEquals(51.6416, iss.getInclinationDeg(), 0.0001);
        assertEquals(0.0006703, iss.getEccentricity(), 0.0000001);
        assertEquals(15.49815350, iss.getMeanMotionRevPerDay(), 0.000001);

        long now = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        iss.updateHorizontalCoordinates(28.6139, 77.2090, 216.0, now);
        assertTrue(iss.getAltitudeKm() > 380.0 && iss.getAltitudeKm() < 460.0);
        assertTrue(iss.getVelocityKmS() > 7.4 && iss.getVelocityKmS() < 7.9);
    }

    @Test
    public void testSunEphemerisAndConstellationBoundaryUpdate() {
        Sun sun = new Sun();
        // December 3 solar declination is ~ -22.1 deg, distance ~ 0.9856 AU
        long decUtc = Instant.parse("2026-12-03T06:30:00Z").toEpochMilli();
        sun.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, decUtc);

        assertEquals(-22.1, sun.getDecDeg(), 1.0);
        assertTrue(sun.getDistanceAu() > 0.98 && sun.getDistanceAu() < 0.99);
        assertTrue(sun.isVisibleAboveHorizon()); // Local noon-ish in Chennai

        Constellation tri = new Constellation(
                "const_tri", "Triangulum", "Tri", 2.2, 31.5, 3.0, "The Triangle",
                Arrays.asList(
                        new Constellation.Node("n0", 2.159, 34.987),
                        new Constellation.Node("n1", 1.885, 29.579),
                        new Constellation.Node("n2", 2.289, 33.847)
                ),
                Collections.singletonList(new Constellation.Edge(0, 1)),
                Arrays.asList(
                        new Constellation.Node("b0", 1.8, 28.0),
                        new Constellation.Node("b1", 2.4, 28.0),
                        new Constellation.Node("b2", 2.4, 36.0),
                        new Constellation.Node("b3", 1.8, 36.0)
                )
        );
        tri.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, decUtc);
        assertEquals(4, tri.getBoundary().size());
        assertTrue(tri.getBoundary().get(0).getAzimuthDeg() >= 0.0);
    }

    @Test
    public void testMoonEphemerisAndConstellationArtAnchorUpdate() {
        Moon moon = new Moon();
        long utcMillis = Instant.parse("2026-12-03T12:00:00Z").toEpochMilli();
        moon.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, utcMillis);
        assertTrue(moon.getIlluminationPercent() >= 0.0 && moon.getIlluminationPercent() <= 100.0);
        assertTrue(moon.getAzimuthDeg() >= 0.0 && moon.getAzimuthDeg() < 360.0);

        ConstellationArt art = new ConstellationArt(
                "Ori", 5.9195, 7.4071, 5.2423, -8.2016,
                370f, 260f, 630f, 860f,
                "M 480,140 C 520,120 560,150 550,195 Z"
        );
        art.updateAnchorHorizontalCoordinates(13.0827, 80.2707, utcMillis);
        assertTrue(art.getAnchor1AzimuthDeg() >= 0.0 && art.getAnchor1AzimuthDeg() < 360.0);
        assertTrue(art.getAnchor2AzimuthDeg() >= 0.0 && art.getAnchor2AzimuthDeg() < 360.0);
    }
}
