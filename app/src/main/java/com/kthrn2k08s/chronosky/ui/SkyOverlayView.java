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
import java.util.Collections;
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
 * - Spatial quadtree dynamic LoD starfield up to magnitude 11.8 during multi-touch pinch-to-zoom (5°–90° FOV)
 * - Messier / NGC Deep Sky Object rendering as optical magnification increases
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
    public static final double MIN_VERTICAL_FOV_DEG = 3.5; // 20.0x magnification relative to 70° wide FOV
    public static final double MAX_VERTICAL_FOV_DEG = 100.0;
    public static final double WIDE_ZOOM_THRESHOLD_FOV_DEG = 65.0;
    public static final int MAX_ACTIVE_CONSTELLATIONS = 1;
    private static final int MAX_ART_DIMENSION_PX = 512;
    private static final int MAX_QUADTREE_STARS_PER_FRAME = 9000;
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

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
    private final Paint planetGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint planetCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint planetRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
    private final Matrix artMatrix = new Matrix();
    private final Path diamondPath = new Path();
    private final Path arrowPath = new Path();
    private final Path terrainPath = new Path();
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
    private List<PointF> brightSpotsNormalized = Collections.emptyList();

    private boolean hasOrientation = false;
    private boolean hasGnssFix = false;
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
                double factor = detector.getScaleFactor();
                if (factor > 0.01) {
                    setVerticalFovDeg(verticalFovDeg / factor);
                }
                return true;
            }
        });

        initPaints();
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

        planetGlowPaint.setStyle(Paint.Style.FILL);
        planetGlowPaint.setMaskFilter(new BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL));
        planetCorePaint.setStyle(Paint.Style.FILL);
        planetRingPaint.setStyle(Paint.Style.STROKE);
        planetRingPaint.setStrokeWidth(1.6f * density);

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
        this.skyOcclusionMask = maskBitmap;
        if (visibleOnlyMode && !skyDomeEnabled) {
            postInvalidate();
        }
    }

    public void setVerticalFovDeg(double fovDeg) {
        double clamped = Math.max(MIN_VERTICAL_FOV_DEG, Math.min(MAX_VERTICAL_FOV_DEG, fovDeg));
        if (Math.abs(clamped - this.verticalFovDeg) > 0.05) {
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
        if (fovDeg >= WIDE_ZOOM_THRESHOLD_FOV_DEG) {
            return 2.5; // Wide zoom: primary landmark stars only
        }
        if (fovDeg >= 25.0) {
            double t = (WIDE_ZOOM_THRESHOLD_FOV_DEG - fovDeg) / (WIDE_ZOOM_THRESHOLD_FOV_DEG - 25.0);
            return 3.2 + 4.6 * t; // 3.2 -> 7.8 mag across medium zoom
        }
        double deepT = Math.max(0.0, Math.min(1.0, (25.0 - fovDeg) / (25.0 - MIN_VERTICAL_FOV_DEG)));
        return 7.8 + 5.0 * deepT; // 7.8 -> 12.8 mag up to 20x telescopic zoom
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
                planets.add((Planet) body);
            } else if (body instanceof Satellite) {
                satellites.add((Satellite) body);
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
     * Progressive Tier-2 hydration appending deeper catalog stars and purified DSOs
     * asynchronously without disturbing already-active Tier-1 landmarks and constellations.
     */
    public void appendCatalogBodies(@NonNull List<CelestialBody> deepBodies) {
        for (int i = 0; i < deepBodies.size(); i++) {
            CelestialBody body = deepBodies.get(i);
            if (body instanceof Star) {
                Star s = (Star) body;
                stars.add(s);
                if (s.getHipId() > 0 && (s.hasProperName() || s.getMagnitude() < 3.6)) {
                    namedStarHipSet.add(s.getHipId());
                }
            } else if (body instanceof Dso) {
                dsos.add((Dso) body);
            }
        }
        invalidate();
    }

    public void setObserverContext(double latDeg, double lonDeg, double altMeters, long targetUtcMillis) {
        this.observerLatDeg = latDeg;
        this.observerLonDeg = lonDeg;
        this.observerAltMeters = altMeters;
        this.targetUtcMillis = targetUtcMillis;
        this.hasGnssFix = true;
        invalidate();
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

        if (hasOrientation) {
            AstronomicalConverter.cameraCenterToHorizontal(rotationMatrix, centerAzEl);
        }

        if (skyDomeEnabled) {
            drawOpaqueSkyDome(canvas, width, height);
        }

        if (!hasOrientation) {
            drawMinimalCrosshair(canvas, width, height);
            return;
        }

        drawHorizonBandAndCardinals(canvas, width, height);

        if (!hasGnssFix) {
            drawMinimalCrosshair(canvas, width, height);
            return;
        }

        hitTargets.clear();
        activeConstellationHits.clear();

        // In Visible Only Camera AR mode (without Sky Dome), mask celestial objects using open-sky mask
        boolean applyOcclusionMask = visibleOnlyMode && !skyDomeEnabled && skyOcclusionMask != null;
        int skyLayerId = -1;
        if (applyOcclusionMask) {
            skyLayerId = canvas.saveLayer(0f, 0f, width, height, null);
        }

        if (showPlanets) {
            drawEclipticArc(canvas, width, height);
        }

        boolean needsAnimationTick = false;
        if (showConstellations) {
            needsAnimationTick = drawConstellationsWithProximityAnimation(canvas, width, height);
        }

        double maxVisibleMag = computeMaxVisibleMagnitude(verticalFovDeg);
        if (showStars) {
            drawQuadtreeAndNamedStarfield(canvas, width, height, maxVisibleMag);
            // Deep Sky Objects require medium/deep magnification (> 1.5x, FOV < 45°) to prevent wide-field clutter
            if (verticalFovDeg < 45.0) {
                drawDeepSkyObjects(canvas, width, height, maxVisibleMag + 1.0);
            }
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

        if (applyOcclusionMask) {
            occlusionDstRect.set(0f, 0f, width, height);
            canvas.drawBitmap(skyOcclusionMask, null, occlusionDstRect, occlusionDstInPaint);
            canvas.restoreToCount(skyLayerId);
        }

        // Foreground HUD guides render crisply above any occlusion mask
        drawMinimalCrosshair(canvas, width, height);
        evaluateCrosshairAutoLock(canvas, width, height);

        if (guidedTarget != null) {
            drawTargetFinderArrow(canvas, guidedTarget, width, height);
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
            belowHorizonRingPaint.setColor(Color.argb(130, 185, 28, 28));
            reticlePaint.setColor(Color.argb(145, 239, 68, 68));
            lockBracketPaint.setColor(Color.rgb(239, 68, 68));
            targetArrowPaint.setColor(Color.rgb(239, 68, 68));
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
            belowHorizonRingPaint.setColor(Color.argb(145, 148, 163, 184));
            reticlePaint.setColor(Color.argb(115, 241, 245, 249));
            lockBracketPaint.setColor(Color.rgb(34, 211, 238));
            targetArrowPaint.setColor(Color.rgb(245, 158, 11));
            subLabelPaint.setColor(Color.rgb(148, 163, 184));
            badgePaint.setColor(Color.rgb(52, 211, 153));
        }
    }

    /**
     * Physically inspired multi-stop Rayleigh/twilight atmospheric Sky Dome gradient
     * paired with an undulating distant mountain horizon silhouette mask below 0°.
     */
    private void drawOpaqueSkyDome(Canvas canvas, int width, int height) {
        double sunElDeg = (hasGnssFix && sunBody != null) ? sunBody.getElevationDeg() : -25.0;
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

        // 1. Stellarium Western Illustrated Artwork faded & warped via 3-point HIP Matrix
        float artAlphaT = Math.max(0f, Math.min(1f, (revealProgress - 0.12f) / 0.88f));
        Bitmap drawnBmp = null;
        Matrix drawnMatrix = null;
        RectF drawnBounds = null;
        if (artAlphaT > 0.01f) {
            drawnBmp = drawConstellationArtwork(canvas, c, artAlphaT, width, height);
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
            boolean bothBelow = n1.getElevationDeg() < 0.0 && n2.getElevationDeg() < 0.0;
            if (visibleOnlyMode && bothBelow) {
                continue;
            }
            boolean v1 = projectCelestial(n1.getAzimuthDeg(), n1.getElevationDeg(), width, height, scratchXy);
            boolean v2 = projectCelestial(n2.getAzimuthDeg(), n2.getElevationDeg(), width, height, scratchXy2);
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
                labelPaint.setColor(Color.argb(
                        Math.round(235 * revealProgress),
                        Color.red(labelRgb), Color.green(labelRgb), Color.blue(labelRgb)
                ));
                canvas.drawText(c.getName().toUpperCase(Locale.US), x + 8f * density, y, labelPaint);
                if (c.getElevationDeg() <= 0.0 && !visibleOnlyMode) {
                    canvas.drawText("Below Horizon", x + 8f * density, y + 12f * density, subLabelPaint);
                }
            }
        }

        if (activeEdgeSegs > 0 || drawnBounds != null) {
            activeConstellationHits.add(new ActiveConstellationHit(
                    c, drawnBmp, drawnMatrix, drawnBounds, edgeCoords, activeEdgeSegs
            ));
        }
    }

    @Nullable
    private Bitmap drawConstellationArtwork(Canvas canvas, Constellation c, float alphaT, int width, int height) {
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

        float sx = (float) bmp.getWidth() / Math.max(1, art.getImageWidth());
        float sy = (float) bmp.getHeight() / Math.max(1, art.getImageHeight());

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
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = calculateInSampleSize(
                        art.getImageWidth(), art.getImageHeight(), MAX_ART_DIMENSION_PX, MAX_ART_DIMENSION_PX
                );
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                opts.inMutable = true;

                Bitmap decoded;
                try (InputStream is = appContext.getAssets().open(assetPath)) {
                    decoded = BitmapFactory.decodeStream(is, null, opts);
                }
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

    private static int calculateInSampleSize(int width, int height, int reqWidth, int reqHeight) {
        int inSampleSize = 1;
        if (height > reqHeight || width > reqWidth) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return inSampleSize;
    }

    private void drawQuadtreeAndNamedStarfield(Canvas canvas, int width, int height, double maxVisibleMag) {
        float density = getResources().getDisplayMetrics().density;
        projectedQuadCount = 0;
        boolean wideFieldOnly = verticalFovDeg >= WIDE_ZOOM_THRESHOLD_FOV_DEG;

        // 1. Dynamic LoD Quadtree Query (skipped at wide FOV where only landmark stars render)
        if (!wideFieldOnly && spatialStarIndex != null) {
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

                int specIdx = spatialStarIndex.getStarSpectralCode(idx);
                int spectralColor = redLightMode
                        ? Color.rgb(239, 68, 68)
                        : getSpectralTintFromCode(specIdx);

                float xRayAlphaScale = aboveHorizon ? 1.0f : 0.58f;
                int alpha = Math.max(40, Math.min(245, Math.round((65 + 180 * magFactor) * xRayAlphaScale)));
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

        // 2. Named / Primary Landmark Stars (Sirius, Vega, Betelgeuse, etc.)
        for (int i = 0; i < stars.size(); i++) {
            Star star = stars.get(i);
            double mag = star.getMagnitude();
            boolean isNamedNav = star.hasProperName();
            if (wideFieldOnly && (!isNamedNav || mag > maxVisibleMag)) {
                if (mag > maxVisibleMag) {
                    break;
                }
                continue;
            }
            if (!isNamedNav && mag > maxVisibleMag) {
                if (spatialStarIndex != null) {
                    continue;
                }
                break;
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

            int spectralColor = redLightMode
                    ? Color.rgb(239, 68, 68)
                    : getSpectralTintColor(star.getSpectralType());

            if (aboveHorizon || !visibleOnlyMode) {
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

            if (isNamedNav && (aboveHorizon || mag < 1.6)) {
                labelPaint.setColor(redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(255, 255, 255));
                canvas.drawText(star.getProperName(), x + coreRadius + 5f * density, y + 3.5f * density, labelPaint);
                if (!aboveHorizon && !visibleOnlyMode) {
                    canvas.drawText("Below Horizon", x + coreRadius + 5f * density, y + 14f * density, subLabelPaint);
                }
                hitTargets.add(new RenderedTarget(star, x, y));
            } else if (mag < 3.6) {
                hitTargets.add(new RenderedTarget(star, x, y));
            }
        }
    }

    private void drawDeepSkyObjects(Canvas canvas, int width, int height, double maxDsoMag) {
        float density = getResources().getDisplayMetrics().density;
        int dsoCoreColor = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(196, 181, 253);
        int dsoGlowColor = redLightMode ? Color.argb(85, 239, 68, 68) : Color.argb(85, 139, 92, 246);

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

            float r = (4.5f + (float) Math.min(7.5, dso.getSizeArcmin() * (30.0 / Math.max(MIN_VERTICAL_FOV_DEG, verticalFovDeg)) * 0.20)) * density;
            String dtype = dso.getDsoType();
            starGlowPaint.setColor(dsoGlowColor);
            starCorePaint.setColor(dsoCoreColor);
            starCorePaint.setAlpha(aboveHorizon ? 210 : 135);

            if (dso.isGalaxy()) {
                // Luminous tilted galactic core + bulge ellipse (never an empty circle)
                canvas.save();
                canvas.rotate(-25f, x, y);
                canvas.drawOval(x - r * 1.4f, y - r * 0.65f, x + r * 1.4f, y + r * 0.65f, dsoPaint);
                canvas.restore();
                canvas.drawCircle(x, y, r * 0.9f, starGlowPaint);
                canvas.drawCircle(x, y, 2.0f * density, starCorePaint);
            } else if ("gc".equals(dtype) || "oc".equals(dtype) || "sfr".equals(dtype)) {
                // Star-cluster micro-asterism diamond reticle + resolved core cluster dots
                float d = r * 0.75f;
                canvas.drawCircle(x, y, 1.8f * density, starCorePaint);
                canvas.drawCircle(x - d * 0.5f, y - d * 0.4f, 1.2f * density, starCorePaint);
                canvas.drawCircle(x + d * 0.5f, y + d * 0.3f, 1.2f * density, starCorePaint);
                canvas.drawCircle(x + d * 0.3f, y - d * 0.5f, 1.1f * density, starCorePaint);
            } else {
                // Emission / planetary nebula volumetric glow + central ionized star pin
                canvas.drawCircle(x, y, r * 1.15f, starGlowPaint);
                canvas.drawCircle(x, y, 1.8f * density, starCorePaint);
            }

            labelPaint.setColor(dsoCoreColor);
            canvas.drawText(dso.getName(), x + r + 5f * density, y + 3f * density, labelPaint);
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
        if (!isOnScreen(x, y, width, height)) {
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        float radius = 6.5f * density;
        int planetColor = redLightMode ? Color.rgb(239, 68, 68) : Color.parseColor(planet.getColorHex());

        planetGlowPaint.setColor(Color.argb(100, Color.red(planetColor), Color.green(planetColor), Color.blue(planetColor)));
        planetCorePaint.setColor(planetColor);

        if (aboveHorizon) {
            canvas.drawCircle(x, y, radius * 2.2f, planetGlowPaint);
            canvas.drawCircle(x, y, radius, planetCorePaint);
        } else {
            canvas.drawCircle(x, y, radius + 2f * density, belowHorizonRingPaint);
        }

        if ("planet_saturn".equals(planet.getId())) {
            planetRingPaint.setColor(planetColor);
            canvas.save();
            canvas.rotate(-22f, x, y);
            canvas.drawOval(x - radius * 2.1f, y - radius * 0.6f, x + radius * 2.1f, y + radius * 0.6f, planetRingPaint);
            canvas.restore();
        }

        labelPaint.setColor(planetColor);
        canvas.drawText(planet.getName(), x + radius + 8f * density, y + 3f * density, labelPaint);
        if (!aboveHorizon && !visibleOnlyMode) {
            canvas.drawText("Below Horizon", x + radius + 8f * density, y + 15f * density, subLabelPaint);
        } else {
            canvas.drawText(
                    String.format(Locale.US, "%.2f AU • MAG %.1f", planet.getDistanceAu(), planet.getMagnitude()),
                    x + radius + 8f * density,
                    y + 15f * density,
                    subLabelPaint
            );
        }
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
        if (!isOnScreen(x, y, width, height)) {
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        float coreRadius = 11f * density;

        if (aboveHorizon) {
            sunCoronaOuterPaint.setColor(redLightMode ? 0x66DC2626 : 0x66FF8F00);
            sunCoronaInnerPaint.setColor(redLightMode ? 0xCCEF4444 : 0xFFFFB300);
            sunCorePaint.setColor(redLightMode ? 0xFFFECACA : 0xFFFFF59D);

            canvas.drawCircle(x, y, coreRadius * 3.0f, sunCoronaOuterPaint);
            canvas.drawCircle(x, y, coreRadius * 1.65f, sunCoronaInnerPaint);
            canvas.drawCircle(x, y, coreRadius, sunCorePaint);
        } else {
            canvas.drawCircle(x, y, coreRadius + 3f * density, belowHorizonRingPaint);
        }

        labelPaint.setColor(redLightMode ? Color.rgb(252, 165, 165) : 0xFFFFF59D);
        canvas.drawText("Sun", x + coreRadius + 10f * density, y + 3f * density, labelPaint);
        if (!aboveHorizon && !visibleOnlyMode) {
            canvas.drawText("Below Horizon", x + coreRadius + 10f * density, y + 15f * density, subLabelPaint);
        } else {
            canvas.drawText(
                    String.format(Locale.US, "EL %+.0f° • %.3f AU", sun.getElevationDeg(), sun.getDistanceAu()),
                    x + coreRadius + 10f * density,
                    y + 15f * density,
                    subLabelPaint
            );
        }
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
        if (!isOnScreen(x, y, width, height)) {
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        float radius = 8.5f * density;
        int moonColor = redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(226, 232, 240);

        planetGlowPaint.setColor(Color.argb(80, Color.red(moonColor), Color.green(moonColor), Color.blue(moonColor)));
        planetCorePaint.setColor(moonColor);

        if (aboveHorizon) {
            canvas.drawCircle(x, y, radius * 2.0f, planetGlowPaint);
            canvas.drawCircle(x, y, radius, planetCorePaint);
        } else {
            canvas.drawCircle(x, y, radius + 2f * density, belowHorizonRingPaint);
        }

        labelPaint.setColor(moonColor);
        canvas.drawText("Moon", x + radius + 8f * density, y + 3f * density, labelPaint);
        if (!aboveHorizon && !visibleOnlyMode) {
            canvas.drawText("Below Horizon", x + radius + 8f * density, y + 15f * density, subLabelPaint);
        } else {
            canvas.drawText(
                    String.format(Locale.US, "%.0f%% Lit", moon.getIlluminationPercent()),
                    x + radius + 8f * density,
                    y + 15f * density,
                    subLabelPaint
            );
        }
        hitTargets.add(new RenderedTarget(moon, x, y));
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

        labelPaint.setColor(color);
        canvas.drawText(sat.getName(), x + r + 6f * density, y, labelPaint);
        if (!aboveHorizon && !visibleOnlyMode) {
            canvas.drawText("Below Horizon", x + r + 6f * density, y + 12f * density, subLabelPaint);
        } else {
            canvas.drawText(
                    String.format(Locale.US, "%.0f km • EL %.0f°", sat.getAltitudeKm(), sat.getElevationDeg()),
                    x + r + 6f * density,
                    y + 12f * density,
                    subLabelPaint
            );
        }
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

    private void evaluateCrosshairAutoLock(Canvas canvas, int width, int height) {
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

        CelestialBody locked = bestTarget != null ? bestTarget.body : null;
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

    private void drawTargetFinderArrow(Canvas canvas, CelestialBody target, int width, int height) {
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

        if (angularSepDeg < 4.5) {
            return;
        }

        float cx = width / 2f;
        float cy = height / 2f;
        float density = getResources().getDisplayMetrics().density;
        float orbitRadius = 46f * density;

        double angleRad = Math.atan2(-dy, dx);
        float tipX = cx + (float) (Math.cos(angleRad) * (orbitRadius + 14f * density));
        float tipY = cy + (float) (Math.sin(angleRad) * (orbitRadius + 14f * density));
        float baseLeftX = cx + (float) (Math.cos(angleRad - 0.18) * orbitRadius);
        float baseLeftY = cy + (float) (Math.sin(angleRad - 0.18) * orbitRadius);
        float baseRightX = cx + (float) (Math.cos(angleRad + 0.18) * orbitRadius);
        float baseRightY = cy + (float) (Math.sin(angleRad + 0.18) * orbitRadius);

        arrowPath.reset();
        arrowPath.moveTo(tipX, tipY);
        arrowPath.lineTo(baseLeftX, baseLeftY);
        arrowPath.lineTo(baseRightX, baseRightY);
        arrowPath.close();
        canvas.drawPath(arrowPath, targetArrowPaint);

        labelPaint.setColor(targetArrowPaint.getColor());
        canvas.drawText(
                String.format(Locale.US, "%s • %.0f°", target.getName(), angularSepDeg),
                cx,
                cy - orbitRadius - 22f * density,
                labelPaint
        );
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
        if (spatialStarIndex == null || projectedQuadCount <= 0 || !hasGnssFix) {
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
        double raH = spatialStarIndex.getStarRaHours(bestIdx);
        double decD = spatialStarIndex.getStarDecDeg(bestIdx);
        double mag = spatialStarIndex.getStarMagnitude(bestIdx);
        int specCode = spatialStarIndex.getStarSpectralCode(bestIdx);
        String specStr = specCode >= 0 && specCode < SpatialStarIndex.SPECTRAL_CHARS.length
                ? String.valueOf(SpatialStarIndex.SPECTRAL_CHARS[specCode])
                : "F";
        String label = hip > 0 ? "HIP " + hip : "Catalog Star";
        Star star = new Star(
                "star_hip_" + hip,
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
                "Cataloged Hipparcos/Tycho-2 star. Opening astrometric record…"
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
