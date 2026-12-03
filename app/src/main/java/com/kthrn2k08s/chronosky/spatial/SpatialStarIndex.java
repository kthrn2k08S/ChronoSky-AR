package com.kthrn2k08s.chronosky.spatial;

import android.content.res.AssetManager;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Memory-efficient binary spatial equatorial quadtree for 118,000+ stars down to magnitude 13.7.
 * Loaded from offline asset {@code star_quadtree.bin} using flat primitive arrays so dynamic LoD
 * frustum queries during pinch-to-zoom run with zero per-frame allocations.
 */
public final class SpatialStarIndex {

    private static final String ASSET_NAME = "star_quadtree.bin";
    private static final int EXPECTED_MAGIC = 0x31515343; // "CSQ1" little-endian

    public static final char[] SPECTRAL_CHARS = {'O', 'B', 'A', 'F', 'G', 'K', 'M'};

    private final int numStars;
    private final int numNodes;

    // Flat star arrays ordered leaf-by-leaf, sorted brightest-first within each leaf
    private final float[] starRaHours;
    private final float[] starDecDeg;
    private final float[] starMag;
    private final byte[] starSpectral;
    private final int[] starHipId;

    // Flat quadtree node arrays
    private final float[] nodeMinRa;
    private final float[] nodeMaxRa;
    private final float[] nodeMinDec;
    private final float[] nodeMaxDec;
    private final float[] nodeMinMag;
    private final int[] nodeChild0;
    private final int[] nodeChild1;
    private final int[] nodeChild2;
    private final int[] nodeChild3;
    private final int[] nodeStarStart;
    private final int[] nodeStarCount;

    private SpatialStarIndex(
            int numStars,
            int numNodes,
            float[] starRaHours,
            float[] starDecDeg,
            float[] starMag,
            byte[] starSpectral,
            int[] starHipId,
            float[] nodeMinRa,
            float[] nodeMaxRa,
            float[] nodeMinDec,
            float[] nodeMaxDec,
            float[] nodeMinMag,
            int[] nodeChild0,
            int[] nodeChild1,
            int[] nodeChild2,
            int[] nodeChild3,
            int[] nodeStarStart,
            int[] nodeStarCount
    ) {
        this.numStars = numStars;
        this.numNodes = numNodes;
        this.starRaHours = starRaHours;
        this.starDecDeg = starDecDeg;
        this.starMag = starMag;
        this.starSpectral = starSpectral;
        this.starHipId = starHipId;
        this.nodeMinRa = nodeMinRa;
        this.nodeMaxRa = nodeMaxRa;
        this.nodeMinDec = nodeMinDec;
        this.nodeMaxDec = nodeMaxDec;
        this.nodeMinMag = nodeMinMag;
        this.nodeChild0 = nodeChild0;
        this.nodeChild1 = nodeChild1;
        this.nodeChild2 = nodeChild2;
        this.nodeChild3 = nodeChild3;
        this.nodeStarStart = nodeStarStart;
        this.nodeStarCount = nodeStarCount;
    }

    public static SpatialStarIndex loadFromAssets(AssetManager assets) throws IOException {
        try (InputStream raw = new BufferedInputStream(assets.open(ASSET_NAME), 65536)) {
            return loadFromStream(raw);
        }
    }

    public static SpatialStarIndex loadFromStream(InputStream raw) throws IOException {
        byte[] bytes = readAllBytes(raw);
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);

        int magic = buf.getInt();
        if (magic != EXPECTED_MAGIC) {
            throw new IOException("Invalid star_quadtree.bin magic: 0x" + Integer.toHexString(magic));
        }
        int version = buf.getInt();
        if (version != 1) {
            throw new IOException("Unsupported star_quadtree.bin version: " + version);
        }
        int numStars = buf.getInt();
        int numNodes = buf.getInt();
        /* maxDepth = */ buf.getInt();

        float[] starRaHours = new float[numStars];
        float[] starDecDeg = new float[numStars];
        float[] starMag = new float[numStars];
        byte[] starSpectral = new byte[numStars];
        int[] starHipId = new int[numStars];

        for (int i = 0; i < numStars; i++) {
            starRaHours[i] = buf.getFloat();
        }
        for (int i = 0; i < numStars; i++) {
            starDecDeg[i] = buf.getFloat();
        }
        for (int i = 0; i < numStars; i++) {
            starMag[i] = buf.getFloat();
        }
        buf.get(starSpectral, 0, numStars);
        for (int i = 0; i < numStars; i++) {
            starHipId[i] = buf.getInt();
        }

        float[] nodeMinRa = new float[numNodes];
        float[] nodeMaxRa = new float[numNodes];
        float[] nodeMinDec = new float[numNodes];
        float[] nodeMaxDec = new float[numNodes];
        float[] nodeMinMag = new float[numNodes];
        int[] nodeChild0 = new int[numNodes];
        int[] nodeChild1 = new int[numNodes];
        int[] nodeChild2 = new int[numNodes];
        int[] nodeChild3 = new int[numNodes];
        int[] nodeStarStart = new int[numNodes];
        int[] nodeStarCount = new int[numNodes];

        for (int i = 0; i < numNodes; i++) {
            nodeMinRa[i] = buf.getFloat();
            nodeMaxRa[i] = buf.getFloat();
            nodeMinDec[i] = buf.getFloat();
            nodeMaxDec[i] = buf.getFloat();
            nodeMinMag[i] = buf.getFloat();
            nodeChild0[i] = buf.getInt();
            nodeChild1[i] = buf.getInt();
            nodeChild2[i] = buf.getInt();
            nodeChild3[i] = buf.getInt();
            nodeStarStart[i] = buf.getInt();
            nodeStarCount[i] = buf.getInt();
        }

        return new SpatialStarIndex(
                numStars, numNodes,
                starRaHours, starDecDeg, starMag, starSpectral, starHipId,
                nodeMinRa, nodeMaxRa, nodeMinDec, nodeMaxDec, nodeMinMag,
                nodeChild0, nodeChild1, nodeChild2, nodeChild3,
                nodeStarStart, nodeStarCount
        );
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        DataInputStream dis = new DataInputStream(is);
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(2100000);
        byte[] tmp = new byte[32768];
        int n;
        while ((n = dis.read(tmp)) != -1) {
            baos.write(tmp, 0, n);
        }
        return baos.toByteArray();
    }

    /**
     * Queries the spatial quadtree for stars within {@code radiusDeg} of ({@code centerRaHours},
     * {@code centerDecDeg}) brighter than or equal to {@code maxMag}, appending up to
     * {@code maxResults} indices into {@code outIndices}.
     *
     * @return Number of star indices written to {@code outIndices}
     */
    public int queryCone(
            double centerRaHours,
            double centerDecDeg,
            double radiusDeg,
            double maxMag,
            int[] outIndices,
            int maxResults
    ) {
        if (numNodes == 0 || outIndices == null || maxResults <= 0) {
            return 0;
        }
        double centerRaDeg = ((centerRaHours * 15.0) % 360.0 + 360.0) % 360.0;
        return queryNode(0, centerRaDeg, centerDecDeg, radiusDeg, maxMag, outIndices, 0, maxResults);
    }

    private int queryNode(
            int nodeIdx,
            double centerRaDeg,
            double centerDecDeg,
            double radiusDeg,
            double maxMag,
            int[] outIndices,
            int count,
            int maxResults
    ) {
        if (nodeIdx < 0 || nodeIdx >= numNodes || count >= maxResults) {
            return count;
        }
        if (nodeMinMag[nodeIdx] > maxMag) {
            return count;
        }
        if (!intersectsCone(nodeIdx, centerRaDeg, centerDecDeg, radiusDeg)) {
            return count;
        }

        int c0 = nodeChild0[nodeIdx];
        if (c0 == -1) {
            int start = nodeStarStart[nodeIdx];
            int end = start + nodeStarCount[nodeIdx];
            for (int i = start; i < end && count < maxResults; i++) {
                if (starMag[i] > maxMag) {
                    // Stars in each leaf are sorted brightest-first
                    break;
                }
                outIndices[count++] = i;
            }
            return count;
        }

        count = queryNode(c0, centerRaDeg, centerDecDeg, radiusDeg, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild1[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild2[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild3[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, maxMag, outIndices, count, maxResults);
        return count;
    }

    private boolean intersectsCone(
            int nodeIdx,
            double centerRaDeg,
            double centerDecDeg,
            double radiusDeg
    ) {
        double minDec = nodeMinDec[nodeIdx];
        double maxDec = nodeMaxDec[nodeIdx];
        double clampedDec = Math.max(minDec, Math.min(maxDec, centerDecDeg));
        if (Math.abs(centerDecDeg - clampedDec) > radiusDeg) {
            return false;
        }

        // Near either celestial pole all RA meridians converge
        if (Math.abs(centerDecDeg) + radiusDeg >= 87.5) {
            return true;
        }

        double minRaDeg = nodeMinRa[nodeIdx] * 15.0;
        double maxRaDeg = nodeMaxRa[nodeIdx] * 15.0;
        double midRaDeg = 0.5 * (minRaDeg + maxRaDeg);
        double halfWidthDeg = 0.5 * (maxRaDeg - minRaDeg);

        double deltaRa = Math.abs(centerRaDeg - midRaDeg);
        if (deltaRa > 180.0) {
            deltaRa = 360.0 - deltaRa;
        }
        double raMarginDeg = Math.max(0.0, deltaRa - halfWidthDeg);
        double maxAbsDec = Math.max(Math.abs(minDec), Math.abs(maxDec));
        double minCosDec = Math.max(0.04, Math.cos(Math.toRadians(maxAbsDec)));
        return (raMarginDeg * minCosDec) <= (radiusDeg * 1.15);
    }

    public int getNumStars() {
        return numStars;
    }

    public float getStarRaHours(int index) {
        return starRaHours[index];
    }

    public float getStarDecDeg(int index) {
        return starDecDeg[index];
    }

    public float getStarMagnitude(int index) {
        return starMag[index];
    }

    public byte getStarSpectralCode(int index) {
        return starSpectral[index];
    }

    public int getStarHipId(int index) {
        return starHipId[index];
    }
}
