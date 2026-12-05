package com.kthrn2k08s.chronosky.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.ConstellationArt;
import com.kthrn2k08s.chronosky.domain.ConstellationArtResolver;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;
import com.kthrn2k08s.chronosky.spatial.SpatialStarIndex;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Custom AR & Opaque Planetarium Sky Dome View rendered over CameraX PreviewView.
 * Features:
 * - Spatial quadtree dynamic LoD starfield up to magnitude 13.5 during multi-touch pinch-to-zoom (0.7x–30.0x / 2.33°–100° FOV)
 * - 215 verified Messier / NGC Deep Sky Objects with purple markers and non-overlapping labels
 * - Physical Rayleigh/twilight atmospheric Sky Dome gradient + undulating horizon terrain silhouette mask
 * - Real-time YUV open-sky segmentation occlusion mask (PorterDuff.Mode.DST_IN) in Visible Only camera mode
 * - Proximity-triggered sequential constellation line animation and 3-anchor Stellarium PNG artwork fade
 * - Direct inverse-matrix alpha-mask & edge-segment artwork hit-testing decoupled from labels
 */
public class SkyOverlayView extends View {

    public interface OnCelestialBodyClickListener {
        void onCelestialBodyClicked(CelestialBody body);
    }

    public interface OnCrosshairLockListener {
        void onCrosshairLockChanged(@Nullable CelestialBody lockedBody);
    }

    public interface OnEmptySpaceTapListener {
        void onEmptySpaceTapped();
    }

    public interface OnFovChangedListener {
        void onFovChanged(double verticalFovDeg, double maxVisibleMag);
    }

    private static final class RenderedTarget {
        final CelestialBody body;
        final float x;
        final float y;

        RenderedTarget(CelestialBody body, float x, float y) {
            this.body = body;
            this.x = x;
            this.y = y;
        }
    }

    private static final class ActiveConstellationHit {
        final Constellation constellation;
        @Nullable final Bitmap bitmap;
        final Matrix inverseMatrix = new Matrix();
        final RectF screenBounds = new RectF();
        final boolean hasValidBounds;
        final float[] edgeCoords;
        final int edgeCount;

        ActiveConstellationHit(
                Constellation constellation,
                @Nullable Bitmap bitmap,
                @Nullable Matrix forwardMatrix,
                @Nullable RectF artScreenBounds,
                float[] edgeCoords,
                int edgeCount
        ) {
            this.constellation = constellation;
            this.bitmap = bitmap;
            this.edgeCoords = edgeCoords;
            this.edgeCount = edgeCount;
            if (bitmap != null && forwardMatrix != null && artScreenBounds != null) {
                this.screenBounds.set(artScreenBounds);
                this.hasValidBounds = forwardMatrix.invert(this.inverseMatrix);
            } else {
                this.hasValidBounds = false;
            }
        }
    }

    public static final double DEFAULT_VERTICAL_FOV_DEG = 70.0;
    public static final double MIN_VERTICAL_FOV_DEG = DEFAULT_VERTICAL_FOV_DEG / 30.0; // 30.0x magnification relative to 70° wide FOV
    public static final double MAX_VERTICAL_FOV_DEG = 100.0; // 0.7x wide-field view
    public static final double WIDE_ZOOM_THRESHOLD_FOV_DEG = 65.0;
    public static final int MAX_ACTIVE_CONSTELLATIONS = 1;
    private static final int MAX_QUADTREE_STARS_PER_FRAME = 12000;
    private static final int MAX_CANDIDATE_LABELS_PER_FRAME = 512;
    private static final int MAX_OCCUPIED_LABEL_RECTS = 160;
    private static final int LABEL_PRIORITY_LOCKED = 0;
    private static final int LABEL_PRIORITY_SOLAR_SYSTEM = 1;
    private static final int LABEL_PRIORITY_CONSTELLATION = 2;
    private static final int LABEL_PRIORITY_STAR = 3;
    private static final int LABEL_PRIORITY_SATELLITE = 4;
    private static final int LABEL_PRIORITY_DSO = 5;
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private static final class CandidateLabel {
        int priority;
        double magnitude;
        @Nullable CelestialBody body;
        String text;
        @Nullable String subText;
        float x;
        float y;
        float subY;
        int color;
        int subColor;
    }

    private static final Comparator<CandidateLabel> LABEL_PRIORITY_COMPARATOR = (a, b) -> {
        int pCmp = Integer.compare(a.priority, b.priority);
        if (pCmp != 0) {
            return pCmp;
        }
        return Double.compare(a.magnitude, b.magnitude);
    };

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skyDomePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint terrainFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint terrainRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eclipticPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sunCoronaOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sunCoronaInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sunCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardinalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint artScreenPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint artCameraPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint constellationGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint constellationLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint constellationNodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starSpikePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dsoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint galaxyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint planetGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint planetCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint planetRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint moonShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint belowHorizonRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satellitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satelliteDashedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trajectoryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reticlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lockBracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint targetArrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideArcGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideOrbitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideChevronOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideLockPulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint occlusionDstInPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private final float[] rotationMatrix = new float[9];
    private final float[] scratchXy = new float[2];
    private final float[] scratchXy2 = new float[2];
    private final float[] scratchXy3 = new float[2];
    private final float[] anchorSrc = new float[6];
    private final float[] anchorDst = new float[6];
    private final double[] centerAzEl = new double[2];
    private final double[] centerRaDec = new double[2];
    private final double[] scratchAzEl = new double[2];
    private final int[] quadtreeIndices = new int[MAX_QUADTREE_STARS_PER_FRAME];
    private final int[] projectedQuadIndices = new int[MAX_QUADTREE_STARS_PER_FRAME];
    private final float[] projectedQuadX = new float[MAX_QUADTREE_STARS_PER_FRAME];
    private final float[] projectedQuadY = new float[MAX_QUADTREE_STARS_PER_FRAME];
    private int projectedQuadCount = 0;
    private final CandidateLabel[] labelPool = new CandidateLabel[MAX_CANDIDATE_LABELS_PER_FRAME];
    private int candidateLabelCount = 0;
    private final RectF[] occupiedLabelRects = new RectF[MAX_OCCUPIED_LABEL_RECTS];
    private int occupiedLabelCount = 0;
    private final RectF candidateLabelRect = new RectF();
    private final Rect scratchTextBounds = new Rect();
    private final Matrix artMatrix = new Matrix();
    private final Path diamondPath = new Path();
    private final Path arrowPath = new Path();
    private final Path terrainPath = new Path();
    private final Path moonPhasePath = new Path();
    private final RectF moonOvalRect = new RectF();
    private final RectF guideArcRect = new RectF();
    private final RectF guidePillRect = new RectF();
    private final RectF occlusionDstRect = new RectF();
    private final RectF scratchSrcRect = new RectF();
    private final RectF scratchDstRect = new RectF();
    private final List<RenderedTarget> hitTargets = new ArrayList<>();
    private final List<ActiveConstellationHit> activeConstellationHits = new ArrayList<>();

    private final LruCache<String, Bitmap> artBitmapCache;
    private final Set<String> pendingBitmapLoads = ConcurrentHashMap.newKeySet();
    private final ExecutorService artDecodeExecutor = Executors.newFixedThreadPool(2);
    private final ColorMatrixColorFilter redNightColorFilter;

    private final ScaleGestureDetector scaleGestureDetector;
    private boolean scaleGestureInProgress = false;

    private final List<Constellation> constellations = new ArrayList<>(96);
    private int activeConstellationIndex = -1;
    private float activeConstellationAlpha = 0f;
    private long lastAnimFrameMillis = 0L;

    private final List<Star> stars = new ArrayList<>(9500);
    private final Set<Integer> namedStarHipSet = new HashSet<>(1024);
    private final List<Dso> dsos = new ArrayList<>(3500);
    private final List<Planet> planets = new ArrayList<>(8);
    private final List<Satellite> satellites = new ArrayList<>(12);
    private Sun sunBody;
    private Moon moonBody;
    @Nullable
    private SpatialStarIndex spatialStarIndex;

    @Nullable
    private volatile Bitmap skyOcclusionMask;
    private volatile boolean skyMaskHasNonZeroAlpha = false;
    private List<PointF> brightSpotsNormalized = Collections.emptyList();

    private boolean hasOrientation = false;
    private boolean hasGnssFix = false;
    private boolean hasProvisionalContext = false;
    private double observerLatDeg;
    private double observerLonDeg;
    private double observerAltMeters;
    private long targetUtcMillis = System.currentTimeMillis();
    private double verticalFovDeg = DEFAULT_VERTICAL_FOV_DEG;

    private boolean showStars = true;
    private boolean showConstellations = true;
    private boolean showPlanets = true;
    private boolean showSatellites = true;
    private boolean visibleOnlyMode = false;
    private boolean redLightMode = false;
    private boolean skyDomeEnabled = false;

    private CelestialBody guidedTarget;
    private CelestialBody lastLockedBody;

    private OnCelestialBodyClickListener clickListener;
    private OnCrosshairLockListener crosshairLockListener;
    private OnEmptySpaceTapListener emptySpaceTapListener;
    private OnFovChangedListener fovChangedListener;

    public SkyOverlayView(Context context) {
        this(context, null);
    }

    public SkyOverlayView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SkyOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setWillNotDraw(false);
        initDefaultRotationMatrix();
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheSizeKb = Math.min(48 * 1024, Math.max(16 * 1024, maxKb / 6));
        this.artBitmapCache = new LruCache<String, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap bitmap) {
                return bitmap.getAllocationByteCount() / 1024;
            }
        };

        ColorMatrix redMatrix = new ColorMatrix(new float[]{
                0.95f, 0f, 0f, 0f, 0f,
                0f, 0.14f, 0f, 0f, 0f,
                0f, 0f, 0.14f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
        });
        this.redNightColorFilter = new ColorMatrixColorFilter(redMatrix);

        this.scaleGestureDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                scaleGestureInProgress = true;
                return true;
            }

            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                double rawFactor = detector.getScaleFactor();
                if (rawFactor > 0.01) {
                    // Gently damp step spikes for silky 0.7x <-> 30.0x optical pinch zoom
                    double clamped = Math.max(0.84, Math.min(1.19, rawFactor));
                    double dampedFactor = 1.0 + (clamped - 1.0) * 0.88;
                    setVerticalFovDeg(verticalFovDeg / dampedFactor);
                }
                return true;
            }
        });

        initPaints();
        for (int i = 0; i < MAX_CANDIDATE_LABELS_PER_FRAME; i++) {
            labelPool[i] = new CandidateLabel();
        }
        for (int i = 0; i < MAX_OCCUPIED_LABEL_RECTS; i++) {
            occupiedLabelRects[i] = new RectF();
        }
    }

    /** Initializes a North-facing 25° skyward matrix so pre-sensor startup renders smoothly. */
    private void initDefaultRotationMatrix() {
        double elRad = Math.toRadians(25.0);
        float c = (float) Math.cos(elRad);
        float s = (float) Math.sin(elRad);
        // Rear camera looks along -Z_device toward (North=+Y_world * cos, Zenith=+Z_world * sin)
        rotationMatrix[0] = 1f; rotationMatrix[1] = 0f; rotationMatrix[2] = 0f;
        rotationMatrix[3] = 0f; rotationMatrix[4] = s;  rotationMatrix[5] = -c;
        rotationMatrix[6] = 0f; rotationMatrix[7] = c;  rotationMatrix[8] = s;
    }

    private void initPaints() {
        float density = getResources().getDisplayMetrics().density;
        DashPathEffect dashedEffect = new DashPathEffect(new float[]{6f * density, 5f * density}, 0f);
        DashPathEffect dottedEffect = new DashPathEffect(new float[]{2f * density, 6f * density}, 0f);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * density);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{6f * density, 6f * density}, 0f));

        terrainFillPaint.setStyle(Paint.Style.FILL);
        terrainRimPaint.setStyle(Paint.Style.STROKE);
        terrainRimPaint.setStrokeWidth(1.4f * density);

        eclipticPaint.setStyle(Paint.Style.STROKE);
        eclipticPaint.setStrokeWidth(1.5f * density);
        eclipticPaint.setStrokeCap(Paint.Cap.ROUND);
        eclipticPaint.setPathEffect(dottedEffect);

        cardinalPaint.setTextSize(11.5f * density);
        cardinalPaint.setTextAlign(Paint.Align.CENTER);
        cardinalPaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);

        artScreenPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        artScreenPaint.setAlpha(190);
        artCameraPaint.setAlpha(170);

        constellationGlowPaint.setStyle(Paint.Style.STROKE);
        constellationGlowPaint.setStrokeWidth(3.5f * density);
        constellationGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        constellationGlowPaint.setStrokeJoin(Paint.Join.ROUND);
        constellationGlowPaint.setMaskFilter(new BlurMaskFilter(4f * density, BlurMaskFilter.Blur.NORMAL));

        constellationLinePaint.setStyle(Paint.Style.STROKE);
        constellationLinePaint.setStrokeWidth(1.3f * density);
        constellationLinePaint.setStrokeCap(Paint.Cap.ROUND);
        constellationLinePaint.setStrokeJoin(Paint.Join.ROUND);

        constellationNodePaint.setStyle(Paint.Style.FILL);

        starGlowPaint.setStyle(Paint.Style.FILL);
        starGlowPaint.setMaskFilter(new BlurMaskFilter(7f * density, BlurMaskFilter.Blur.NORMAL));
        starCorePaint.setStyle(Paint.Style.FILL);
        starSpikePaint.setStyle(Paint.Style.STROKE);
        starSpikePaint.setStrokeWidth(1.0f * density);
        starSpikePaint.setStrokeCap(Paint.Cap.ROUND);

        dsoPaint.setStyle(Paint.Style.STROKE);
        dsoPaint.setStrokeWidth(1.2f * density);
        dsoPaint.setPathEffect(new DashPathEffect(new float[]{3f * density, 3f * density}, 0f));

        galaxyPaint.setStyle(Paint.Style.STROKE);
        galaxyPaint.setStrokeWidth(1.2f * density);
        galaxyPaint.setPathEffect(new DashPathEffect(new float[]{3f * density, 3f * density}, 0f));

        planetGlowPaint.setStyle(Paint.Style.FILL);
        planetGlowPaint.setMaskFilter(new BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL));
        planetCorePaint.setStyle(Paint.Style.FILL);
        planetRingPaint.setStyle(Paint.Style.STROKE);
        planetRingPaint.setStrokeWidth(1.6f * density);
        moonShadowPaint.setStyle(Paint.Style.FILL);

        sunCoronaOuterPaint.setStyle(Paint.Style.FILL);
        sunCoronaOuterPaint.setMaskFilter(new BlurMaskFilter(20f * density, BlurMaskFilter.Blur.NORMAL));
        sunCoronaInnerPaint.setStyle(Paint.Style.FILL);
        sunCoronaInnerPaint.setMaskFilter(new BlurMaskFilter(8f * density, BlurMaskFilter.Blur.NORMAL));
        sunCorePaint.setStyle(Paint.Style.FILL);

        belowHorizonRingPaint.setStyle(Paint.Style.STROKE);
        belowHorizonRingPaint.setStrokeWidth(1.4f * density);
        belowHorizonRingPaint.setPathEffect(dashedEffect);

        satellitePaint.setStyle(Paint.Style.STROKE);
        satellitePaint.setStrokeWidth(2f * density);
        satelliteDashedPaint.setStyle(Paint.Style.STROKE);
        satelliteDashedPaint.setStrokeWidth(1.8f * density);
        satelliteDashedPaint.setPathEffect(dashedEffect);

        trajectoryPaint.setStyle(Paint.Style.STROKE);
        trajectoryPaint.setStrokeWidth(1.5f * density);
        trajectoryPaint.setPathEffect(new DashPathEffect(new float[]{8f * density, 5f * density}, 0f));

        labelPaint.setTextSize(11f * density);
        labelPaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);

        subLabelPaint.setTextSize(9.5f * density);
        subLabelPaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);

        badgePaint.setTextSize(9.5f * density);
        badgePaint.setFakeBoldText(true);
        badgePaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);

        reticlePaint.setStyle(Paint.Style.STROKE);
        reticlePaint.setStrokeWidth(1.1f * density);

        lockBracketPaint.setStyle(Paint.Style.STROKE);
        lockBracketPaint.setStrokeWidth(1.8f * density);

        targetArrowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        targetArrowPaint.setStrokeWidth(1.5f * density);

        guideArcGlowPaint.setStyle(Paint.Style.STROKE);
        guideArcGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        guideArcGlowPaint.setStrokeWidth(7.0f * density);
        guideArcGlowPaint.setMaskFilter(new BlurMaskFilter(6f * density, BlurMaskFilter.Blur.NORMAL));

        guideArcPaint.setStyle(Paint.Style.STROKE);
        guideArcPaint.setStrokeCap(Paint.Cap.ROUND);
        guideArcPaint.setStrokeWidth(2.6f * density);

        guideOrbitPaint.setStyle(Paint.Style.STROKE);
        guideOrbitPaint.setStrokeWidth(1.0f * density);

        guideChevronOutlinePaint.setStyle(Paint.Style.STROKE);
        guideChevronOutlinePaint.setStrokeJoin(Paint.Join.ROUND);
        guideChevronOutlinePaint.setStrokeCap(Paint.Cap.ROUND);
        guideChevronOutlinePaint.setStrokeWidth(3.2f * density);
        guideChevronOutlinePaint.setColor(0xD8040812);

        guidePillFillPaint.setStyle(Paint.Style.FILL);
        guidePillStrokePaint.setStyle(Paint.Style.STROKE);
        guidePillStrokePaint.setStrokeWidth(1.25f * density);

        guidePillTextPaint.setTextSize(11.5f * density);
        guidePillTextPaint.setFakeBoldText(true);
        guidePillTextPaint.setTextAlign(Paint.Align.CENTER);
        guidePillTextPaint.setShadowLayer(3f, 0f, 1f, Color.BLACK);

        guideLockPulsePaint.setStyle(Paint.Style.STROKE);
        guideLockPulsePaint.setStrokeWidth(2.2f * density);

        occlusionDstInPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    public void setOnCelestialBodyClickListener(@Nullable OnCelestialBodyClickListener listener) {
        this.clickListener = listener;
    }

    public void setOnCrosshairLockListener(@Nullable OnCrosshairLockListener listener) {
        this.crosshairLockListener = listener;
    }

    public void setOnEmptySpaceTapListener(@Nullable OnEmptySpaceTapListener listener) {
        this.emptySpaceTapListener = listener;
    }

    public void setOnFovChangedListener(@Nullable OnFovChangedListener listener) {
        this.fovChangedListener = listener;
    }

    public void setSpatialStarIndex(@Nullable SpatialStarIndex index) {
        this.spatialStarIndex = index;
        postInvalidate();
    }

    public void setSkyOcclusionMask(@Nullable Bitmap maskBitmap) {
        setSkyOcclusionMask(maskBitmap, computeMaskHasNonZeroAlpha(maskBitmap) ? 1.0f : 0.0f);
    }

    public void setSkyOcclusionMask(@Nullable Bitmap maskBitmap, float openSkyFraction) {
        boolean nonZero = maskBitmap != null && openSkyFraction > 0.005f && computeMaskHasNonZeroAlpha(maskBitmap);
        this.skyMaskHasNonZeroAlpha = nonZero;
        this.skyOcclusionMask = nonZero ? maskBitmap : null;
        if (visibleOnlyMode && !skyDomeEnabled) {
            postInvalidate();
        }
    }

    private static boolean computeMaskHasNonZeroAlpha(@Nullable Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) {
            return false;
        }
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int stepX = Math.max(1, w / 16);
        int stepY = Math.max(1, h / 16);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                if ((bmp.getPixel(x, y) >>> 24) > 2) {
                    return true;
                }
            }
        }
        return false;
    }

    public void setVerticalFovDeg(double fovDeg) {
        double clamped = Math.max(MIN_VERTICAL_FOV_DEG, Math.min(MAX_VERTICAL_FOV_DEG, fovDeg));
        if (Math.abs(clamped - this.verticalFovDeg) > 0.005) {
            this.verticalFovDeg = clamped;
            if (fovChangedListener != null) {
                fovChangedListener.onFovChanged(clamped, computeMaxVisibleMagnitude(clamped));
            }
            invalidate();
        }
    }

    public double getVerticalFovDeg() {
        return verticalFovDeg;
    }

    public static double computeMaxVisibleMagnitude(double fovDeg) {
        double wideBreakFov = DEFAULT_VERTICAL_FOV_DEG / 1.5; // 46.6667° (1.5x)
        if (fovDeg >= wideBreakFov) {
            // 0.7x–1.4x wide view: full naked-eye real Hipparcos/Tycho-2 starfield down to mag 6.0
            return 6.0;
        }
        // Smooth logarithmic deepening from mag 6.0 (1.5x) to mag 12.0 (30.0x)
        double zoomX = computeZoomFactor(fovDeg);
        double t = Math.max(0.0, Math.min(1.0, Math.log(zoomX / 1.5) / Math.log(30.0 / 1.5)));
        return 6.0 + 6.0 * t;
    }

    public static double computeMaxVisibleDsoMagnitude(double fovDeg) {
        double wideBreakFov = DEFAULT_VERTICAL_FOV_DEG / 1.5; // 46.6667° (1.5x)
        if (fovDeg >= wideBreakFov) {
            // 0.7x–1.5x: Major naked-eye / showcase DSOs only (LMC, M45, SMC, M31, M42)
            return 4.3;
        }
        // 1.5x -> 30.0x: Progressively reveal all 215 verified DSOs (catalog max mag 11.5)
        double t = Math.max(0.0, Math.min(1.0, (wideBreakFov - fovDeg) / (wideBreakFov - MIN_VERTICAL_FOV_DEG)));
        return 4.3 + 7.7 * Math.sqrt(t);
    }

    public static double computeMaxStarLabelMagnitude(double zoomX) {
        if (zoomX < 1.5) {
            return -99.0; // Normal mode (0.7x - 1.4x): clean glowing sky with zero star text clutter
        }
        if (zoomX < 2.5) {
            return 1.5; // 1.5x - 2.5x: primary landmark stars (Sirius, Canopus, Antares, Rigel)
        }
        if (zoomX < 6.0) {
            return 3.5; // 2.5x - 6.0x: named bright stars
        }
        if (zoomX < 15.0) {
            return 6.5; // 6.0x - 15.0x: Bayer / Flamsteed & Hipparcos names
        }
        return 12.0; // 15.0x - 30.0x: Tycho-2 / HIP catalog identifiers
    }

    public static double computeMaxDsoLabelMagnitude(double zoomX) {
        if (zoomX < 1.5) {
            return -99.0; // Normal mode (0.7x - 1.4x): clean white oval galaxies & purple DSO markers only
        }
        if (zoomX < 2.5) {
            return 4.3; // 1.5x - 2.5x: major showcase galaxies/clusters (LMC, SMC, M31, M42, M45)
        }
        if (zoomX < 6.0) {
            return 7.0; // 2.5x - 6.0x: Messier & bright NGC DSOs
        }
        if (zoomX < 15.0) {
            return 9.5; // 6.0x - 15.0x: intermediate DSOs
        }
        return 12.0; // 15.0x - 30.0x: small/faint DSOs (all 215 verified DSOs)
    }

    public static float computeMaxAllowedArtworkSpanPx(
            float asterismSpanPx,
            float anchorSpanPx,
            int viewWidth,
            int viewHeight,
            double verticalFovDeg
    ) {
        float zoomScale = (float) Math.max(0.7, computeZoomFactor(verticalFovDeg));
        float viewportCapPx = Math.min(viewWidth, viewHeight) * 0.85f * Math.max(1.0f, zoomScale);
        float stickRefPx = asterismSpanPx > 1f ? asterismSpanPx : anchorSpanPx;
        float fitSpanPx = Math.max(stickRefPx * 1.25f, anchorSpanPx * 1.60f);
        return Math.min(viewportCapPx, fitSpanPx);
    }

    public static double computeZoomFactor(double fovDeg) {
        return DEFAULT_VERTICAL_FOV_DEG / Math.max(MIN_VERTICAL_FOV_DEG, fovDeg);
    }

    public void setCelestialBodies(@NonNull List<CelestialBody> bodies) {
        constellations.clear();
        stars.clear();
        namedStarHipSet.clear();
        dsos.clear();
        planets.clear();
        satellites.clear();
        sunBody = null;
        moonBody = null;

        for (int i = 0; i < bodies.size(); i++) {
            CelestialBody body = bodies.get(i);
            if (body instanceof Constellation) {
                constellations.add((Constellation) body);
            } else if (body instanceof Star) {
                Star s = (Star) body;
                stars.add(s);
                if (s.getHipId() > 0 && (s.hasProperName() || s.getMagnitude() < 3.6)) {
                    namedStarHipSet.add(s.getHipId());
                }
            } else if (body instanceof Dso) {
                dsos.add((Dso) body);
            } else if (body instanceof Planet) {
                boolean exists = false;
                for (int j = 0; j < planets.size(); j++) {
                    if (planets.get(j).getId().equals(body.getId())) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    planets.add((Planet) body);
                }
            } else if (body instanceof Satellite) {
                boolean exists = false;
                for (int j = 0; j < satellites.size(); j++) {
                    if (satellites.get(j).getId().equals(body.getId())) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    satellites.add((Satellite) body);
                }
            } else if (body instanceof Sun) {
                sunBody = (Sun) body;
            } else if (body instanceof Moon) {
                moonBody = (Moon) body;
            }
        }
        if (activeConstellationIndex >= constellations.size()) {
            activeConstellationIndex = -1;
            activeConstellationAlpha = 0f;
        }
        invalidate();
    }

    /**
     * Progressive Tier-1b/Tier-2 hydration appending deeper catalog stars, constellations, and purified DSOs
     * asynchronously without disturbing already-rendered landmarks and Solar System bodies.
     */
    public void appendCatalogBodies(@NonNull List<CelestialBody> deepBodies) {
        boolean updatedConstellations = false;
        for (int i = 0; i < deepBodies.size(); i++) {
            CelestialBody body = deepBodies.get(i);
            if (body instanceof Constellation) {
                if (!updatedConstellations) {
                    constellations.clear();
                    updatedConstellations = true;
                }
                constellations.add((Constellation) body);
            } else if (body instanceof Star) {
                Star s = (Star) body;
                stars.add(s);
                if (s.getHipId() > 0 && (s.hasProperName() || s.getMagnitude() < 3.6)) {
                    namedStarHipSet.add(s.getHipId());
                }
            } else if (body instanceof Dso) {
                dsos.add((Dso) body);
            } else if (body instanceof Planet) {
                boolean exists = false;
                for (int j = 0; j < planets.size(); j++) {
                    if (planets.get(j).getId().equals(body.getId())) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    planets.add((Planet) body);
                }
            } else if (body instanceof Satellite) {
                boolean exists = false;
                for (int j = 0; j < satellites.size(); j++) {
                    if (satellites.get(j).getId().equals(body.getId())) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    satellites.add((Satellite) body);
                }
            } else if (body instanceof Sun) {
                sunBody = (Sun) body;
            } else if (body instanceof Moon) {
                moonBody = (Moon) body;
            }
        }
        if (activeConstellationIndex >= constellations.size()) {
            activeConstellationIndex = -1;
            activeConstellationAlpha = 0f;
        }
        invalidate();
    }

    public void setObserverContext(double latDeg, double lonDeg, double altMeters, long targetUtcMillis) {
        this.observerLatDeg = latDeg;
        this.observerLonDeg = lonDeg;
        this.observerAltMeters = altMeters;
        this.targetUtcMillis = targetUtcMillis;
        this.hasGnssFix = true;
        this.hasProvisionalContext = true;
        invalidate();
    }

    /** Supplies initial time/provisional coordinates before hardware GNSS locks so sky renders on launch. */
    public void setProvisionalObserverContext(double latDeg, double lonDeg, double altMeters, long targetUtcMillis) {
        if (!this.hasGnssFix) {
            this.observerLatDeg = latDeg;
            this.observerLonDeg = lonDeg;
            this.observerAltMeters = altMeters;
            this.targetUtcMillis = targetUtcMillis;
            this.hasProvisionalContext = true;
            invalidate();
        }
    }

    public void setBrightSpots(@NonNull List<PointF> normalizedPoints) {
        this.brightSpotsNormalized = normalizedPoints;
        if (visibleOnlyMode) {
            postInvalidate();
        }
    }

    public void setVisibleOnlyMode(boolean visibleOnlyMode) {
        this.visibleOnlyMode = visibleOnlyMode;
        invalidate();
    }

    public boolean isVisibleOnlyMode() {
        return visibleOnlyMode;
    }

    public void setRedLightMode(boolean redLightMode) {
        this.redLightMode = redLightMode;
        invalidate();
    }

    public void setSkyDomeEnabled(boolean skyDomeEnabled) {
        this.skyDomeEnabled = skyDomeEnabled;
        invalidate();
    }

    public boolean isSkyDomeEnabled() {
        return skyDomeEnabled;
    }

    public void setGuidedTarget(@Nullable CelestialBody target) {
        this.guidedTarget = target;
        invalidate();
    }

    @Nullable
    public CelestialBody getGuidedTarget() {
        return guidedTarget;
    }

    public void updateOrientation(@NonNull float[] newRotationMatrix) {
        System.arraycopy(newRotationMatrix, 0, this.rotationMatrix, 0, 9);
        this.hasOrientation = true;
        invalidate();
    }

    public void setLayerVisibility(boolean stars, boolean constellations, boolean planets, boolean satellites) {
        this.showStars = stars;
        this.showConstellations = constellations;
        this.showPlanets = planets;
        this.showSatellites = satellites;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        artBitmapCache.evictAll();
        pendingBitmapLoads.clear();
        skyOcclusionMask = null;
    }

    public void releaseResources() {
        artDecodeExecutor.shutdownNow();
        artBitmapCache.evictAll();
        pendingBitmapLoads.clear();
        skyOcclusionMask = null;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }

        applyThemePalette();
        AstronomicalConverter.cameraCenterToHorizontal(rotationMatrix, centerAzEl);

        if (skyDomeEnabled) {
            drawOpaqueSkyDome(canvas, width, height);
        }

        drawHorizonBandAndCardinals(canvas, width, height);

        boolean canRenderCatalog = hasGnssFix || hasProvisionalContext;
        if (!canRenderCatalog) {
            drawMinimalCrosshair(canvas, width, height);
            return;
        }

        hitTargets.clear();
        activeConstellationHits.clear();
        candidateLabelCount = 0;
        occupiedLabelCount = 0;

        // Never apply DST_IN in All-Sky X-Ray mode, Sky Dome mode, or when mask is null / all-zero alpha
        Bitmap activeMask = this.skyOcclusionMask;
        boolean applyOcclusionMask = visibleOnlyMode
                && !skyDomeEnabled
                && activeMask != null
                && !activeMask.isRecycled()
                && skyMaskHasNonZeroAlpha;
        int skyLayerId = -1;
        if (applyOcclusionMask) {
            skyLayerId = canvas.saveLayer(0f, 0f, width, height, null);
        }

        boolean needsAnimationTick = false;
        CelestialBody frameCenterLock = null;
        try {
            if (showPlanets) {
                drawEclipticArc(canvas, width, height);
            }

            if (showConstellations) {
                needsAnimationTick = drawConstellationsWithProximityAnimation(canvas, width, height);
            }

            double maxVisibleMag = computeMaxVisibleMagnitude(verticalFovDeg);
            double maxDsoMag = computeMaxVisibleDsoMagnitude(verticalFovDeg);
            if (showStars) {
                drawQuadtreeAndNamedStarfield(canvas, width, height, maxVisibleMag);
                // Render verified DSOs (white dashed oval galaxies, purple clusters/nebulae) with zoom-driven LoD
                drawDeepSkyObjects(canvas, width, height, maxDsoMag);
            }

            if (showPlanets) {
                for (int i = 0; i < planets.size(); i++) {
                    drawPlanet(canvas, planets.get(i), width, height);
                }
                if (sunBody != null) {
                    drawSun(canvas, sunBody, width, height);
                }
                if (moonBody != null) {
                    drawMoon(canvas, moonBody, width, height);
                }
            }

            if (showSatellites) {
                for (int i = 0; i < satellites.size(); i++) {
                    drawSatellite(canvas, satellites.get(i), width, height);
                }
            }

            frameCenterLock = findClosestTargetNearCenter(width, height);
            flushPriorityLabels(canvas, frameCenterLock);
        } finally {
            if (applyOcclusionMask && skyLayerId >= 0) {
                occlusionDstRect.set(0f, 0f, width, height);
                canvas.drawBitmap(activeMask, null, occlusionDstRect, occlusionDstInPaint);
                canvas.restoreToCount(skyLayerId);
            }
        }

        // Foreground HUD guides render crisply above any occlusion mask
        drawMinimalCrosshair(canvas, width, height);
        evaluateCrosshairAutoLock(canvas, width, height);

        if (guidedTarget != null) {
            if (drawTargetFinderArrow(canvas, guidedTarget, width, height)) {
                needsAnimationTick = true;
            }
        }

        if (needsAnimationTick) {
            postInvalidateOnAnimation();
        }
    }

    private void applyThemePalette() {
        if (redLightMode) {
            gridPaint.setColor(Color.argb(65, 220, 38, 38));
            terrainFillPaint.setColor(visibleOnlyMode ? 0xF5080102 : 0xBD060102);
            terrainRimPaint.setColor(Color.argb(145, 220, 38, 38));
            eclipticPaint.setColor(Color.argb(115, 239, 68, 68));
            cardinalPaint.setColor(Color.argb(210, 239, 68, 68));
            artScreenPaint.setColorFilter(redNightColorFilter);
            artCameraPaint.setColorFilter(redNightColorFilter);
            constellationGlowPaint.setColor(Color.argb(95, 239, 68, 68));
            constellationLinePaint.setColor(Color.argb(215, 248, 113, 113));
            constellationNodePaint.setColor(Color.rgb(254, 202, 202));
            starCorePaint.setColor(Color.rgb(254, 202, 202));
            starSpikePaint.setColor(Color.argb(140, 248, 113, 113));
            dsoPaint.setColor(Color.argb(175, 248, 113, 113));
            galaxyPaint.setColor(Color.argb(185, 248, 113, 113));
            belowHorizonRingPaint.setColor(Color.argb(130, 185, 28, 28));
            reticlePaint.setColor(Color.argb(145, 239, 68, 68));
            lockBracketPaint.setColor(Color.rgb(239, 68, 68));
            targetArrowPaint.setColor(Color.rgb(248, 113, 113));
            guideArcGlowPaint.setColor(Color.argb(115, 239, 68, 68));
            guideArcPaint.setColor(Color.rgb(248, 113, 113));
            guideOrbitPaint.setColor(Color.argb(38, 239, 68, 68));
            guidePillFillPaint.setColor(0xDC1C0407);
            guidePillStrokePaint.setColor(Color.argb(190, 239, 68, 68));
            guidePillTextPaint.setColor(Color.rgb(254, 202, 202));
            guideLockPulsePaint.setColor(Color.rgb(248, 113, 113));
            subLabelPaint.setColor(Color.rgb(248, 113, 113));
            badgePaint.setColor(Color.rgb(252, 165, 165));
        } else {
            gridPaint.setColor(Color.argb(64, 148, 163, 184));
            terrainFillPaint.setColor(visibleOnlyMode ? 0xF4010309 : 0xBA010207);
            terrainRimPaint.setColor(Color.argb(145, 96, 165, 250));
            eclipticPaint.setColor(Color.argb(150, 250, 204, 21));
            cardinalPaint.setColor(Color.argb(200, 226, 232, 240));
            artScreenPaint.setColorFilter(null);
            artCameraPaint.setColorFilter(null);
            constellationGlowPaint.setColor(Color.argb(110, 56, 189, 248));
            constellationLinePaint.setColor(Color.argb(225, 186, 230, 253));
            constellationNodePaint.setColor(Color.rgb(255, 255, 255));
            starCorePaint.setColor(Color.rgb(255, 255, 255));
            starSpikePaint.setColor(Color.argb(165, 224, 242, 254));
            dsoPaint.setColor(Color.argb(185, 167, 139, 250));
            galaxyPaint.setColor(Color.argb(215, 244, 247, 255));
            belowHorizonRingPaint.setColor(Color.argb(145, 148, 163, 184));
            reticlePaint.setColor(Color.argb(115, 241, 245, 249));
            lockBracketPaint.setColor(Color.rgb(34, 211, 238));
            targetArrowPaint.setColor(Color.rgb(251, 191, 36));
            guideArcGlowPaint.setColor(Color.argb(110, 251, 191, 36));
            guideArcPaint.setColor(Color.rgb(251, 191, 36));
            guideOrbitPaint.setColor(Color.argb(38, 125, 211, 252));
            guidePillFillPaint.setColor(0xD8070E1D);
            guidePillStrokePaint.setColor(Color.argb(200, 251, 191, 36));
            guidePillTextPaint.setColor(Color.rgb(254, 243, 199));
            guideLockPulsePaint.setColor(Color.rgb(34, 211, 238));
            subLabelPaint.setColor(Color.rgb(148, 163, 184));
            badgePaint.setColor(Color.rgb(52, 211, 153));
        }
    }

    /**
     * Physically inspired multi-stop Rayleigh/twilight atmospheric Sky Dome gradient
     * paired with an undulating distant mountain horizon silhouette mask below 0°.
     */
    private void drawOpaqueSkyDome(Canvas canvas, int width, int height) {
        double sunElDeg = ((hasGnssFix || hasProvisionalContext) && sunBody != null) ? sunBody.getElevationDeg() : -25.0;
        int[] colors;
        if (redLightMode) {
            colors = new int[]{
                    0xFF140306, 0xFF28070C, 0xFF3F0B13,
                    0xFF2B080E, 0xFF170408, 0xFF0A0103
            };
        } else if (!visibleOnlyMode) {
            // Smooth deep-sky dome above 0° transitioning into a distinct darker ground tint below 0°
            colors = new int[]{
                    0xFF030714, 0xFF071128, 0xFF0E2144,
                    0xFF02040B, 0xFF010206, 0xFF000103
            };
        } else if (sunElDeg > 3.0) {
            // Clear Rayleigh Daytime: zenith cobalt -> mid azure -> warm horizon scatter glow
            colors = new int[]{
                    0xFF0F2B6B, 0xFF1D4ED8, 0xFF38BDF8,
                    0xFF7DD3FC, 0xFF0F2952, 0xFF030712
            };
        } else if (sunElDeg > -6.0) {
            // Civil / Golden Twilight band along the horizon
            colors = new int[]{
                    0xFF070F26, 0xFF1E3A8A, 0xFF6366F1,
                    0xFFD97706, 0xFF0F172A, 0xFF030712
            };
        } else if (sunElDeg > -18.0) {
            // Nautical / Astronomical Twilight
            colors = new int[]{
                    0xFF030610, 0xFF09132A, 0xFF1E3A5F,
                    0xFF312E81, 0xFF0B1325, 0xFF030712
            };
        } else {
            // Deep Astronomical Night: obsidian zenith -> midnight blue -> smooth horizon fade
            colors = new int[]{
                    0xFF02040B, 0xFF060C1C, 0xFF0D1B38,
                    0xFF13274D, 0xFF070E1F, 0xFF030712
            };
        }

        float[] positions = new float[]{0.0f, 0.28f, 0.46f, 0.52f, 0.72f, 1.0f};

        if (!hasOrientation) {
            skyDomePaint.setShader(new LinearGradient(
                    0f, 0f, 0f, height, colors, positions, Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0f, 0f, width, height, skyDomePaint);
            return;
        }

        float ux = rotationMatrix[6];
        float uy = -rotationMatrix[7];
        float uz = rotationMatrix[8];

        float norm2d = (float) Math.hypot(ux, uy);
        float nx = norm2d > 1e-4f ? ux / norm2d : 0f;
        float ny = norm2d > 1e-4f ? uy / norm2d : -1f;

        double focalPx = (height / 2.0) / Math.tan(Math.toRadians(verticalFovDeg / 2.0));
        double sinElCenter = Math.max(-1.0, Math.min(1.0, -uz));
        double elCenterRad = Math.asin(sinElCenter);
        float distToHorizonPx = (float) (-Math.tan(Math.max(-1.35, Math.min(1.35, elCenterRad))) * focalPx);

        float cx = width / 2f + nx * distToHorizonPx;
        float cy = height / 2f + ny * distToHorizonPx;

        float halfSpanPx = (float) (focalPx * 1.45);
        float startX = cx + nx * halfSpanPx;
        float startY = cy + ny * halfSpanPx;
        float endX = cx - nx * halfSpanPx;
        float endY = cy - ny * halfSpanPx;

        skyDomePaint.setShader(new LinearGradient(
                startX, startY, endX, endY, colors, positions, Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0f, 0f, width, height, skyDomePaint);

        drawTerrainHorizonSilhouette(canvas, width, height, ux, uy);
    }

    private void drawTerrainHorizonSilhouette(Canvas canvas, int width, int height, float upX, float upY) {
        // Compute screen downward vector (-upX, -upY) for closing subterranean polygon cleanly
        float upNorm = (float) Math.hypot(upX, upY);
        float downX = upNorm > 1e-4f ? -upX / upNorm : 0f;
        float downY = upNorm > 1e-4f ? -upY / upNorm : 1f;
        float diagSpan = (float) Math.hypot(width, height) * 1.8f;

        terrainPath.reset();
        boolean started = false;
        float firstX = 0f;
        float firstY = 0f;
        float lastX = 0f;
        float lastY = 0f;

        // Sweep centerAz +/- 110 deg along screen horizon so crest stays continuous without wrap seams
        double centerAz = centerAzEl[0];
        for (int offsetDeg = -110; offsetDeg <= 110; offsetDeg += 4) {
            double az = ((centerAz + offsetDeg) % 360.0 + 360.0) % 360.0;
            double azRad = Math.toRadians(az);
            double ridgeElDeg = 0.4
                    + 1.35 * Math.sin(3.0 * azRad + 0.4)
                    + 0.85 * Math.cos(7.0 * azRad - 0.8)
                    + 0.45 * Math.sin(13.0 * azRad + 1.5);
            ridgeElDeg = Math.max(0.05, ridgeElDeg);

            if (AstronomicalConverter.projectHorizontalToScreen(
                    az, ridgeElDeg, rotationMatrix, width, height, verticalFovDeg, scratchXy)) {
                if (!started) {
                    terrainPath.moveTo(scratchXy[0], scratchXy[1]);
                    firstX = scratchXy[0];
                    firstY = scratchXy[1];
                    started = true;
                } else {
                    terrainPath.lineTo(scratchXy[0], scratchXy[1]);
                }
                lastX = scratchXy[0];
                lastY = scratchXy[1];
            }
        }

        if (started) {
            // Draw glowing horizon crest rim + darker subterranean ground fill below 0°
            canvas.drawPath(terrainPath, terrainRimPaint);
            terrainPath.lineTo(lastX + downX * diagSpan, lastY + downY * diagSpan);
            terrainPath.lineTo(firstX + downX * diagSpan, firstY + downY * diagSpan);
            terrainPath.close();
            canvas.drawPath(terrainPath, terrainFillPaint);
        }
    }

    private void drawMinimalCrosshair(Canvas canvas, int width, int height) {
        float cx = width / 2f;
        float cy = height / 2f;
        float density = getResources().getDisplayMetrics().density;
        float innerGap = 4.5f * density;
        float armLen = 10.5f * density;

        canvas.drawLine(cx - armLen, cy, cx - innerGap, cy, reticlePaint);
        canvas.drawLine(cx + innerGap, cy, cx + armLen, cy, reticlePaint);
        canvas.drawLine(cx, cy - armLen, cx, cy - innerGap, reticlePaint);
        canvas.drawLine(cx, cy + innerGap, cx, cy + armLen, reticlePaint);
    }

    private void drawHorizonBandAndCardinals(Canvas canvas, int width, int height) {
        if (!skyDomeEnabled) {
            float ux = rotationMatrix[6];
            float uy = -rotationMatrix[7];
            float upNorm = (float) Math.hypot(ux, uy);
            float downX = upNorm > 1e-4f ? -ux / upNorm : 0f;
            float downY = upNorm > 1e-4f ? -uy / upNorm : 1f;
            float diagSpan = (float) Math.hypot(width, height) * 1.8f;

            terrainPath.reset();
            boolean started = false;
            float firstX = 0f;
            float firstY = 0f;
            float lastX = 0f;
            float lastY = 0f;

            double centerAz = centerAzEl[0];
            for (int offsetDeg = -110; offsetDeg <= 110; offsetDeg += 5) {
                double az = ((centerAz + offsetDeg) % 360.0 + 360.0) % 360.0;
                if (AstronomicalConverter.projectHorizontalToScreen(
                        az, 0.0, rotationMatrix, width, height, verticalFovDeg, scratchXy)) {
                    if (!started) {
                        terrainPath.moveTo(scratchXy[0], scratchXy[1]);
                        firstX = scratchXy[0];
                        firstY = scratchXy[1];
                        started = true;
                    } else {
                        terrainPath.lineTo(scratchXy[0], scratchXy[1]);
                    }
                    lastX = scratchXy[0];
                    lastY = scratchXy[1];
                }
            }

            if (started) {
                canvas.drawPath(terrainPath, gridPaint);
                if (!visibleOnlyMode) {
                    // Distinct darker ground tint below 0° in All-Sky X-Ray Camera AR mode
                    terrainPath.lineTo(lastX + downX * diagSpan, lastY + downY * diagSpan);
                    terrainPath.lineTo(firstX + downX * diagSpan, firstY + downY * diagSpan);
                    terrainPath.close();
                    terrainFillPaint.setColor(redLightMode ? 0x52180204 : 0x5201030A);
                    canvas.drawPath(terrainPath, terrainFillPaint);
                }
            }
        }

        for (int i = 0; i < CARDINALS.length; i++) {
            double az = i * 45.0;
            if (AstronomicalConverter.projectHorizontalToScreen(
                    az, 1.4, rotationMatrix, width, height, verticalFovDeg, scratchXy)) {
                canvas.drawText(CARDINALS[i], scratchXy[0], scratchXy[1], cardinalPaint);
            }
        }
    }

    private void drawEclipticArc(Canvas canvas, int width, int height) {
        float prevX = 0f;
        float prevY = 0f;
        boolean hasPrev = false;

        for (int lon = 0; lon <= 360; lon += 10) {
            double[] azEl = AstronomicalConverter.eclipticToHorizontal(
                    lon % 360, 0.0, observerLatDeg, observerLonDeg, targetUtcMillis
            );
            if (visibleOnlyMode && azEl[1] <= 0.0) {
                hasPrev = false;
                continue;
            }
            boolean visible = projectCelestial(azEl[0], azEl[1], width, height, scratchXy);
            if (visible && hasPrev) {
                canvas.drawLine(prevX, prevY, scratchXy[0], scratchXy[1], eclipticPaint);
            }
            prevX = scratchXy[0];
            prevY = scratchXy[1];
            hasPrev = visible;
        }
    }

    private static boolean hasAnyStarAboveHorizon(Constellation c) {
        List<Constellation.Node> nodes = c.getNodes();
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).getElevationDeg() >= 0.0) {
                return true;
            }
        }
        ConstellationArt art = c.getArtwork();
        if (art != null) {
            if (art.getAnchor1().getElevationDeg() >= 0.0
                    || art.getAnchor2().getElevationDeg() >= 0.0
                    || art.getAnchor3().getElevationDeg() >= 0.0) {
                return true;
            }
        }
        return nodes.isEmpty() && c.getElevationDeg() >= 0.0;
    }

    /**
     * Selects the single nearest visible constellation to ({@code centerAzDeg}, {@code centerElDeg})
     * by computing exact minimum angular separation against ALL asterism vertices and ALL edge
     * segment midpoints (with a small centroid tie-breaker so compact constellations like PUPPIS
     * beat sprawling neighbors like CARINA when targeting shared boundary stars such as Naos).
     */
    public static int computeClosestConstellationIndex(
            @NonNull List<Constellation> constellations,
            double centerAzDeg,
            double centerElDeg,
            double thresholdDeg,
            boolean visibleOnlyMode,
            @Nullable CelestialBody guidedTarget
    ) {
        int desiredIdx = -1;
        double bestScore = Double.MAX_VALUE;

        for (int i = 0; i < constellations.size(); i++) {
            Constellation c = constellations.get(i);
            if (visibleOnlyMode && !hasAnyStarAboveHorizon(c)) {
                continue;
            }
            boolean isGuided = (c == guidedTarget);
            double centroidSep = AstronomicalConverter.angularSeparationDeg(
                    centerAzDeg, centerElDeg, c.getAzimuthDeg(), c.getElevationDeg()
            );
            double minFeatureSep = centroidSep;

            // Evaluate ALL asterism vertices
            List<Constellation.Node> nodes = c.getNodes();
            for (int n = 0; n < nodes.size(); n++) {
                Constellation.Node node = nodes.get(n);
                double sep = AstronomicalConverter.angularSeparationDeg(
                        centerAzDeg, centerElDeg, node.getAzimuthDeg(), node.getElevationDeg()
                );
                if (sep < minFeatureSep) {
                    minFeatureSep = sep;
                }
            }

            // Evaluate ALL asterism edge segment midpoints in 3D unit-vector space (360-wrap safe)
            List<Constellation.Edge> edges = c.getEdges();
            for (int e = 0; e < edges.size(); e++) {
                Constellation.Edge edge = edges.get(e);
                Constellation.Node n1 = nodes.get(edge.getFromIndex());
                Constellation.Node n2 = nodes.get(edge.getToIndex());

                double az1 = Math.toRadians(n1.getAzimuthDeg());
                double el1 = Math.toRadians(n1.getElevationDeg());
                double az2 = Math.toRadians(n2.getAzimuthDeg());
                double el2 = Math.toRadians(n2.getElevationDeg());

                double mx = Math.cos(el1) * Math.sin(az1) + Math.cos(el2) * Math.sin(az2);
                double my = Math.cos(el1) * Math.cos(az1) + Math.cos(el2) * Math.cos(az2);
                double mz = Math.sin(el1) + Math.sin(el2);
                double mNorm = Math.sqrt(mx * mx + my * my + mz * mz);
                if (mNorm > 1e-6) {
                    double midElDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, mz / mNorm))));
                    double midAzDeg = (Math.toDegrees(Math.atan2(mx, my)) + 360.0) % 360.0;
                    double midSep = AstronomicalConverter.angularSeparationDeg(
                            centerAzDeg, centerElDeg, midAzDeg, midElDeg
                    );
                    if (midSep < minFeatureSep) {
                        minFeatureSep = midSep;
                    }
                }
            }

            if (!isGuided && minFeatureSep > thresholdDeg) {
                continue;
            }
            double score = isGuided ? -1.0 : (minFeatureSep + 0.08 * centroidSep);
            if (score < bestScore) {
                bestScore = score;
                desiredIdx = i;
            }
        }
        return desiredIdx;
    }

    private boolean drawConstellationsWithProximityAnimation(Canvas canvas, int width, int height) {
        long nowMs = SystemClock.uptimeMillis();
        float dtSec = lastAnimFrameMillis == 0L ? 0.016f : Math.min(0.08f, (nowMs - lastAnimFrameMillis) / 1000f);
        lastAnimFrameMillis = nowMs;

        // Enforce strict angular threshold (12°–15°) around center crosshair, capped strictly to ONE active constellation
        double thresholdDeg = Math.max(12.0, Math.min(15.0, verticalFovDeg * 0.21));
        int desiredIdx = computeClosestConstellationIndex(
                constellations, centerAzEl[0], centerAzEl[1], thresholdDeg, visibleOnlyMode, guidedTarget
        );

        // Single-slot transition state machine: strictly fade outgoing constellation to 0.0 BEFORE fading in incoming one
        if (activeConstellationIndex < 0 || activeConstellationIndex >= constellations.size()) {
            activeConstellationIndex = desiredIdx;
            activeConstellationAlpha = 0f;
        }

        boolean stillAnimating = false;
        if (activeConstellationIndex >= 0) {
            boolean targetingActive = (activeConstellationIndex == desiredIdx);
            if (targetingActive) {
                if (activeConstellationAlpha < 0.995f) {
                    activeConstellationAlpha = Math.min(1.0f, activeConstellationAlpha + 2.4f * dtSec);
                    stillAnimating = true;
                } else {
                    activeConstellationAlpha = 1.0f;
                }
            } else {
                if (activeConstellationAlpha > 0.005f) {
                    activeConstellationAlpha = Math.max(0.0f, activeConstellationAlpha - 3.2f * dtSec);
                    stillAnimating = true;
                } else {
                    activeConstellationAlpha = 0f;
                    activeConstellationIndex = desiredIdx;
                    if (activeConstellationIndex >= 0) {
                        stillAnimating = true;
                    }
                }
            }

            if (activeConstellationIndex >= 0 && activeConstellationAlpha > 0.01f) {
                drawSingleConstellation(
                        canvas, constellations.get(activeConstellationIndex), activeConstellationAlpha, width, height
                );
            }
        }
        return stillAnimating;
    }

    private void drawSingleConstellation(Canvas canvas, Constellation c, float revealProgress, int width, int height) {
        List<Constellation.Node> nodes = c.getNodes();

        float nodeMinX = Float.MAX_VALUE;
        float nodeMaxX = -Float.MAX_VALUE;
        float nodeMinY = Float.MAX_VALUE;
        float nodeMaxY = -Float.MAX_VALUE;
        int validNodes = 0;
        for (int i = 0; i < nodes.size(); i++) {
            Constellation.Node node = nodes.get(i);
            if (projectCelestial(node.getAzimuthDeg(), node.getElevationDeg(), width, height, scratchXy)) {
                nodeMinX = Math.min(nodeMinX, scratchXy[0]);
                nodeMaxX = Math.max(nodeMaxX, scratchXy[0]);
                nodeMinY = Math.min(nodeMinY, scratchXy[1]);
                nodeMaxY = Math.max(nodeMaxY, scratchXy[1]);
                validNodes++;
            }
        }
        float asterismSpanPx = validNodes >= 2
                ? (float) Math.hypot(nodeMaxX - nodeMinX, nodeMaxY - nodeMinY)
                : 0f;

        // 1. Stellarium Western Illustrated Artwork faded, warped via 3-point HIP Matrix & clamped snugly to stick lines
        float artAlphaT = Math.max(0f, Math.min(1f, (revealProgress - 0.12f) / 0.88f));
        Bitmap drawnBmp = null;
        Matrix drawnMatrix = null;
        RectF drawnBounds = null;
        if (artAlphaT > 0.01f) {
            drawnBmp = drawConstellationArtwork(canvas, c, artAlphaT, width, height, asterismSpanPx);
            if (drawnBmp != null) {
                drawnMatrix = artMatrix;
                drawnBounds = scratchDstRect;
            }
        }

        // 2. Sequential asterism line trace interpolation (0.0 -> 1.0 across edges)
        float density = getResources().getDisplayMetrics().density;
        List<Constellation.Edge> edges = c.getEdges();
        int edgeCount = edges.size();
        float[] edgeCoords = new float[edgeCount * 4];
        int activeEdgeSegs = 0;

        int baseGlowAlpha = redLightMode ? 95 : 110;
        int baseLineAlpha = redLightMode ? 215 : 225;

        for (int i = 0; i < edgeCount; i++) {
            float segT = Math.max(0f, Math.min(1f, revealProgress * edgeCount - i));
            if (segT <= 0.0f) {
                break;
            }

            Constellation.Edge edge = edges.get(i);
            Constellation.Node n1 = nodes.get(edge.getFromIndex());
            Constellation.Node n2 = nodes.get(edge.getToIndex());
            double az1 = n1.getAzimuthDeg();
            double el1 = n1.getElevationDeg();
            double az2 = n2.getAzimuthDeg();
            double el2 = n2.getElevationDeg();
            boolean bothBelow = el1 < 0.0 && el2 < 0.0;
            if (visibleOnlyMode && bothBelow) {
                continue;
            }
            if (visibleOnlyMode && (el1 < 0.0 || el2 < 0.0)) {
                double[] clipped = clipSegmentToHorizon(az1, el1, az2, el2);
                if (el1 < 0.0) {
                    az1 = clipped[0];
                    el1 = clipped[1];
                } else {
                    az2 = clipped[0];
                    el2 = clipped[1];
                }
            }
            boolean v1 = projectCelestial(az1, el1, width, height, scratchXy);
            boolean v2 = projectCelestial(az2, el2, width, height, scratchXy2);
            if (v1 && v2) {
                float endX = scratchXy[0] + (scratchXy2[0] - scratchXy[0]) * segT;
                float endY = scratchXy[1] + (scratchXy2[1] - scratchXy[1]) * segT;
                float depthFactor = bothBelow ? 0.65f : 1.0f;
                constellationGlowPaint.setAlpha(Math.round(baseGlowAlpha * revealProgress * depthFactor));
                constellationLinePaint.setAlpha(Math.round(baseLineAlpha * revealProgress * depthFactor));
                canvas.drawLine(scratchXy[0], scratchXy[1], endX, endY, constellationGlowPaint);
                canvas.drawLine(scratchXy[0], scratchXy[1], endX, endY, constellationLinePaint);

                int base = activeEdgeSegs * 4;
                edgeCoords[base] = scratchXy[0];
                edgeCoords[base + 1] = scratchXy[1];
                edgeCoords[base + 2] = scratchXy2[0];
                edgeCoords[base + 3] = scratchXy2[1];
                activeEdgeSegs++;
            }
        }

        for (int i = 0; i < nodes.size(); i++) {
            Constellation.Node node = nodes.get(i);
            boolean below = node.getElevationDeg() < 0.0;
            if (visibleOnlyMode && below) {
                continue;
            }
            if (projectCelestial(node.getAzimuthDeg(), node.getElevationDeg(), width, height, scratchXy)) {
                float nodeAlphaScale = below ? 0.65f : 1.0f;
                constellationNodePaint.setAlpha(Math.round(230 * revealProgress * nodeAlphaScale));
                canvas.drawCircle(scratchXy[0], scratchXy[1], 2.1f * density, constellationNodePaint);
            }
        }

        if (revealProgress > 0.08f
                && (!visibleOnlyMode || c.getElevationDeg() >= 0.0)
                && projectCelestial(c.getAzimuthDeg(), c.getElevationDeg(), width, height, scratchXy)) {
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (isOnScreen(x, y, width, height)) {
                int labelRgb = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(186, 230, 253);
                int primaryColor = Color.argb(
                        Math.round(235 * revealProgress),
                        Color.red(labelRgb), Color.green(labelRgb), Color.blue(labelRgb)
                );
                String sub = (c.getElevationDeg() <= 0.0 && !visibleOnlyMode) ? "Below Horizon" : null;
                queueCandidateLabel(
                        LABEL_PRIORITY_CONSTELLATION, c.getMagnitude(), c,
                        c.getName().toUpperCase(Locale.US), sub,
                        x + 8f * density, y, y + 12f * density,
                        primaryColor, subLabelPaint.getColor()
                );
            }
        }

        if (activeEdgeSegs > 0 || drawnBounds != null) {
            activeConstellationHits.add(new ActiveConstellationHit(
                    c, drawnBmp, drawnMatrix, drawnBounds, edgeCoords, activeEdgeSegs
            ));
        }
    }

    @Nullable
    private Bitmap drawConstellationArtwork(
            Canvas canvas,
            Constellation c,
            float alphaT,
            int width,
            int height,
            float asterismSpanPx
    ) {
        ConstellationArt art = c.getArtwork();
        if (art == null) {
            return null;
        }
        ConstellationArt.Anchor a1 = art.getAnchor1();
        ConstellationArt.Anchor a2 = art.getAnchor2();
        ConstellationArt.Anchor a3 = art.getAnchor3();

        if (visibleOnlyMode && a1.getElevationDeg() < 0.0 && a2.getElevationDeg() < 0.0 && a3.getElevationDeg() < 0.0) {
            return null;
        }

        boolean v1 = projectCelestial(a1.getAzimuthDeg(), a1.getElevationDeg(), width, height, scratchXy);
        boolean v2 = projectCelestial(a2.getAzimuthDeg(), a2.getElevationDeg(), width, height, scratchXy2);
        boolean v3 = projectCelestial(a3.getAzimuthDeg(), a3.getElevationDeg(), width, height, scratchXy3);
        if (!v1 || !v2 || !v3) {
            return null;
        }

        float minX = Math.min(scratchXy[0], Math.min(scratchXy2[0], scratchXy3[0]));
        float maxX = Math.max(scratchXy[0], Math.max(scratchXy2[0], scratchXy3[0]));
        float minY = Math.min(scratchXy[1], Math.min(scratchXy2[1], scratchXy3[1]));
        float maxY = Math.max(scratchXy[1], Math.max(scratchXy2[1], scratchXy3[1]));
        float margin = Math.max(width, height) * 0.85f;
        if (maxX < -margin || minX > width + margin || maxY < -margin || minY > height + margin) {
            return null;
        }

        float area2 = Math.abs(
                (scratchXy2[0] - scratchXy[0]) * (scratchXy3[1] - scratchXy[1])
                        - (scratchXy3[0] - scratchXy[0]) * (scratchXy2[1] - scratchXy[1])
        );
        if (area2 < 40f) {
            return null;
        }

        Bitmap bmp = artBitmapCache.get(art.getAssetPath());
        if (bmp == null) {
            enqueueArtBitmapDecode(art);
            return null;
        }

        float maxAnchorX = Math.max(a1.getImageX(), Math.max(a2.getImageX(), a3.getImageX()));
        float maxAnchorY = Math.max(a1.getImageY(), Math.max(a2.getImageY(), a3.getImageY()));
        float sx = ConstellationArtResolver.computeAnchorTextureScale(bmp.getWidth(), maxAnchorX, art.getImageWidth());
        float sy = ConstellationArtResolver.computeAnchorTextureScale(bmp.getHeight(), maxAnchorY, art.getImageHeight());

        anchorSrc[0] = a1.getImageX() * sx;
        anchorSrc[1] = a1.getImageY() * sy;
        anchorSrc[2] = a2.getImageX() * sx;
        anchorSrc[3] = a2.getImageY() * sy;
        anchorSrc[4] = a3.getImageX() * sx;
        anchorSrc[5] = a3.getImageY() * sy;

        anchorDst[0] = scratchXy[0];
        anchorDst[1] = scratchXy[1];
        anchorDst[2] = scratchXy2[0];
        anchorDst[3] = scratchXy2[1];
        anchorDst[4] = scratchXy3[0];
        anchorDst[5] = scratchXy3[1];

        artMatrix.reset();
        if (artMatrix.setPolyToPoly(anchorSrc, 0, anchorDst, 0, 3)) {
            scratchSrcRect.set(0f, 0f, bmp.getWidth(), bmp.getHeight());
            artMatrix.mapRect(scratchDstRect, scratchSrcRect);

            Paint paint = skyDomeEnabled ? artScreenPaint : artCameraPaint;
            int maxAlpha = skyDomeEnabled ? 190 : 170;
            paint.setAlpha(Math.round(maxAlpha * alphaT));
            canvas.drawBitmap(bmp, artMatrix, paint);
            return bmp;
        }
        return null;
    }

    private void enqueueArtBitmapDecode(ConstellationArt art) {
        if (artDecodeExecutor.isShutdown()) {
            return;
        }
        String assetPath = art.getAssetPath();
        if (!pendingBitmapLoads.add(assetPath)) {
            return;
        }
        Context appContext = getContext().getApplicationContext();
        artDecodeExecutor.execute(() -> {
            try {
                Bitmap decoded = ConstellationArtResolver.decodeConstellationBitmap(appContext.getAssets(), assetPath);
                if (decoded != null) {
                    applyBlackBackgroundLuminanceAlpha(decoded);
                    artBitmapCache.put(assetPath, decoded);
                    postInvalidate();
                }
            } catch (Exception ignored) {
            } finally {
                pendingBitmapLoads.remove(assetPath);
            }
        });
    }

    private static void applyBlackBackgroundLuminanceAlpha(Bitmap bitmap) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;
            int maxChannel = Math.max(r, Math.max(g, b));
            if (maxChannel <= 6) {
                pixels[i] = 0;
            } else {
                int alpha = Math.min(255, Math.round((maxChannel - 6) * 1.45f));
                pixels[i] = (alpha << 24) | (r << 16) | (g << 8) | b;
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
    }

    private static double[] clipSegmentToHorizon(double az1Deg, double el1Deg, double az2Deg, double el2Deg) {
        double a1 = Math.toRadians(az1Deg);
        double e1 = Math.toRadians(el1Deg);
        double a2 = Math.toRadians(az2Deg);
        double e2 = Math.toRadians(el2Deg);

        double x1 = Math.cos(e1) * Math.sin(a1);
        double y1 = Math.cos(e1) * Math.cos(a1);
        double z1 = Math.sin(e1);

        double x2 = Math.cos(e2) * Math.sin(a2);
        double y2 = Math.cos(e2) * Math.cos(a2);
        double z2 = Math.sin(e2);

        double dz = z2 - z1;
        double t = Math.abs(dz) > 1e-9 ? Math.max(0.0, Math.min(1.0, -z1 / dz)) : 0.5;
        double cx = x1 + t * (x2 - x1);
        double cy = y1 + t * (y2 - y1);
        double clipAz = (Math.toDegrees(Math.atan2(cx, cy)) + 360.0) % 360.0;
        return new double[]{clipAz, 0.0};
    }

    private void drawQuadtreeAndNamedStarfield(Canvas canvas, int width, int height, double maxVisibleMag) {
        float density = getResources().getDisplayMetrics().density;
        projectedQuadCount = 0;

        // 1. Progressive LoD SQLite/Quadtree Cone Query (active from 0.7x to 30.0x, strictly magnitude-filtered)
        if (spatialStarIndex != null) {
            AstronomicalConverter.horizontalToEquatorial(
                    centerAzEl[0], centerAzEl[1], observerLatDeg, observerLonDeg, targetUtcMillis, centerRaDec
            );
            double aspect = (double) width / Math.max(1, height);
            double halfDiagFovDeg = 0.55 * verticalFovDeg * Math.sqrt(1.0 + aspect * aspect);
            int hitCount = spatialStarIndex.queryCone(
                    centerRaDec[0], centerRaDec[1],
                    Math.min(180.0, halfDiagFovDeg + 4.0),
                    maxVisibleMag,
                    quadtreeIndices,
                    MAX_QUADTREE_STARS_PER_FRAME
            );

            for (int i = 0; i < hitCount; i++) {
                int idx = quadtreeIndices[i];
                int hip = spatialStarIndex.getStarHipId(idx);
                if (hip > 0 && namedStarHipSet.contains(hip)) {
                    // Named bright catalog stars render with halos/spikes/labels below
                    continue;
                }
                double raH = spatialStarIndex.getStarRaHours(idx);
                double decD = spatialStarIndex.getStarDecDeg(idx);
                double mag = spatialStarIndex.getStarMagnitude(idx);

                AstronomicalConverter.equatorialToHorizontal(
                        raH, decD, observerLatDeg, observerLonDeg, targetUtcMillis, scratchAzEl
                );
                double azDeg = scratchAzEl[0];
                double elDeg = scratchAzEl[1];
                boolean aboveHorizon = elDeg > 0.0;
                if (visibleOnlyMode && !aboveHorizon) {
                    continue;
                }
                if (!projectCelestial(azDeg, elDeg, width, height, scratchXy)) {
                    continue;
                }
                float x = scratchXy[0];
                float y = scratchXy[1];
                if (!isOnScreen(x, y, width, height)) {
                    continue;
                }

                float magFactor = (float) Math.max(0.08, Math.min(1.0, (12.0 - mag) / 13.0));
                float coreRadius = (0.75f + 2.2f * magFactor) * density;

                float bv = spatialStarIndex.getStarColorIndexBv(idx);
                int spectralColor = redLightMode
                        ? Color.rgb(239, 68, 68)
                        : SpatialStarIndex.bvToSpectralArgb(bv);

                float xRayAlphaScale = aboveHorizon ? 1.0f : 0.58f;
                if (mag < 3.6 && aboveHorizon) {
                    int glowAlpha = Math.round((65 + 100 * magFactor) * xRayAlphaScale);
                    starGlowPaint.setColor(Color.argb(
                            glowAlpha,
                            Color.red(spectralColor),
                            Color.green(spectralColor),
                            Color.blue(spectralColor)
                    ));
                    canvas.drawCircle(x, y, coreRadius * 2.1f, starGlowPaint);
                }
                int alpha = Math.max(45, Math.min(248, Math.round((70 + 178 * magFactor) * xRayAlphaScale)));
                starCorePaint.setColor(Color.argb(
                        alpha,
                        Color.red(spectralColor),
                        Color.green(spectralColor),
                        Color.blue(spectralColor)
                ));
                canvas.drawCircle(x, y, coreRadius, starCorePaint);

                if (projectedQuadCount < MAX_QUADTREE_STARS_PER_FRAME) {
                    projectedQuadIndices[projectedQuadCount] = idx;
                    projectedQuadX[projectedQuadCount] = x;
                    projectedQuadY[projectedQuadCount] = y;
                    projectedQuadCount++;
                }
            }
        }

        // 2. Named / Bayer Landmark Stars & Zoom-Progressive Star Label Reveal
        double zoomX = computeZoomFactor(verticalFovDeg);
        double maxStarLabelMag = computeMaxStarLabelMagnitude(zoomX);
        int starLabelColor = redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(255, 255, 255);

        for (int i = 0; i < stars.size(); i++) {
            Star star = stars.get(i);
            double mag = star.getMagnitude();
            boolean isNamedNav = star.hasProperName();
            if (!isNamedNav && mag > maxVisibleMag) {
                continue;
            }
            if (isNamedNav && mag > Math.max(3.5, maxVisibleMag)) {
                continue;
            }

            boolean aboveHorizon = star.getElevationDeg() > 0.0;
            if (visibleOnlyMode && !aboveHorizon) {
                continue;
            }
            if (!projectCelestial(star.getAzimuthDeg(), star.getElevationDeg(), width, height, scratchXy)) {
                continue;
            }
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (!isOnScreen(x, y, width, height)) {
                continue;
            }

            float magFactor = (float) Math.max(0.18, Math.min(1.0, (6.5 - mag) / 8.0));
            float coreRadius = (1.1f + 3.2f * magFactor) * density;

            boolean alreadyDrawnInQuad = (spatialStarIndex != null && !isNamedNav && mag >= 3.6);
            if (!alreadyDrawnInQuad && (aboveHorizon || !visibleOnlyMode)) {
                int spectralColor = redLightMode
                        ? Color.rgb(239, 68, 68)
                        : getSpectralTintColor(star.getSpectralType());

                float xRayScale = aboveHorizon ? 1.0f : 0.62f;
                if (mag < 3.8) {
                    int glowAlpha = Math.round((90 + 145 * magFactor) * xRayScale);
                    starGlowPaint.setColor(Color.argb(
                            glowAlpha,
                            Color.red(spectralColor),
                            Color.green(spectralColor),
                            Color.blue(spectralColor)
                    ));
                    canvas.drawCircle(x, y, coreRadius * 2.4f, starGlowPaint);
                }

                int coreAlpha = Math.round((145 + 110 * magFactor) * xRayScale);
                starCorePaint.setColor(redLightMode ? Color.rgb(254, 202, 202) : Color.rgb(255, 255, 255));
                starCorePaint.setAlpha(coreAlpha);
                canvas.drawCircle(x, y, coreRadius, starCorePaint);

                if (mag < 1.0 && aboveHorizon) {
                    float spikeLen = coreRadius * 2.5f;
                    canvas.drawLine(x - spikeLen, y, x + spikeLen, y, starSpikePaint);
                    canvas.drawLine(x, y - spikeLen, x, y + spikeLen, starSpikePaint);
                } else if (!aboveHorizon && mag < 2.2) {
                    canvas.drawCircle(x, y, coreRadius + 1.5f * density, belowHorizonRingPaint);
                }
            }

            boolean isExplicitLocked = (star == guidedTarget || star == lastLockedBody);
            String labelText = isNamedNav ? star.getProperName() : star.getName();
            boolean eligibleByTier;
            if (isExplicitLocked) {
                eligibleByTier = true;
            } else if (zoomX < 1.5) {
                eligibleByTier = false; // Normal mode: zero star text clutter
            } else if (zoomX < 6.0) {
                eligibleByTier = isNamedNav && mag <= maxStarLabelMag;
            } else {
                eligibleByTier = !labelText.isEmpty() && mag <= maxStarLabelMag;
            }

            if (eligibleByTier && (aboveHorizon || mag < 1.6 || isExplicitLocked)) {
                String sub = (!aboveHorizon && !visibleOnlyMode) ? "Below Horizon" : null;
                queueCandidateLabel(
                        LABEL_PRIORITY_STAR, mag, star,
                        labelText, sub,
                        x + coreRadius + 5f * density, y + 3.5f * density, y + 14f * density,
                        starLabelColor, subLabelPaint.getColor()
                );
            }
            if (isNamedNav || mag < 3.6 || zoomX >= 6.0) {
                hitTargets.add(new RenderedTarget(star, x, y));
            }
        }

        // 3. Zoom-Progressive Hipparcos (6.0x - 15.0x) & Faint Tycho-2/HIP Catalog Identifiers (15.0x - 30.0x)
        if (zoomX >= 6.0 && spatialStarIndex != null && projectedQuadCount > 0) {
            double minIdentMag = zoomX >= 15.0 ? 3.5 : 3.5;
            for (int i = 0; i < projectedQuadCount && candidateLabelCount < MAX_CANDIDATE_LABELS_PER_FRAME; i++) {
                int idx = projectedQuadIndices[i];
                int hip = spatialStarIndex.getStarHipId(idx);
                if (hip > 0 && namedStarHipSet.contains(hip)) {
                    continue;
                }
                double qMag = spatialStarIndex.getStarMagnitude(idx);
                if (qMag <= minIdentMag || qMag > maxStarLabelMag) {
                    continue;
                }
                if (zoomX < 15.0 && hip <= 0) {
                    // Between 6.0x and 15.0x reveal Hipparcos catalog names cleanly; reveal full TYC ids at 15.0x-30.0x
                    continue;
                }
                String catLabel = spatialStarIndex.getStarCatalogLabel(idx);
                if (catLabel.isEmpty()) {
                    continue;
                }
                queueCandidateLabel(
                        LABEL_PRIORITY_STAR, qMag, null,
                        catLabel, null,
                        projectedQuadX[i] + 4f * density, projectedQuadY[i] + 3f * density, 0f,
                        starLabelColor, subLabelPaint.getColor()
                );
            }
        }
    }

    private void drawDeepSkyObjects(Canvas canvas, int width, int height, double maxDsoMag) {
        float density = getResources().getDisplayMetrics().density;
        double zoomX = computeZoomFactor(verticalFovDeg);
        double maxDsoLabelMag = computeMaxDsoLabelMagnitude(zoomX);
        int dsoCoreColor = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(196, 181, 253);
        int dsoGlowColor = redLightMode ? Color.argb(85, 239, 68, 68) : Color.argb(85, 139, 92, 246);
        int galaxyCoreColor = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(244, 247, 255);
        int galaxyGlowColor = redLightMode ? Color.argb(85, 239, 68, 68) : Color.argb(95, 244, 247, 255);

        for (int i = 0; i < dsos.size(); i++) {
            Dso dso = dsos.get(i);
            double mag = dso.getMagnitude();
            if (mag > maxDsoMag) {
                break;
            }
            if (dso.getName().trim().isEmpty()) {
                continue;
            }
            boolean aboveHorizon = dso.getElevationDeg() > 0.0;
            if (visibleOnlyMode && !aboveHorizon) {
                continue;
            }
            if (!projectCelestial(dso.getAzimuthDeg(), dso.getElevationDeg(), width, height, scratchXy)) {
                continue;
            }
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (!isOnScreen(x, y, width, height)) {
                continue;
            }

            float r = (4.2f + (float) Math.min(18.0, dso.getSizeArcmin() * (30.0 / Math.max(MIN_VERTICAL_FOV_DEG, verticalFovDeg)) * 0.12)) * density;
            String dtype = dso.getDsoType();
            int markerLabelColor;

            if (dso.isGalaxy()) {
                // Crisp white dashed tilted galactic ellipse + soft white inner radial glow
                starGlowPaint.setColor(galaxyGlowColor);
                starCorePaint.setColor(galaxyCoreColor);
                starCorePaint.setAlpha(aboveHorizon ? 225 : 145);
                canvas.save();
                canvas.rotate(-25f, x, y);
                canvas.drawOval(x - r * 1.4f, y - r * 0.65f, x + r * 1.4f, y + r * 0.65f, galaxyPaint);
                canvas.restore();
                canvas.drawCircle(x, y, r * 0.9f, starGlowPaint);
                canvas.drawCircle(x, y, 2.0f * density, starCorePaint);
                markerLabelColor = galaxyCoreColor;
            } else {
                starGlowPaint.setColor(dsoGlowColor);
                starCorePaint.setColor(dsoCoreColor);
                starCorePaint.setAlpha(aboveHorizon ? 210 : 135);
                if ("gc".equals(dtype) || "oc".equals(dtype) || "sfr".equals(dtype)) {
                    // Purple dashed circular reticle + resolved star-cluster core pins
                    float d = r * 0.75f;
                    canvas.drawCircle(x, y, r, dsoPaint);
                    canvas.drawCircle(x, y, 1.8f * density, starCorePaint);
                    canvas.drawCircle(x - d * 0.5f, y - d * 0.4f, 1.2f * density, starCorePaint);
                    canvas.drawCircle(x + d * 0.5f, y + d * 0.3f, 1.2f * density, starCorePaint);
                    canvas.drawCircle(x + d * 0.3f, y - d * 0.5f, 1.1f * density, starCorePaint);
                } else {
                    // Purple dashed reticle + volumetric emission glow + ionized central star pin
                    canvas.drawCircle(x, y, r, dsoPaint);
                    canvas.drawCircle(x, y, r * 1.15f, starGlowPaint);
                    canvas.drawCircle(x, y, 1.8f * density, starCorePaint);
                }
                markerLabelColor = dsoCoreColor;
            }

            boolean isExplicitLocked = (dso == guidedTarget || dso == lastLockedBody);
            if (isExplicitLocked || (zoomX >= 1.5 && mag <= maxDsoLabelMag)) {
                queueCandidateLabel(
                        LABEL_PRIORITY_DSO, mag, dso,
                        dso.getName(), null,
                        x + r + 5f * density, y + 3f * density, 0f,
                        markerLabelColor, subLabelPaint.getColor()
                );
            }
            hitTargets.add(new RenderedTarget(dso, x, y));
        }
    }

    private void drawPlanet(Canvas canvas, Planet planet, int width, int height) {
        boolean aboveHorizon = planet.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!projectCelestial(planet.getAzimuthDeg(), planet.getElevationDeg(), width, height, scratchXy)) {
            return;
        }
        float x = scratchXy[0];
        float y = scratchXy[1];
        float density = getResources().getDisplayMetrics().density;
        float radius = 6.5f * density;
        if (!isNearScreen(x, y, width, height, radius * 3.0f)) {
            return;
        }

        int planetColor = redLightMode ? Color.rgb(239, 68, 68) : Color.parseColor(planet.getColorHex());
        String id = planet.getId();
        boolean isVenus = "planet_venus".equals(id);
        int baseGlowAlpha = isVenus ? 155 : 105;
        float horizonAlphaFactor = aboveHorizon ? 1.0f : (155f / 255f);
        int coreAlpha = aboveHorizon ? 255 : 155;
        int glowAlpha = Math.round(baseGlowAlpha * horizonAlphaFactor);
        float glowRadius = isVenus ? radius * 2.7f : radius * 2.2f;

        planetGlowPaint.setColor(Color.argb(glowAlpha, Color.red(planetColor), Color.green(planetColor), Color.blue(planetColor)));
        planetCorePaint.setColor(planetColor);
        planetCorePaint.setAlpha(coreAlpha);

        canvas.drawCircle(x, y, glowRadius, planetGlowPaint);
        canvas.drawCircle(x, y, radius, planetCorePaint);
        planetCorePaint.setAlpha(255);

        if ("planet_jupiter".equals(id)) {
            // Subtle terracotta-amber equatorial belt across Jupiter's cream disc
            int bandAlpha = Math.round((redLightMode ? 140 : 175) * horizonAlphaFactor);
            planetRingPaint.setColor(redLightMode
                    ? Color.argb(bandAlpha, 185, 28, 28)
                    : Color.argb(bandAlpha, 192, 108, 68));
            planetRingPaint.setStrokeWidth(1.5f * density);
            canvas.save();
            canvas.rotate(-12f, x, y);
            canvas.drawLine(x - radius * 0.86f, y - radius * 0.22f, x + radius * 0.86f, y - radius * 0.22f, planetRingPaint);
            canvas.drawLine(x - radius * 0.82f, y + radius * 0.24f, x + radius * 0.82f, y + radius * 0.24f, planetRingPaint);
            canvas.restore();
            planetRingPaint.setStrokeWidth(1.6f * density);
        }

        if ("planet_saturn".equals(id)) {
            planetRingPaint.setColor(Color.argb(coreAlpha, Color.red(planetColor), Color.green(planetColor), Color.blue(planetColor)));
            canvas.save();
            canvas.rotate(-22f, x, y);
            canvas.drawOval(x - radius * 2.1f, y - radius * 0.6f, x + radius * 2.1f, y + radius * 0.6f, planetRingPaint);
            canvas.restore();
        } else if ("planet_uranus".equals(id)) {
            planetRingPaint.setColor(Color.argb(Math.round(140 * horizonAlphaFactor), Color.red(planetColor), Color.green(planetColor), Color.blue(planetColor)));
            canvas.save();
            canvas.rotate(75f, x, y);
            canvas.drawOval(x - radius * 1.65f, y - radius * 0.42f, x + radius * 1.65f, y + radius * 0.42f, planetRingPaint);
            canvas.restore();
        }

        String subText = (!aboveHorizon && !visibleOnlyMode)
                ? "Below Horizon"
                : String.format(Locale.US, "%.2f AU • MAG %.1f", planet.getDistanceAu(), planet.getMagnitude());
        queueCandidateLabel(
                LABEL_PRIORITY_SOLAR_SYSTEM, planet.getMagnitude(), planet,
                planet.getName(), subText,
                x + radius + 8f * density, y + 3f * density, y + 15f * density,
                planetColor, subLabelPaint.getColor()
        );
        hitTargets.add(new RenderedTarget(planet, x, y));
    }

    private void drawSun(Canvas canvas, Sun sun, int width, int height) {
        boolean aboveHorizon = sun.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!projectCelestial(sun.getAzimuthDeg(), sun.getElevationDeg(), width, height, scratchXy)) {
            return;
        }
        float x = scratchXy[0];
        float y = scratchXy[1];
        float density = getResources().getDisplayMetrics().density;
        float coreRadius = 11f * density;
        if (!isNearScreen(x, y, width, height, coreRadius * 3.5f)) {
            return;
        }

        float horizonAlphaFactor = aboveHorizon ? 1.0f : (155f / 255f);
        int coreAlpha = aboveHorizon ? 255 : 155;
        int outerAlpha = Math.round((redLightMode ? 0x66 : 0x73) * horizonAlphaFactor);
        int innerAlpha = Math.round((redLightMode ? 0xCC : 0xE6) * horizonAlphaFactor);

        sunCoronaOuterPaint.setColor(redLightMode
                ? Color.argb(outerAlpha, 220, 38, 38)
                : Color.argb(outerAlpha, 255, 111, 0));
        sunCoronaInnerPaint.setColor(redLightMode
                ? Color.argb(innerAlpha, 239, 68, 68)
                : Color.argb(innerAlpha, 255, 179, 0));
        sunCorePaint.setColor(redLightMode ? 0xFFFECACA : 0xFFFFF4B8);
        sunCorePaint.setAlpha(coreAlpha);

        canvas.drawCircle(x, y, coreRadius * 3.0f, sunCoronaOuterPaint);
        canvas.drawCircle(x, y, coreRadius * 1.65f, sunCoronaInnerPaint);
        canvas.drawCircle(x, y, coreRadius, sunCorePaint);
        sunCorePaint.setAlpha(255);

        int sunLabelColor = redLightMode ? Color.rgb(252, 165, 165) : 0xFFFFF4B8;
        String sunSubText = (!aboveHorizon && !visibleOnlyMode)
                ? "Below Horizon"
                : String.format(Locale.US, "EL %+.0f° • %.3f AU", sun.getElevationDeg(), sun.getDistanceAu());
        queueCandidateLabel(
                LABEL_PRIORITY_SOLAR_SYSTEM, -26.7, sun,
                "Sun", sunSubText,
                x + coreRadius + 10f * density, y + 3f * density, y + 15f * density,
                sunLabelColor, subLabelPaint.getColor()
        );
        hitTargets.add(new RenderedTarget(sun, x, y));
    }

    private void drawMoon(Canvas canvas, Moon moon, int width, int height) {
        boolean aboveHorizon = moon.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!projectCelestial(moon.getAzimuthDeg(), moon.getElevationDeg(), width, height, scratchXy)) {
            return;
        }
        float x = scratchXy[0];
        float y = scratchXy[1];
        float density = getResources().getDisplayMetrics().density;
        float radius = 9.5f * density;
        if (!isNearScreen(x, y, width, height, radius * 3.0f)) {
            return;
        }

        int moonColor = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(232, 236, 245);
        int moonShadowColor = redLightMode ? 0xE03A070B : 0xEA1A2030;

        float moonAlphaScale = aboveHorizon ? 1.0f : (155f / 255f);
        planetGlowPaint.setColor(Color.argb(Math.round(85 * moonAlphaScale), Color.red(moonColor), Color.green(moonColor), Color.blue(moonColor)));
        planetCorePaint.setColor(moonColor);
        moonShadowPaint.setColor(moonShadowColor);

        canvas.drawCircle(x, y, radius * 2.1f, planetGlowPaint);
        drawMoonPhaseDisc(canvas, moon, x, y, radius, density, moonAlphaScale);

        String moonPrimaryLabel = String.format(
                Locale.US, "Moon • %s %.0f%%", moon.getPhaseName(), moon.getIlluminationPercent()
        );
        String moonSubText = (!aboveHorizon && !visibleOnlyMode)
                ? "Below Horizon"
                : String.format(Locale.US, "EL %+.0f° • %,.0f km", moon.getElevationDeg(), moon.getDistanceKm());
        queueCandidateLabel(
                LABEL_PRIORITY_SOLAR_SYSTEM, -12.7, moon,
                moonPrimaryLabel, moonSubText,
                x + radius + 8f * density, y + 3f * density, y + 15f * density,
                moonColor, subLabelPaint.getColor()
        );
        hitTargets.add(new RenderedTarget(moon, x, y));
    }

    private void drawMoonPhaseDisc(
            @NonNull Canvas canvas,
            @NonNull Moon moon,
            float cx,
            float cy,
            float r,
            float density,
            float alphaScale
    ) {
        int savedShadowAlpha = moonShadowPaint.getAlpha();
        int savedCoreAlpha = planetCorePaint.getAlpha();
        moonShadowPaint.setAlpha(Math.round(savedShadowAlpha * alphaScale));
        planetCorePaint.setAlpha(Math.round(255 * alphaScale));

        float litScreenAngleDeg = computeScreenSunDirectionAtMoonDeg(moon);
        canvas.save();
        canvas.rotate(litScreenAngleDeg, cx, cy);

        // Dark lunar night side disc
        canvas.drawCircle(cx, cy, r, moonShadowPaint);

        double frac = Math.max(0.0, Math.min(1.0, moon.getIlluminationPercent() / 100.0));
        if (frac >= 0.99) {
            canvas.drawCircle(cx, cy, r, planetCorePaint);
        } else if (frac > 0.01) {
            moonPhasePath.reset();
            moonOvalRect.set(cx - r, cy - r, cx + r, cy + r);
            moonPhasePath.arcTo(moonOvalRect, -90f, 180f, false);

            float terminatorRx = (float) (r * Math.abs(2.0 * frac - 1.0));
            if (terminatorRx < 0.35f) {
                moonPhasePath.lineTo(cx, cy - r);
            } else {
                moonOvalRect.set(cx - terminatorRx, cy - r, cx + terminatorRx, cy + r);
                float sweep = frac < 0.5 ? -180f : 180f;
                moonPhasePath.arcTo(moonOvalRect, 90f, sweep, false);
            }
            moonPhasePath.close();
            canvas.drawPath(moonPhasePath, planetCorePaint);
        }

        // Subtle limb outline so shadowed New/Crescent edge remains crisp against sky dome
        planetRingPaint.setColor(Color.argb(Math.round(130 * alphaScale), Color.red(planetCorePaint.getColor()),
                Color.green(planetCorePaint.getColor()), Color.blue(planetCorePaint.getColor())));
        planetRingPaint.setStrokeWidth(0.9f * density);
        canvas.drawCircle(cx, cy, r, planetRingPaint);
        planetRingPaint.setStrokeWidth(1.6f * density);

        canvas.restore();
        moonShadowPaint.setAlpha(savedShadowAlpha);
        planetCorePaint.setAlpha(savedCoreAlpha);
    }

    /**
     * Projects the 3D Moon->Sun sky tangent direction through the device's live 3x3 rotation matrix
     * so the illuminated crescent/gibbous side aligns accurately with the real sky and phone roll.
     */
    private float computeScreenSunDirectionAtMoonDeg(@NonNull Moon moon) {
        double mAz = Math.toRadians(moon.getAzimuthDeg());
        double mEl = Math.toRadians(moon.getElevationDeg());
        double sAz = Math.toRadians(moon.getSunAzimuthDeg());
        double sEl = Math.toRadians(moon.getSunElevationDeg());

        double mx = Math.cos(mEl) * Math.sin(mAz);
        double my = Math.cos(mEl) * Math.cos(mAz);
        double mz = Math.sin(mEl);

        double sx = Math.cos(sEl) * Math.sin(sAz);
        double sy = Math.cos(sEl) * Math.cos(sAz);
        double sz = Math.sin(sEl);

        double dot = sx * mx + sy * my + sz * mz;
        double tx = sx - dot * mx;
        double ty = sy - dot * my;
        double tz = sz - dot * mz;
        double tNorm = Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (tNorm < 1e-6) {
            return (float) (moon.getBrightLimbAngleFromZenithDeg() - 90.0);
        }
        tx /= tNorm;
        ty /= tNorm;
        tz /= tNorm;

        // Transform world tangent into device coordinates (R^T * t)
        double dx = rotationMatrix[0] * tx + rotationMatrix[3] * ty + rotationMatrix[6] * tz;
        double dy = rotationMatrix[1] * tx + rotationMatrix[4] * ty + rotationMatrix[7] * tz;
        return (float) Math.toDegrees(Math.atan2(-dy, dx));
    }

    private void drawSatellite(Canvas canvas, Satellite sat, int width, int height) {
        boolean aboveHorizon = sat.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }

        drawOrbitalTrajectoryArc(canvas, sat, width, height, aboveHorizon);

        if (!AstronomicalConverter.projectHorizontalToScreen(
                sat.getAzimuthDeg(), sat.getElevationDeg(), rotationMatrix, width, height,
                verticalFovDeg, scratchXy)) {
            return;
        }
        float x = scratchXy[0];
        float y = scratchXy[1];
        if (!isOnScreen(x, y, width, height)) {
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        boolean isNavic = sat.getCategory().contains("NavIC");
        int color;
        if (redLightMode) {
            color = isNavic ? Color.rgb(239, 68, 68) : Color.rgb(248, 113, 113);
        } else {
            color = isNavic ? Color.rgb(245, 158, 11) : Color.rgb(52, 211, 153);
        }

        Paint activeSatPaint = aboveHorizon ? satellitePaint : satelliteDashedPaint;
        activeSatPaint.setColor(color);

        float r = 9f * density;
        diamondPath.reset();
        diamondPath.moveTo(x, y - r);
        diamondPath.lineTo(x + r, y);
        diamondPath.lineTo(x, y + r);
        diamondPath.lineTo(x - r, y);
        diamondPath.close();
        canvas.drawPath(diamondPath, activeSatPaint);

        String satSubText = (!aboveHorizon && !visibleOnlyMode)
                ? "Below Horizon"
                : String.format(Locale.US, "%.0f km • EL %.0f°", sat.getAltitudeKm(), sat.getElevationDeg());
        queueCandidateLabel(
                LABEL_PRIORITY_SATELLITE, sat.getMagnitude(), sat,
                sat.getName(), satSubText,
                x + r + 6f * density, y, y + 12f * density,
                color, subLabelPaint.getColor()
        );
        hitTargets.add(new RenderedTarget(sat, x, y));
    }

    private void drawOrbitalTrajectoryArc(
            Canvas canvas,
            Satellite sat,
            int width,
            int height,
            boolean aboveHorizon
    ) {
        List<Satellite.TrajectoryPoint> arc = sat.predictTrajectory(
                observerLatDeg, observerLonDeg, observerAltMeters, targetUtcMillis
        );
        boolean isNavic = sat.getCategory().contains("NavIC");
        int arcColor;
        if (redLightMode) {
            arcColor = Color.argb(aboveHorizon ? 120 : 65, 239, 68, 68);
        } else if (isNavic) {
            arcColor = Color.argb(aboveHorizon ? 130 : 65, 245, 158, 11);
        } else {
            arcColor = Color.argb(aboveHorizon ? 130 : 65, 52, 211, 153);
        }
        trajectoryPaint.setColor(arcColor);

        float prevX = 0f;
        float prevY = 0f;
        boolean hasPrev = false;

        for (Satellite.TrajectoryPoint pt : arc) {
            if (visibleOnlyMode && pt.elevationDeg <= 0.0) {
                hasPrev = false;
                continue;
            }
            boolean vis = AstronomicalConverter.projectHorizontalToScreen(
                    pt.azimuthDeg, pt.elevationDeg, rotationMatrix, width, height,
                    verticalFovDeg, scratchXy2
            );
            if (vis && hasPrev) {
                canvas.drawLine(prevX, prevY, scratchXy2[0], scratchXy2[1], trajectoryPaint);
            }
            prevX = scratchXy2[0];
            prevY = scratchXy2[1];
            hasPrev = vis;
        }
    }

    private void queueCandidateLabel(
            int priority,
            double magnitude,
            @Nullable CelestialBody body,
            @NonNull String text,
            @Nullable String subText,
            float x,
            float y,
            float subY,
            int color,
            int subColor
    ) {
        if (candidateLabelCount >= MAX_CANDIDATE_LABELS_PER_FRAME || text.isEmpty()) {
            return;
        }
        CandidateLabel lbl = labelPool[candidateLabelCount++];
        lbl.priority = priority;
        lbl.magnitude = magnitude;
        lbl.body = body;
        lbl.text = text;
        lbl.subText = subText;
        lbl.x = x;
        lbl.y = y;
        lbl.subY = subY;
        lbl.color = color;
        lbl.subColor = subColor;
    }

    @Nullable
    private RenderedTarget findClosestRenderedTargetNearCenter(int width, int height) {
        float cx = width / 2f;
        float cy = height / 2f;
        float density = getResources().getDisplayMetrics().density;
        float lockRadiusPx = 38f * density;
        float bestDistSq = lockRadiusPx * lockRadiusPx;
        RenderedTarget bestTarget = null;

        for (int i = 0; i < hitTargets.size(); i++) {
            RenderedTarget target = hitTargets.get(i);
            float dx = target.x - cx;
            float dy = target.y - cy;
            float distSq = dx * dx + dy * dy;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestTarget = target;
            }
        }
        return bestTarget;
    }

    @Nullable
    private CelestialBody findClosestTargetNearCenter(int width, int height) {
        RenderedTarget target = findClosestRenderedTargetNearCenter(width, height);
        return target != null ? target.body : null;
    }

    /**
     * Renders sky labels in strict priority order:
     * Locked/Guided target > Solar System bodies > Active Constellation title > Brightest Stars > Satellites > DSOs.
     * Any lower-priority label whose measured RectF (expanded by 4dp padding) overlaps an already-drawn
     * label is skipped until pinch-zoom increases angular screen separation.
     */
    private void flushPriorityLabels(@NonNull Canvas canvas, @Nullable CelestialBody centerLockedBody) {
        if (candidateLabelCount <= 0) {
            return;
        }
        for (int i = 0; i < candidateLabelCount; i++) {
            CandidateLabel lbl = labelPool[i];
            if (lbl.body != null && (lbl.body == guidedTarget || lbl.body == centerLockedBody)) {
                lbl.priority = LABEL_PRIORITY_LOCKED;
            }
        }
        if (candidateLabelCount > 1) {
            Arrays.sort(labelPool, 0, candidateLabelCount, LABEL_PRIORITY_COMPARATOR);
        }

        float density = getResources().getDisplayMetrics().density;
        float padPx = 4f * density;
        int defaultSubColor = subLabelPaint.getColor();

        for (int i = 0; i < candidateLabelCount; i++) {
            CandidateLabel lbl = labelPool[i];
            labelPaint.getTextBounds(lbl.text, 0, lbl.text.length(), scratchTextBounds);
            float primaryWidth = Math.max(labelPaint.measureText(lbl.text), scratchTextBounds.width());
            float left = lbl.x + Math.min(0, scratchTextBounds.left);
            float right = lbl.x + primaryWidth;
            float top = lbl.y + labelPaint.ascent();
            float bottom = lbl.y + labelPaint.descent();

            if (lbl.subText != null && !lbl.subText.isEmpty()) {
                float subW = subLabelPaint.measureText(lbl.subText);
                right = Math.max(right, lbl.x + subW);
                bottom = Math.max(bottom, lbl.subY + subLabelPaint.descent());
            }

            candidateLabelRect.set(left - padPx, top - padPx, right + padPx, bottom + padPx);
            boolean overlaps = false;
            for (int j = 0; j < occupiedLabelCount; j++) {
                if (RectF.intersects(occupiedLabelRects[j], candidateLabelRect)) {
                    overlaps = true;
                    break;
                }
            }
            if (overlaps) {
                continue;
            }

            labelPaint.setColor(lbl.color);
            canvas.drawText(lbl.text, lbl.x, lbl.y, labelPaint);
            if (lbl.subText != null && !lbl.subText.isEmpty()) {
                subLabelPaint.setColor(lbl.subColor);
                canvas.drawText(lbl.subText, lbl.x, lbl.subY, subLabelPaint);
            }
            if (occupiedLabelCount < MAX_OCCUPIED_LABEL_RECTS) {
                occupiedLabelRects[occupiedLabelCount++].set(candidateLabelRect);
            }
        }
        subLabelPaint.setColor(defaultSubColor);
    }

    private void evaluateCrosshairAutoLock(Canvas canvas, int width, int height) {
        float density = getResources().getDisplayMetrics().density;
        RenderedTarget bestTarget = findClosestRenderedTargetNearCenter(width, height);

        CelestialBody locked = bestTarget != null ? bestTarget.body : guidedTarget;
        if (bestTarget != null) {
            float b = 13f * density;
            canvas.drawCircle(bestTarget.x, bestTarget.y, b, lockBracketPaint);
        }

        if (locked != lastLockedBody) {
            lastLockedBody = locked;
            final CelestialBody dispatched = locked;
            post(() -> {
                if (crosshairLockListener != null && lastLockedBody == dispatched) {
                    crosshairLockListener.onCrosshairLockChanged(dispatched);
                }
            });
        }
    }

    /**
     * Formats intuitive directional guidance badge text for the Edge-Orbiting Navigation Guide,
     * combining target name, spherical angular separation, 8-sector screen arrow, and turn cue.
     */
    @NonNull
    public static String formatNavigationGuidanceText(
            @NonNull String targetName,
            double angularSepDeg,
            double dx,
            double dy
    ) {
        if (angularSepDeg <= 5.0) {
            return String.format(Locale.US, "%s • %.1f° ALIGNED", targetName, angularSepDeg);
        }
        double screenDeg = (Math.toDegrees(Math.atan2(-dy, dx)) + 360.0) % 360.0;
        int sector = (int) Math.round(screenDeg / 45.0) % 8;
        final String[] arrows = {"→", "↘", "↓", "↙", "←", "↖", "↑", "↗"};
        final String[] turns = {
                "Turn Right", "Turn Right & Down", "Tilt Down", "Turn Left & Down",
                "Turn Left", "Turn Left & Up", "Tilt Up", "Turn Right & Up"
        };
        if (angularSepDeg >= 25.0) {
            return String.format(Locale.US, "%s • %.0f° %s %s", targetName, angularSepDeg, arrows[sector], turns[sector]);
        }
        return String.format(Locale.US, "%s • %.0f° %s", targetName, angularSepDeg, arrows[sector]);
    }

    /**
     * High-visibility Edge-Orbiting Navigation Guide:
     * - Outside 5°: perimeter directional chevron + glowing 56° bearing arc orbiting ~38% of screen width
     *   with a high-contrast pill badge (`Pluto • 124° ↘ Turn Right & Down`), shrinking smoothly as the
     *   target approaches center.
     * - Within 5°: morphs smoothly into a pulsing concentric target lock ring around the target.
     */
    private boolean drawTargetFinderArrow(Canvas canvas, CelestialBody target, int width, int height) {
        double azRad = Math.toRadians(target.getAzimuthDeg());
        double elRad = Math.toRadians(target.getElevationDeg());
        double cosEl = Math.cos(elRad);

        double wx = cosEl * Math.sin(azRad);
        double wy = cosEl * Math.cos(azRad);
        double wz = Math.sin(elRad);

        double dx = rotationMatrix[0] * wx + rotationMatrix[3] * wy + rotationMatrix[6] * wz;
        double dy = rotationMatrix[1] * wx + rotationMatrix[4] * wy + rotationMatrix[7] * wz;
        double dz = rotationMatrix[2] * wx + rotationMatrix[5] * wy + rotationMatrix[8] * wz;

        double forward = Math.max(-1.0, Math.min(1.0, -dz));
        double angularSepDeg = Math.toDegrees(Math.acos(forward));

        float cx = width / 2f;
        float cy = height / 2f;
        float density = getResources().getDisplayMetrics().density;

        if (angularSepDeg <= 5.0) {
            float tx = cx;
            float ty = cy;
            if (projectCelestial(target.getAzimuthDeg(), target.getElevationDeg(), width, height, scratchXy)) {
                tx = scratchXy[0];
                ty = scratchXy[1];
            }
            float phase = (SystemClock.uptimeMillis() % 1300L) / 1300f;
            float baseRing = 18f * density;
            float pulseRadius = baseRing + phase * 18f * density;
            int pulseAlpha = Math.round(230f * (1.0f - phase));

            guideLockPulsePaint.setAlpha(235);
            canvas.drawCircle(tx, ty, baseRing, guideLockPulsePaint);
            guideLockPulsePaint.setAlpha(pulseAlpha);
            canvas.drawCircle(tx, ty, pulseRadius, guideLockPulsePaint);

            String alignedText = formatNavigationGuidanceText(target.getName(), angularSepDeg, dx, dy);
            drawGuideBadgePill(canvas, alignedText, tx, ty + baseRing + 20f * density, width, height, density);
            return true;
        }

        double len2d = Math.hypot(dx, dy);
        double dirX = len2d > 1e-5 ? dx / len2d : 0.0;
        double dirY = len2d > 1e-5 ? -dy / len2d : -1.0;
        double angleRad = Math.atan2(dirY, dirX);
        float angleDeg = (float) Math.toDegrees(angleRad);

        float fullOrbitRadius = Math.min(width * 0.38f, height * 0.33f);
        float closeOrbitRadius = 28f * density;
        float shrinkT = (float) Math.max(0.0, Math.min(1.0, (angularSepDeg - 5.0) / 10.0));
        float orbitRadius = closeOrbitRadius + (fullOrbitRadius - closeOrbitRadius) * shrinkT;
        float chevronScale = 0.65f + 0.35f * shrinkT;

        // Subtle orbit guide ring + glowing 56° directional sweep arc
        canvas.drawCircle(cx, cy, orbitRadius, guideOrbitPaint);
        guideArcRect.set(cx - orbitRadius, cy - orbitRadius, cx + orbitRadius, cy + orbitRadius);
        canvas.drawArc(guideArcRect, angleDeg - 28f, 56f, false, guideArcGlowPaint);
        canvas.drawArc(guideArcRect, angleDeg - 28f, 56f, false, guideArcPaint);

        // Perimeter directional chevron pointing cleanly toward the target's spherical bearing
        float tipDist = orbitRadius + 14f * density * chevronScale;
        float rearDist = orbitRadius - 4f * density * chevronScale;
        float notchDist = orbitRadius + 2.5f * density * chevronScale;
        double wingSpread = 0.145;

        float tipX = cx + (float) (Math.cos(angleRad) * tipDist);
        float tipY = cy + (float) (Math.sin(angleRad) * tipDist);
        float leftX = cx + (float) (Math.cos(angleRad - wingSpread) * rearDist);
        float leftY = cy + (float) (Math.sin(angleRad - wingSpread) * rearDist);
        float rightX = cx + (float) (Math.cos(angleRad + wingSpread) * rearDist);
        float rightY = cy + (float) (Math.sin(angleRad + wingSpread) * rearDist);
        float notchX = cx + (float) (Math.cos(angleRad) * notchDist);
        float notchY = cy + (float) (Math.sin(angleRad) * notchDist);

        arrowPath.reset();
        arrowPath.moveTo(tipX, tipY);
        arrowPath.lineTo(leftX, leftY);
        arrowPath.lineTo(notchX, notchY);
        arrowPath.lineTo(rightX, rightY);
        arrowPath.close();
        canvas.drawPath(arrowPath, guideChevronOutlinePaint);
        canvas.drawPath(arrowPath, targetArrowPaint);

        // Crisp readable pill badge positioned inward beside the perimeter chevron
        String guidanceText = formatNavigationGuidanceText(target.getName(), angularSepDeg, dx, dy);
        float badgeOffsetRadius = Math.max(24f * density, orbitRadius - 30f * density);
        float pillCenterX = cx + (float) (Math.cos(angleRad) * badgeOffsetRadius);
        float pillCenterY = cy + (float) (Math.sin(angleRad) * badgeOffsetRadius);
        drawGuideBadgePill(canvas, guidanceText, pillCenterX, pillCenterY, width, height, density);
        return false;
    }

    private void drawGuideBadgePill(
            Canvas canvas,
            String text,
            float centerX,
            float centerY,
            int viewWidth,
            int viewHeight,
            float density
    ) {
        float textW = guidePillTextPaint.measureText(text);
        float padH = 11f * density;
        float pillW = textW + padH * 2f;
        float pillH = 24f * density;
        float safeMargin = 14f * density;
        float topSafe = 86f * density;
        float bottomSafe = Math.max(topSafe + pillH, viewHeight - 132f * density);

        float clampedCenterX = Math.max(safeMargin + pillW * 0.5f, Math.min(viewWidth - safeMargin - pillW * 0.5f, centerX));
        float clampedCenterY = Math.max(topSafe + pillH * 0.5f, Math.min(bottomSafe - pillH * 0.5f, centerY));

        guidePillRect.set(
                clampedCenterX - pillW * 0.5f,
                clampedCenterY - pillH * 0.5f,
                clampedCenterX + pillW * 0.5f,
                clampedCenterY + pillH * 0.5f
        );
        float radius = pillH * 0.5f;
        canvas.drawRoundRect(guidePillRect, radius, radius, guidePillFillPaint);
        canvas.drawRoundRect(guidePillRect, radius, radius, guidePillStrokePaint);

        Paint.FontMetrics fm = guidePillTextPaint.getFontMetrics();
        float baselineY = clampedCenterY - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(text, clampedCenterX, baselineY, guidePillTextPaint);
    }

    private boolean projectCelestial(double azDeg, double trueElDeg, int width, int height, float[] outXy) {
        double apparentElDeg = AstronomicalConverter.applyAtmosphericRefraction(trueElDeg);
        return AstronomicalConverter.projectHorizontalToScreen(
                azDeg, apparentElDeg, rotationMatrix, width, height, verticalFovDeg, outXy
        );
    }

    private static int getSpectralTintColor(String spectralType) {
        if (spectralType == null || spectralType.isEmpty()) {
            return 0xFFCAE8FF;
        }
        char c = Character.toUpperCase(spectralType.charAt(0));
        switch (c) {
            case 'O':
            case 'B':
            case 'A':
                return 0xFFCAE8FF;
            case 'F':
            case 'G':
                return 0xFFFFF4E4;
            case 'K':
            case 'M':
                return 0xFFFFD2A1;
            default:
                return 0xFFCAE8FF;
        }
    }

    private static int getSpectralTintFromCode(int code) {
        switch (code) {
            case 0:
            case 1:
            case 2:
                return 0xFFCAE8FF;
            case 3:
            case 4:
                return 0xFFFFF4E4;
            case 5:
            case 6:
                return 0xFFFFD2A1;
            default:
                return 0xFFCAE8FF;
        }
    }

    private static boolean isOnScreen(float x, float y, int width, int height) {
        return x >= 0 && x <= width && y >= 0 && y <= height;
    }

    private static boolean isNearScreen(float x, float y, int width, int height, float padPx) {
        return x >= -padPx && x <= width + padPx && y >= -padPx && y <= height + padPx;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleGestureDetector.onTouchEvent(event);
        if (scaleGestureDetector.isInProgress()) {
            return true;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            scaleGestureInProgress = false;
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (scaleGestureInProgress) {
                scaleGestureInProgress = false;
                return true;
            }
            if (clickListener != null) {
                float tx = event.getX();
                float ty = event.getY();
                float density = getResources().getDisplayMetrics().density;

                // 1. Point bodies (Stars, DSOs, Planets, Sun, Moon, Satellites)
                float maxRadiusPx = 36f * density;
                float bestDistSq = maxRadiusPx * maxRadiusPx;
                CelestialBody bestBody = null;

                for (int i = 0; i < hitTargets.size(); i++) {
                    RenderedTarget target = hitTargets.get(i);
                    float dx = target.x - tx;
                    float dy = target.y - ty;
                    float distSq = dx * dx + dy * dy;
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        bestBody = target.body;
                    }
                }
                if (bestBody != null) {
                    clickListener.onCelestialBodyClicked(bestBody);
                    performClick();
                    return true;
                }

                // 2. Direct Constellation Artwork alpha-mask & asterism edge segment hit-testing (decoupled from labels)
                CelestialBody artHit = hitTestVisibleConstellation(tx, ty, 20f * density);
                if (artHit != null) {
                    clickListener.onCelestialBodyClicked(artHit);
                    performClick();
                    return true;
                }

                // 3. Fallback hit-testing on any projected quadtree catalog star (enriched via SQLite HIP astrometry)
                CelestialBody quadStarHit = hitTestProjectedQuadtreeStar(tx, ty, 24f * density);
                if (quadStarHit != null) {
                    clickListener.onCelestialBodyClicked(quadStarHit);
                    performClick();
                    return true;
                }
            }
            if (emptySpaceTapListener != null) {
                emptySpaceTapListener.onEmptySpaceTapped();
                performClick();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    @Nullable
    private CelestialBody hitTestProjectedQuadtreeStar(float tx, float ty, float maxRadiusPx) {
        if (spatialStarIndex == null || projectedQuadCount <= 0 || (!hasGnssFix && !hasProvisionalContext)) {
            return null;
        }
        float bestDistSq = maxRadiusPx * maxRadiusPx;
        int bestIdx = -1;
        for (int i = 0; i < projectedQuadCount; i++) {
            float dx = projectedQuadX[i] - tx;
            float dy = projectedQuadY[i] - ty;
            float distSq = dx * dx + dy * dy;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestIdx = projectedQuadIndices[i];
            }
        }
        if (bestIdx < 0) {
            return null;
        }
        int hip = spatialStarIndex.getStarHipId(bestIdx);
        String tyc = spatialStarIndex.getStarTycString(bestIdx);
        double raH = spatialStarIndex.getStarRaHours(bestIdx);
        double decD = spatialStarIndex.getStarDecDeg(bestIdx);
        double mag = spatialStarIndex.getStarMagnitude(bestIdx);
        int specCode = spatialStarIndex.getStarSpectralCode(bestIdx);
        String specStr = specCode >= 0 && specCode < SpatialStarIndex.SPECTRAL_CHARS.length
                ? String.valueOf(SpatialStarIndex.SPECTRAL_CHARS[specCode])
                : "F";
        String label = spatialStarIndex.getStarCatalogLabel(bestIdx);
        if (label.isEmpty()) {
            label = "Catalog Star";
        }
        String starId = hip > 0
                ? ("star_hip_" + hip)
                : (!tyc.isEmpty() ? ("star_tyc_" + tyc.replace(' ', '_')) : ("star_idx_" + bestIdx));
        Star star = new Star(
                starId,
                hip,
                label,
                "",
                label,
                raH,
                decD,
                mag,
                specStr,
                0.0,
                "Celestial Sphere",
                "Verified Hipparcos/Tycho-2 catalog star. Loading astrometric record…"
        );
        star.updateHorizontalCoordinates(observerLatDeg, observerLonDeg, observerAltMeters, targetUtcMillis);
        return star;
    }

    @Nullable
    private CelestialBody hitTestVisibleConstellation(float tx, float ty, float maxEdgeDistPx) {
        float maxDistSq = maxEdgeDistPx * maxEdgeDistPx;
        float[] pt = new float[2];

        for (int i = activeConstellationHits.size() - 1; i >= 0; i--) {
            ActiveConstellationHit hit = activeConstellationHits.get(i);

            // Check screen-space bounding box first, then warped Stellarium artwork pixel alpha
            if (hit.bitmap != null && hit.hasValidBounds && hit.screenBounds.contains(tx, ty)) {
                pt[0] = tx;
                pt[1] = ty;
                hit.inverseMatrix.mapPoints(pt);
                int bx = Math.round(pt[0]);
                int by = Math.round(pt[1]);
                if (bx >= 0 && bx < hit.bitmap.getWidth() && by >= 0 && by < hit.bitmap.getHeight()) {
                    int alpha = Color.alpha(hit.bitmap.getPixel(bx, by));
                    if (alpha > 18) {
                        return hit.constellation;
                    }
                }
            }

            // Check distance to any visible asterism line segment
            for (int e = 0; e < hit.edgeCount; e++) {
                int base = e * 4;
                if (pointToSegmentDistSq(
                        tx, ty,
                        hit.edgeCoords[base], hit.edgeCoords[base + 1],
                        hit.edgeCoords[base + 2], hit.edgeCoords[base + 3]) <= maxDistSq) {
                    return hit.constellation;
                }
            }
        }
        return null;
    }

    private static float pointToSegmentDistSq(float px, float py, float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float lenSq = dx * dx + dy * dy;
        if (lenSq < 1e-4f) {
            return (px - x1) * (px - x1) + (py - y1) * (py - y1);
        }
        float t = Math.max(0f, Math.min(1f, ((px - x1) * dx + (py - y1) * dy) / lenSq));
        float projX = x1 + t * dx;
        float projY = y1 + t * dy;
        return (px - projX) * (px - projX) + (py - projY) * (py - projY);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
