package com.kthrn2k08s.chronosky.domain;

/**
 * Abstract base class representing any celestial object rendered in ChronoSky AR.
 */
public abstract class CelestialBody {

    public enum BodyType {
        STAR,
        CONSTELLATION,
        DSO,
        SATELLITE,
        PLANET,
        SUN,
        MOON
    }

    private final String id;
    private final String name;
    private double magnitude;
    private final String description;

    // Live computed horizontal coordinates relative to the observer
    private double azimuthDeg;
    private double elevationDeg;
    private boolean visibleAboveHorizon;

    protected CelestialBody(String id, String name, double magnitude, String description) {
        this.id = id;
        this.name = name;
        this.magnitude = magnitude;
        this.description = description;
    }

    public abstract BodyType getBodyType();

    /**
     * Updates horizontal coordinates (azimuth & elevation in degrees) for the given observer
     * location and UTC timestamp.
     */
    public abstract void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    );

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public double getMagnitude() {
        return magnitude;
    }

    protected void setMagnitude(double magnitude) {
        this.magnitude = magnitude;
    }

    public String getDescription() {
        return description;
    }

    public double getAzimuthDeg() {
        return azimuthDeg;
    }

    public double getElevationDeg() {
        return elevationDeg;
    }

    public boolean isVisibleAboveHorizon() {
        return visibleAboveHorizon;
    }

    protected void setHorizontalCoordinates(double azimuthDeg, double elevationDeg) {
        this.azimuthDeg = ((azimuthDeg % 360.0) + 360.0) % 360.0;
        this.elevationDeg = elevationDeg;
        this.visibleAboveHorizon = elevationDeg > 0.0;
    }
}
