package com.kthrn2k08s.chronosky.spatial;

import android.content.res.AssetManager;

import androidx.annotation.NonNull;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Memory-efficient binary spatial equatorial quadtree for 500,000+ verified Hipparcos + Tycho-2 stars.
 * Supports fast NIO bulk loading from {@code stars_500k_quadtree.bin} (CSQ2) or legacy
 * {@code star_quadtree.bin} (CSQ1) with zero per-frame allocations during viewport frustum queries.
 */
public final class SpatialStarIndex {

    public static final String ASSET_NAME_500K = "stars_500k_quadtree.bin";
    public static final String ASSET_NAME_LEGACY = "star_quadtree.bin";
    private static final int MAGIC_V1 = 0x31515343; // "CSQ1" little-endian
    private static final int MAGIC_V2 = 0x32515343; // "CSQ2" little-endian

    public static final char[] SPECTRAL_CHARS = {'O', 'B', 'A', 'F', 'G', 'K', 'M'};
    private static final float[] LEGACY_SPEC_TO_BV = {-0.30f, -0.15f, 0.05f, 0.38f, 0.65f, 1.15f, 1.60f};

    private final int formatVersion;
    private final int numStars;
    private final int numNodes;

    // Flat star arrays ordered leaf-by-leaf, sorted brightest-first within each leaf
    private final float[] starRaHours;
    private final float[] starDecDeg;
    private final float[] starMag;
    private final byte[] starBvOrSpec;
    private final int[] starHipId;
    private final int[] starTycPacked;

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
            int formatVersion,
            int numStars,
            int numNodes,
            float[] starRaHours,
            float[] starDecDeg,
            float[] starMag,
            byte[] starBvOrSpec,
            int[] starHipId,
            int[] starTycPacked,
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
        this.formatVersion = formatVersion;
        this.numStars = numStars;
        this.numNodes = numNodes;
        this.starRaHours = starRaHours;
        this.starDecDeg = starDecDeg;
        this.starMag = starMag;
        this.starBvOrSpec = starBvOrSpec;
        this.starHipId = starHipId;
        this.starTycPacked = starTycPacked;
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

    public static SpatialStarIndex loadFromAssets(@NonNull AssetManager assets) throws IOException {
        try (InputStream raw = new BufferedInputStream(assets.open(ASSET_NAME_500K), 131072)) {
            return loadFromStream(raw);
        } catch (FileNotFoundException fallback) {
            try (InputStream raw = new BufferedInputStream(assets.open(ASSET_NAME_LEGACY), 65536)) {
                return loadFromStream(raw);
            }
        }
    }

    public static SpatialStarIndex loadFromStream(@NonNull InputStream raw) throws IOException {
        byte[] bytes = readAllBytes(raw);
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);

        int magic = buf.getInt();
        if (magic != MAGIC_V1 && magic != MAGIC_V2) {
            throw new IOException("Invalid star quadtree magic: 0x" + Integer.toHexString(magic));
        }
        int version = buf.getInt();
        if (version != 1 && version != 2) {
            throw new IOException("Unsupported star quadtree version: " + version);
        }
        int numStars = buf.getInt();
        int numNodes = buf.getInt();
        /* maxDepth = */ buf.getInt();

        float[] starRaHours = new float[numStars];
        float[] starDecDeg = new float[numStars];
        float[] starMag = new float[numStars];
        byte[] starBvOrSpec = new byte[numStars];
        int[] starHipId = new int[numStars];
        int[] starTycPacked = new int[version >= 2 ? numStars : 0];

        readFloats(buf, starRaHours, numStars);
        readFloats(buf, starDecDeg, numStars);
        readFloats(buf, starMag, numStars);
        buf.get(starBvOrSpec, 0, numStars);
        readInts(buf, starHipId, numStars);
        if (version >= 2) {
            readInts(buf, starTycPacked, numStars);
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
                version, numStars, numNodes,
                starRaHours, starDecDeg, starMag, starBvOrSpec, starHipId, starTycPacked,
                nodeMinRa, nodeMaxRa, nodeMinDec, nodeMaxDec, nodeMinMag,
                nodeChild0, nodeChild1, nodeChild2, nodeChild3,
                nodeStarStart, nodeStarCount
        );
    }

    private static void readFloats(ByteBuffer buf, float[] dst, int count) {
        if (count <= 0) {
            return;
        }
        buf.asFloatBuffer().get(dst, 0, count);
        buf.position(buf.position() + count * 4);
    }

    private static void readInts(ByteBuffer buf, int[] dst, int count) {
        if (count <= 0) {
            return;
        }
        buf.asIntBuffer().get(dst, 0, count);
        buf.position(buf.position() + count * 4);
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        int est = Math.max(2100000, is.available());
        ByteArrayOutputStream baos = new ByteArrayOutputStream(est);
        byte[] tmp = new byte[65536];
        int n;
        while ((n = is.read(tmp)) != -1) {
            baos.write(tmp, 0, n);
        }
        return baos.toByteArray();
    }

    /**
     * Queries the spatial quadtree in magnitude-tiered passes so bright and intermediate stars
     * across the entire viewport are never truncated by dense Milky Way quadrants before faint stars.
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
        if (maxMag <= 7.0) {
            return queryNode(0, centerRaDeg, centerDecDeg, radiusDeg, -99.0, maxMag, outIndices, 0, maxResults);
        }

        int count = queryNode(0, centerRaDeg, centerDecDeg, radiusDeg, -99.0, 7.0, outIndices, 0, maxResults);
        if (count < maxResults && maxMag > 7.0) {
            double midCap = Math.min(9.5, maxMag);
            count = queryNode(0, centerRaDeg, centerDecDeg, radiusDeg, 7.0, midCap, outIndices, count, maxResults);
        }
        if (count < maxResults && maxMag > 9.5) {
            count = queryNode(0, centerRaDeg, centerDecDeg, radiusDeg, 9.5, maxMag, outIndices, count, maxResults);
        }
        return count;
    }

    private int queryNode(
            int nodeIdx,
            double centerRaDeg,
            double centerDecDeg,
            double radiusDeg,
            double minExclusiveMag,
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
            int i = minExclusiveMag > -90.0 ? findFirstGreaterThanMag(start, end, (float) minExclusiveMag) : start;
            for (; i < end && count < maxResults; i++) {
                if (starMag[i] > maxMag) {
                    // Stars in each leaf are sorted brightest-first
                    break;
                }
                outIndices[count++] = i;
            }
            return count;
        }

        count = queryNode(c0, centerRaDeg, centerDecDeg, radiusDeg, minExclusiveMag, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild1[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, minExclusiveMag, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild2[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, minExclusiveMag, maxMag, outIndices, count, maxResults);
        count = queryNode(nodeChild3[nodeIdx], centerRaDeg, centerDecDeg, radiusDeg, minExclusiveMag, maxMag, outIndices, count, maxResults);
        return count;
    }

    private int findFirstGreaterThanMag(int start, int end, float minExclusiveMag) {
        int lo = start;
        int hi = end;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (starMag[mid] <= minExclusiveMag) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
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

    public int getFormatVersion() {
        return formatVersion;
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

    public float getStarColorIndexBv(int index) {
        if (formatVersion >= 2) {
            return starBvOrSpec[index] / 50.0f;
        }
        int code = starBvOrSpec[index] & 0xFF;
        if (code < LEGACY_SPEC_TO_BV.length) {
            return LEGACY_SPEC_TO_BV[code];
        }
        return 0.4f;
    }

    public byte getStarSpectralCode(int index) {
        if (formatVersion < 2) {
            return starBvOrSpec[index];
        }
        float bv = getStarColorIndexBv(index);
        return bvToSpectralCode(bv);
    }

    public static byte bvToSpectralCode(float bv) {
        if (bv < -0.25f) return 0; // O
        if (bv < 0.00f) return 1;  // B
        if (bv < 0.30f) return 2;  // A
        if (bv < 0.58f) return 3;  // F
        if (bv < 0.85f) return 4;  // G
        if (bv < 1.38f) return 5;  // K
        return 6;                  // M
    }

    /**
     * Converts a genuine catalog (B-V) color index to a physical blackbody ARGB tint
     * spanning O/B blue-white, A/F crisp white, G solar warm cream, K orange, and M amber-red.
     */
    public static int bvToSpectralArgb(float bv) {
        if (bv <= 0.0f) {
            float t = Math.max(0f, Math.min(1f, (bv + 0.35f) / 0.35f));
            return lerpRgb(155, 184, 255, 202, 226, 255, t);
        }
        if (bv <= 0.40f) {
            float t = bv / 0.40f;
            return lerpRgb(202, 226, 255, 248, 250, 255, t);
        }
        if (bv <= 0.75f) {
            float t = (bv - 0.40f) / 0.35f;
            return lerpRgb(248, 250, 255, 255, 240, 208, t);
        }
        if (bv <= 1.25f) {
            float t = (bv - 0.75f) / 0.50f;
            return lerpRgb(255, 240, 208, 255, 204, 136, t);
        }
        float t = Math.min(1f, (bv - 1.25f) / 0.55f);
        return lerpRgb(255, 204, 136, 255, 166, 108, t);
    }

    private static int lerpRgb(int r0, int g0, int b0, int r1, int g1, int b1, float t) {
        int r = Math.round(r0 + (r1 - r0) * t);
        int g = Math.round(g0 + (g1 - g0) * t);
        int b = Math.round(b0 + (b1 - b0) * t);
        return (0xFF << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    public int getStarHipId(int index) {
        return starHipId[index];
    }

    public static int packTycId(int tyc1, int tyc2, int tyc3) {
        if (tyc1 <= 0 || tyc2 <= 0) {
            return 0;
        }
        return ((tyc1 & 0x3FFF) << 17) | ((tyc2 & 0x3FFF) << 3) | (tyc3 & 0x7);
    }

    @NonNull
    public static String unpackTycId(int packed) {
        if (packed == 0) {
            return "";
        }
        int tyc1 = (packed >>> 17) & 0x3FFF;
        int tyc2 = (packed >>> 3) & 0x3FFF;
        int tyc3 = packed & 0x7;
        return "TYC " + tyc1 + "-" + tyc2 + "-" + tyc3;
    }

    @NonNull
    public String getStarTycString(int index) {
        if (formatVersion < 2 || index < 0 || index >= starTycPacked.length) {
            return "";
        }
        return unpackTycId(starTycPacked[index]);
    }

    @NonNull
    public String getStarCatalogLabel(int index) {
        int hip = starHipId[index];
        if (hip > 0) {
            return "HIP " + hip;
        }
        return getStarTycString(index);
    }
}
