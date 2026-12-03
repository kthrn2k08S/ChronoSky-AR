package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

/**
 * Concrete celestial body representing a cataloged Deep Sky Object (Messier/NGC/IC
 * galaxy, nebula, open cluster, globular cluster, or supernova remnant).
 */
public class Dso extends CelestialBody {

    private final String designation;
    private final String dsoType;
    private final double raHours;
    private final double decDeg;
    private final double sizeArcmin;

    public Dso(
            String id,
            String name,
            String designation,
            String dsoType,
            double raHours,
            double decDeg,
            double magnitude,
            double sizeArcmin,
            String description
    ) {
        super(id, name, magnitude, description);
        this.designation = designation != null ? designation : name;
        this.dsoType = dsoType != null ? dsoType : "dso";
        this.raHours = raHours;
        this.decDeg = decDeg;
        this.sizeArcmin = sizeArcmin;
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.DSO;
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

    public String getDsoType() {
        return dsoType;
    }

    public double getRaHours() {
        return raHours;
    }

    public double getDecDeg() {
        return decDeg;
    }

    public double getSizeArcmin() {
        return sizeArcmin;
    }

    public boolean isGalaxy() {
        return "gx".equals(dsoType)
                || "s".equals(dsoType)
                || "e".equals(dsoType)
                || "i".equals(dsoType)
                || "sd".equals(dsoType);
    }

    public String getHumanTypeLabel() {
        switch (dsoType) {
            case "gx":
            case "s":
                return "Spiral Galaxy";
            case "e":
                return "Elliptical Galaxy";
            case "i":
                return "Irregular Galaxy";
            case "sd":
                return "Dwarf Galaxy";
            case "gc":
                return "Globular Cluster";
            case "oc":
                return "Open Cluster";
            case "pn":
                return "Planetary Nebula";
            case "snr":
                return "Supernova Remnant";
            case "rn":
                return "Reflection Nebula";
            case "en":
            case "sfr":
            case "bn":
                return "Diffuse Nebula";
            default:
                return "Deep Sky Object";
        }
    }
}
