package com.kthrn2k08s.chronosky.domain;

import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

import java.util.Collections;
import java.util.List;

/**
 * Concrete celestial body representing an IAU constellation composed of asterism nodes,
 * star-pair edges, and optional illustrated vector artwork anchored by 2 reference stars.
 */
public class Constellation extends CelestialBody {

    public static final class Node {
        private final String id;
        private final double raHours;
        private final double decDeg;
        private double azimuthDeg;
        private double elevationDeg;

        public Node(String id, double raHours, double decDeg) {
            this.id = id;
            this.raHours = raHours;
            this.decDeg = decDeg;
        }

        public String getId() {
            return id;
        }

        public double getRaHours() {
            return raHours;
        }

        public double getDecDeg() {
            return decDeg;
        }

        public double getAzimuthDeg() {
            return azimuthDeg;
        }

        public double getElevationDeg() {
            return elevationDeg;
        }

        void setHorizontal(double azimuthDeg, double elevationDeg) {
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
        }
    }

    public static final class Edge {
        private final int fromIndex;
        private final int toIndex;

        public Edge(int fromIndex, int toIndex) {
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }

        public int getFromIndex() {
            return fromIndex;
        }

        public int getToIndex() {
            return toIndex;
        }
    }

    private final String abbreviation;
    private final double centerRaHours;
    private final double centerDecDeg;
    private final List<Node> nodes;
    private final List<Edge> edges;
    private final List<Node> boundary;
    private final ConstellationArt artwork;

    public Constellation(
            String id,
            String name,
            String abbreviation,
            double centerRaHours,
            double centerDecDeg,
            double magnitude,
            String mythology,
            List<Node> nodes,
            List<Edge> edges,
            List<Node> boundary
    ) {
        this(id, name, abbreviation, centerRaHours, centerDecDeg, magnitude, mythology, nodes, edges, boundary, null);
    }

    public Constellation(
            String id,
            String name,
            String abbreviation,
            double centerRaHours,
            double centerDecDeg,
            double magnitude,
            String mythology,
            List<Node> nodes,
            List<Edge> edges,
            List<Node> boundary,
            ConstellationArt artwork
    ) {
        super(id, name, magnitude, mythology);
        this.abbreviation = abbreviation;
        this.centerRaHours = centerRaHours;
        this.centerDecDeg = centerDecDeg;
        this.nodes = Collections.unmodifiableList(nodes);
        this.edges = Collections.unmodifiableList(edges);
        this.boundary = Collections.unmodifiableList(boundary);
        this.artwork = artwork;
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.CONSTELLATION;
    }

    @Override
    public void updateHorizontalCoordinates(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double[] centerAzEl = AstronomicalConverter.equatorialToHorizontal(
                centerRaHours, centerDecDeg, observerLatDeg, observerLonDeg, utcMillis
        );
        setHorizontalCoordinates(centerAzEl[0], centerAzEl[1]);

        for (Node node : nodes) {
            double[] nodeAzEl = AstronomicalConverter.equatorialToHorizontal(
                    node.getRaHours(), node.getDecDeg(), observerLatDeg, observerLonDeg, utcMillis
            );
            node.setHorizontal(nodeAzEl[0], nodeAzEl[1]);
        }

        for (Node bNode : boundary) {
            double[] bAzEl = AstronomicalConverter.equatorialToHorizontal(
                    bNode.getRaHours(), bNode.getDecDeg(), observerLatDeg, observerLonDeg, utcMillis
            );
            bNode.setHorizontal(bAzEl[0], bAzEl[1]);
        }

        if (artwork != null) {
            artwork.updateAnchorHorizontalCoordinates(observerLatDeg, observerLonDeg, utcMillis);
        }
    }

    public String getAbbreviation() {
        return abbreviation;
    }

    public double getCenterRaHours() {
        return centerRaHours;
    }

    public double getCenterDecDeg() {
        return centerDecDeg;
    }

    public List<Node> getNodes() {
        return nodes;
    }

    public List<Edge> getEdges() {
        return edges;
    }

    public List<Node> getBoundary() {
        return boundary;
    }

    public ConstellationArt getArtwork() {
        return artwork;
    }
}
