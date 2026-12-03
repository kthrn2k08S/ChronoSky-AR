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
import android.graphics.Shader;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.ConstellationArt;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Custom AR & Opaque Planetarium Sky Dome View rendered over CameraX PreviewView.
 * Features:
 * - Official Stellarium Western constellation PNG artwork warped via 3-point HIP Matrix.setPolyToPoly
 *   with LRU Bitmap caching (inSampleSize) and PorterDuff.Mode.SCREEN shading
 * - Dual-pass glowing constellation asterism lines
 * - Independent 9,400+ starfield scaled by apparent magnitude and spectral class
 * - Opaque Sky Dome mode with pitch/roll-aligned ~14° horizon LinearGradient (Daytime & Nighttime)
 * - Multi-layered warm golden solar corona along the ecliptic
 * - Orbital trajectory arcs, Crosshair Auto-Lock, Target Finder Arrow, and Astronomer Red-Light Mode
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

    private static final double DEFAULT_VERTICAL_FOV_DEG = 60.0;
    private static final int MAX_ART_DIMENSION_PX = 512;
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skyDomePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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

    private final float[] rotationMatrix = new float[9];
    private final float[] scratchXy = new float[2];
    private final float[] scratchXy2 = new float[2];
    private final float[] scratchXy3 = new float[2];
    private final float[] anchorSrc = new float[6];
    private final float[] anchorDst = new float[6];
    private final Matrix artMatrix = new Matrix();
    private final Path diamondPath = new Path();
    private final Path arrowPath = new Path();
    private final List<RenderedTarget> hitTargets = new ArrayList<>();

    private final LruCache<String, Bitmap> artBitmapCache;
    private final Set<String> pendingBitmapLoads = ConcurrentHashMap.newKeySet();
    private final ExecutorService artDecodeExecutor = Executors.newFixedThreadPool(2);
    private final ColorMatrixColorFilter redNightColorFilter;

    private final List<Constellation> constellations = new ArrayList<>(96);
    private final List<Star> stars = new ArrayList<>(9500);
    private final List<Planet> planets = new ArrayList<>(8);
    private final List<Satellite> satellites = new ArrayList<>(12);
    private Sun sunBody;
    private Moon moonBody;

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

        initPaints();
    }

    private void initPaints() {
        float density = getResources().getDisplayMetrics().density;
        DashPathEffect dashedEffect = new DashPathEffect(new float[]{6f * density, 5f * density}, 0f);
        DashPathEffect dottedEffect = new DashPathEffect(new float[]{2f * density, 6f * density}, 0f);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * density);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{6f * density, 6f * density}, 0f));

        eclipticPaint.setStyle(Paint.Style.STROKE);
        eclipticPaint.setStrokeWidth(1.5f * density);
        eclipticPaint.setStrokeCap(Paint.Cap.ROUND);
        eclipticPaint.setPathEffect(dottedEffect);

        cardinalPaint.setTextSize(11.5f * density);
        cardinalPaint.setTextAlign(Paint.Align.CENTER);
        cardinalPaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);

        // Stellarium shaded artwork paints: SCREEN over Sky Dome, luminance-alpha over CameraX
        artScreenPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        artScreenPaint.setAlpha(185);
        artCameraPaint.setAlpha(165);

        // Dual-pass glowing asterism lines: 3.5dp BlurMaskFilter halo + 1.2dp cyan-white core
        constellationGlowPaint.setStyle(Paint.Style.STROKE);
        constellationGlowPaint.setStrokeWidth(3.5f * density);
        constellationGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        constellationGlowPaint.setStrokeJoin(Paint.Join.ROUND);
        constellationGlowPaint.setMaskFilter(new BlurMaskFilter(4f * density, BlurMaskFilter.Blur.NORMAL));

        constellationLinePaint.setStyle(Paint.Style.STROKE);
        constellationLinePaint.setStrokeWidth(1.2f * density);
        constellationLinePaint.setStrokeCap(Paint.Cap.ROUND);
        constellationLinePaint.setStrokeJoin(Paint.Join.ROUND);

        constellationNodePaint.setStyle(Paint.Style.FILL);

        // Starfield glow paints (zero per-frame allocations)
        starGlowPaint.setStyle(Paint.Style.FILL);
        starGlowPaint.setMaskFilter(new BlurMaskFilter(7f * density, BlurMaskFilter.Blur.NORMAL));
        starCorePaint.setStyle(Paint.Style.FILL);
        starSpikePaint.setStyle(Paint.Style.STROKE);
        starSpikePaint.setStrokeWidth(1.0f * density);
        starSpikePaint.setStrokeCap(Paint.Cap.ROUND);

        planetGlowPaint.setStyle(Paint.Style.FILL);
        planetGlowPaint.setMaskFilter(new BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL));
        planetCorePaint.setStyle(Paint.Style.FILL);
        planetRingPaint.setStyle(Paint.Style.STROKE);
        planetRingPaint.setStrokeWidth(1.6f * density);

        // Multi-layered warm golden Solar Corona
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
        reticlePaint.setStrokeWidth(1.2f * density);

        lockBracketPaint.setStyle(Paint.Style.STROKE);
        lockBracketPaint.setStrokeWidth(2f * density);

        targetArrowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        targetArrowPaint.setStrokeWidth(1.5f * density);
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

    public void setCelestialBodies(@NonNull List<CelestialBody> bodies) {
        constellations.clear();
        stars.clear();
        planets.clear();
        satellites.clear();
        sunBody = null;
        moonBody = null;

        for (int i = 0; i < bodies.size(); i++) {
            CelestialBody body = bodies.get(i);
            if (body instanceof Constellation) {
                constellations.add((Constellation) body);
            } else if (body instanceof Star) {
                stars.add((Star) body);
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
        artDecodeExecutor.shutdownNow();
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

        if (skyDomeEnabled) {
            drawOpaqueSkyDome(canvas, width, height);
        }

        drawCenterReticle(canvas, width, height);

        if (!hasOrientation) {
            return;
        }

        drawHorizonBandAndCardinals(canvas, width, height);

        if (!hasGnssFix) {
            return;
        }

        if (showPlanets) {
            drawEclipticArc(canvas, width, height);
        }

        hitTargets.clear();

        if (showConstellations) {
            for (int i = 0; i < constellations.size(); i++) {
                drawConstellation(canvas, constellations.get(i), width, height);
            }
        }

        if (showStars) {
            drawDenseStarfield(canvas, width, height);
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

        evaluateCrosshairAutoLock(canvas, width, height);

        if (guidedTarget != null) {
            drawTargetFinderArrow(canvas, guidedTarget, width, height);
        }
    }

    private void applyThemePalette() {
        if (redLightMode) {
            gridPaint.setColor(Color.argb(65, 220, 38, 38));
            eclipticPaint.setColor(Color.argb(115, 239, 68, 68));
            cardinalPaint.setColor(Color.argb(210, 239, 68, 68));
            artScreenPaint.setColorFilter(redNightColorFilter);
            artCameraPaint.setColorFilter(redNightColorFilter);
            constellationGlowPaint.setColor(Color.argb(95, 239, 68, 68));
            constellationLinePaint.setColor(Color.argb(215, 248, 113, 113));
            constellationNodePaint.setColor(Color.rgb(254, 202, 202));
            starCorePaint.setColor(Color.rgb(254, 202, 202));
            starSpikePaint.setColor(Color.argb(140, 248, 113, 113));
            belowHorizonRingPaint.setColor(Color.argb(130, 185, 28, 28));
            reticlePaint.setColor(Color.argb(130, 239, 68, 68));
            lockBracketPaint.setColor(Color.rgb(239, 68, 68));
            targetArrowPaint.setColor(Color.rgb(239, 68, 68));
            subLabelPaint.setColor(Color.rgb(248, 113, 113));
            badgePaint.setColor(Color.rgb(252, 165, 165));
        } else {
            gridPaint.setColor(Color.argb(48, 148, 163, 184));
            eclipticPaint.setColor(Color.argb(150, 250, 204, 21));
            cardinalPaint.setColor(Color.argb(200, 226, 232, 240));
            artScreenPaint.setColorFilter(null);
            artCameraPaint.setColorFilter(null);
            constellationGlowPaint.setColor(Color.argb(110, 56, 189, 248));
            constellationLinePaint.setColor(Color.argb(225, 186, 230, 253));
            constellationNodePaint.setColor(Color.rgb(255, 255, 255));
            starCorePaint.setColor(Color.rgb(255, 255, 255));
            starSpikePaint.setColor(Color.argb(165, 224, 242, 254));
            belowHorizonRingPaint.setColor(Color.argb(145, 148, 163, 184));
            reticlePaint.setColor(Color.argb(100, 241, 245, 249));
            lockBracketPaint.setColor(Color.rgb(34, 211, 238));
            targetArrowPaint.setColor(Color.rgb(245, 158, 11));
            subLabelPaint.setColor(Color.rgb(148, 163, 184));
            badgePaint.setColor(Color.rgb(52, 211, 153));
        }
    }

    /**
     * Full-screen opaque atmospheric Sky Dome with no water-reflection artifact and no harsh razor line.
     * Computes the Elevation = 0° horizon plane using the phone's live pitch and roll (rotationMatrix)
     * and applies a multi-stop LinearGradient perpendicular to the horizon across a ~14° blend band.
     */
    private void drawOpaqueSkyDome(Canvas canvas, int width, int height) {
        double sunElDeg = (hasGnssFix && sunBody != null) ? sunBody.getElevationDeg() : -25.0;
        boolean daytime = sunElDeg > 0.0;

        int[] colors;
        if (redLightMode) {
            colors = new int[]{
                    0xFF140306, 0xFF28070C, 0xFF3F0B13,
                    0xFF2B080E, 0xFF170408, 0xFF0A0103
            };
        } else if (daytime) {
            colors = new int[]{
                    0xFF1D4ED8, 0xFF3B82F6, 0xFF60A5FA,
                    0xFF0F2952, 0xFF071329, 0xFF030814
            };
        } else {
            colors = new int[]{
                    0xFF030610, 0xFF070D1F, 0xFF0D1936,
                    0xFF1E3A6E, 0xFF2B5298, 0xFF2B5298
            };
        }

        float[] positions = new float[]{0.0f, 0.28f, 0.46f, 0.54f, 0.74f, 1.0f};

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
    }

    private void drawCenterReticle(Canvas canvas, int width, int height) {
        float cx = width / 2f;
        float cy = height / 2f;
        float r = 14f * getResources().getDisplayMetrics().density;
        canvas.drawCircle(cx, cy, r, reticlePaint);
        canvas.drawLine(cx - r * 1.6f, cy, cx - r * 0.6f, cy, reticlePaint);
        canvas.drawLine(cx + r * 0.6f, cy, cx + r * 1.6f, cy, reticlePaint);
        canvas.drawLine(cx, cy - r * 1.6f, cx, cy - r * 0.6f, reticlePaint);
        canvas.drawLine(cx, cy + r * 0.6f, cx, cy + r * 1.6f, reticlePaint);
    }

    private void drawHorizonBandAndCardinals(Canvas canvas, int width, int height) {
        if (!skyDomeEnabled) {
            float prevX = 0f;
            float prevY = 0f;
            boolean hasPrev = false;

            for (int az = 0; az <= 360; az += 10) {
                boolean visible = AstronomicalConverter.projectHorizontalToScreen(
                        az % 360, 0.0, rotationMatrix, width, height, verticalFovDeg, scratchXy
                );
                if (visible && hasPrev) {
                    canvas.drawLine(prevX, prevY, scratchXy[0], scratchXy[1], gridPaint);
                }
                prevX = scratchXy[0];
                prevY = scratchXy[1];
                hasPrev = visible;
            }
        }

        for (int i = 0; i < CARDINALS.length; i++) {
            double az = i * 45.0;
            if (AstronomicalConverter.projectHorizontalToScreen(
                    az, 1.2, rotationMatrix, width, height, verticalFovDeg, scratchXy)) {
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
            boolean visible = AstronomicalConverter.projectHorizontalToScreen(
                    azEl[0], azEl[1], rotationMatrix, width, height, verticalFovDeg, scratchXy
            );
            if (visible && hasPrev) {
                canvas.drawLine(prevX, prevY, scratchXy[0], scratchXy[1], eclipticPaint);
            }
            prevX = scratchXy[0];
            prevY = scratchXy[1];
            hasPrev = visible;
        }
    }

    private void drawConstellation(Canvas canvas, Constellation c, int width, int height) {
        if (visibleOnlyMode && c.getElevationDeg() <= 0.0) {
            return;
        }

        List<Constellation.Node> nodes = c.getNodes();
        if (visibleOnlyMode) {
            boolean cameraDetected = false;
            for (int i = 0; i < nodes.size(); i++) {
                Constellation.Node node = nodes.get(i);
                if (node.getElevationDeg() > 0.0 && AstronomicalConverter.projectHorizontalToScreen(
                        node.getAzimuthDeg(), node.getElevationDeg(), rotationMatrix, width, height,
                        verticalFovDeg, scratchXy)) {
                    if (isNearBrightSpot(scratchXy[0], scratchXy[1], width, height)) {
                        cameraDetected = true;
                        break;
                    }
                }
            }
            if (!cameraDetected) {
                return;
            }
        }

        // 1. Stellarium Western Illustrated Artwork warped via 3-point HIP Matrix.setPolyToPoly
        drawConstellationArtwork(canvas, c, width, height);

        // 2. Dual-pass glowing asterism lines (culling lines if both endpoints are underground)
        float density = getResources().getDisplayMetrics().density;
        List<Constellation.Edge> edges = c.getEdges();
        for (int i = 0; i < edges.size(); i++) {
            Constellation.Edge edge = edges.get(i);
            Constellation.Node n1 = nodes.get(edge.getFromIndex());
            Constellation.Node n2 = nodes.get(edge.getToIndex());
            if (n1.getElevationDeg() <= 0.0 && n2.getElevationDeg() <= 0.0) {
                continue;
            }
            if (visibleOnlyMode && (n1.getElevationDeg() <= 0.0 || n2.getElevationDeg() <= 0.0)) {
                continue;
            }
            boolean v1 = AstronomicalConverter.projectHorizontalToScreen(
                    n1.getAzimuthDeg(), n1.getElevationDeg(), rotationMatrix, width, height,
                    verticalFovDeg, scratchXy
            );
            boolean v2 = AstronomicalConverter.projectHorizontalToScreen(
                    n2.getAzimuthDeg(), n2.getElevationDeg(), rotationMatrix, width, height,
                    verticalFovDeg, scratchXy2
            );
            if (v1 && v2) {
                canvas.drawLine(scratchXy[0], scratchXy[1], scratchXy2[0], scratchXy2[1], constellationGlowPaint);
                canvas.drawLine(scratchXy[0], scratchXy[1], scratchXy2[0], scratchXy2[1], constellationLinePaint);
            }
        }

        for (int i = 0; i < nodes.size(); i++) {
            Constellation.Node node = nodes.get(i);
            if (node.getElevationDeg() <= 0.0) {
                continue;
            }
            if (AstronomicalConverter.projectHorizontalToScreen(
                    node.getAzimuthDeg(), node.getElevationDeg(), rotationMatrix, width, height,
                    verticalFovDeg, scratchXy)) {
                canvas.drawCircle(scratchXy[0], scratchXy[1], 2.0f * density, constellationNodePaint);
            }
        }

        if (AstronomicalConverter.projectHorizontalToScreen(
                c.getAzimuthDeg(), c.getElevationDeg(), rotationMatrix, width, height,
                verticalFovDeg, scratchXy)) {
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (isOnScreen(x, y, width, height)) {
                labelPaint.setColor(redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(186, 230, 253));
                canvas.drawText(c.getName().toUpperCase(Locale.US), x + 8f * density, y, labelPaint);
                if (visibleOnlyMode) {
                    canvas.drawText("Detected", x + 8f * density, y + 12f * density, badgePaint);
                } else if (c.getElevationDeg() <= 0.0) {
                    canvas.drawText("Below Horizon", x + 8f * density, y + 12f * density, subLabelPaint);
                }
                hitTargets.add(new RenderedTarget(c, x, y));
            }
        }
    }

    private void drawConstellationArtwork(Canvas canvas, Constellation c, int width, int height) {
        ConstellationArt art = c.getArtwork();
        if (art == null) {
            return;
        }
        ConstellationArt.Anchor a1 = art.getAnchor1();
        ConstellationArt.Anchor a2 = art.getAnchor2();
        ConstellationArt.Anchor a3 = art.getAnchor3();

        if (visibleOnlyMode && (a1.getElevationDeg() <= 0.0 || a2.getElevationDeg() <= 0.0 || a3.getElevationDeg() <= 0.0)) {
            return;
        }

        boolean v1 = AstronomicalConverter.projectHorizontalToScreen(
                a1.getAzimuthDeg(), a1.getElevationDeg(), rotationMatrix, width, height, verticalFovDeg, scratchXy
        );
        boolean v2 = AstronomicalConverter.projectHorizontalToScreen(
                a2.getAzimuthDeg(), a2.getElevationDeg(), rotationMatrix, width, height, verticalFovDeg, scratchXy2
        );
        boolean v3 = AstronomicalConverter.projectHorizontalToScreen(
                a3.getAzimuthDeg(), a3.getElevationDeg(), rotationMatrix, width, height, verticalFovDeg, scratchXy3
        );
        if (!v1 || !v2 || !v3) {
            return;
        }

        // Skip if completely outside viewport bounds
        float minX = Math.min(scratchXy[0], Math.min(scratchXy2[0], scratchXy3[0]));
        float maxX = Math.max(scratchXy[0], Math.max(scratchXy2[0], scratchXy3[0]));
        float minY = Math.min(scratchXy[1], Math.min(scratchXy2[1], scratchXy3[1]));
        float maxY = Math.max(scratchXy[1], Math.max(scratchXy2[1], scratchXy3[1]));
        float margin = Math.max(width, height) * 0.45f;
        if (maxX < -margin || minX > width + margin || maxY < -margin || minY > height + margin) {
            return;
        }

        // Guard against degenerate triangles
        float area2 = Math.abs(
                (scratchXy2[0] - scratchXy[0]) * (scratchXy3[1] - scratchXy[1])
                        - (scratchXy3[0] - scratchXy[0]) * (scratchXy2[1] - scratchXy[1])
        );
        if (area2 < 40f) {
            return;
        }

        Bitmap bmp = artBitmapCache.get(art.getAssetPath());
        if (bmp == null) {
            enqueueArtBitmapDecode(art);
            return;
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
            canvas.drawBitmap(bmp, artMatrix, skyDomeEnabled ? artScreenPaint : artCameraPaint);
        }
    }

    private void enqueueArtBitmapDecode(ConstellationArt art) {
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

    /**
     * Converts pure-black Stellarium PNG backing to smooth luminance-derived alpha so artwork
     * blends cleanly over both the live CameraX PreviewView and the opaque Sky Dome.
     */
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

    private void drawDenseStarfield(Canvas canvas, int width, int height) {
        float density = getResources().getDisplayMetrics().density;
        double fovMaxMag = verticalFovDeg <= 40.0 ? 6.55 : (verticalFovDeg <= 55.0 ? 5.8 : 5.1);

        for (int i = 0; i < stars.size(); i++) {
            Star star = stars.get(i);
            double mag = star.getMagnitude();
            boolean isNamedNav = star.hasProperName();

            if (!isNamedNav && mag > fovMaxMag) {
                break;
            }

            boolean aboveHorizon = star.getElevationDeg() > 0.0;
            if (visibleOnlyMode && !aboveHorizon) {
                continue;
            }
            if (!AstronomicalConverter.projectHorizontalToScreen(
                    star.getAzimuthDeg(), star.getElevationDeg(), rotationMatrix, width, height,
                    verticalFovDeg, scratchXy)) {
                continue;
            }
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (!isOnScreen(x, y, width, height)) {
                continue;
            }

            if (visibleOnlyMode && !isNearBrightSpot(x, y, width, height)) {
                continue;
            }

            float magFactor = (float) Math.max(0.18, Math.min(1.0, (6.5 - mag) / 8.0));
            float coreRadius = (1.1f + 3.2f * magFactor) * density;

            if (aboveHorizon) {
                int spectralColor = redLightMode
                        ? Color.rgb(239, 68, 68)
                        : getSpectralTintColor(star.getSpectralType());

                if (mag < 3.8) {
                    int glowAlpha = Math.round(90 + 145 * magFactor);
                    starGlowPaint.setColor(Color.argb(
                            glowAlpha,
                            Color.red(spectralColor),
                            Color.green(spectralColor),
                            Color.blue(spectralColor)
                    ));
                    canvas.drawCircle(x, y, coreRadius * 2.4f, starGlowPaint);
                }

                int coreAlpha = Math.round(145 + 110 * magFactor);
                starCorePaint.setAlpha(coreAlpha);
                canvas.drawCircle(x, y, coreRadius, starCorePaint);

                if (mag < 1.0) {
                    float spikeLen = coreRadius * 2.5f;
                    canvas.drawLine(x - spikeLen, y, x + spikeLen, y, starSpikePaint);
                    canvas.drawLine(x, y - spikeLen, x, y + spikeLen, starSpikePaint);
                }
            } else if (mag < 2.2) {
                canvas.drawCircle(x, y, coreRadius + 1.5f * density, belowHorizonRingPaint);
            }

            if (isNamedNav && (aboveHorizon || mag < 1.6)) {
                labelPaint.setColor(redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(255, 255, 255));
                canvas.drawText(star.getProperName(), x + coreRadius + 5f * density, y + 3.5f * density, labelPaint);
                if (visibleOnlyMode) {
                    canvas.drawText("Detected", x + coreRadius + 5f * density, y + 14f * density, badgePaint);
                } else if (!aboveHorizon) {
                    canvas.drawText("Below Horizon", x + coreRadius + 5f * density, y + 14f * density, subLabelPaint);
                }
                hitTargets.add(new RenderedTarget(star, x, y));
            } else if (mag < 3.6) {
                hitTargets.add(new RenderedTarget(star, x, y));
            }
        }
    }

    private void drawPlanet(Canvas canvas, Planet planet, int width, int height) {
        boolean aboveHorizon = planet.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!AstronomicalConverter.projectHorizontalToScreen(
                planet.getAzimuthDeg(), planet.getElevationDeg(), rotationMatrix, width, height,
                verticalFovDeg, scratchXy)) {
            return;
        }
        float x = scratchXy[0];
        float y = scratchXy[1];
        if (!isOnScreen(x, y, width, height)) {
            return;
        }

        if (visibleOnlyMode && !isNearBrightSpot(x, y, width, height)) {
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
        if (visibleOnlyMode) {
            canvas.drawText("Detected", x + radius + 8f * density, y + 15f * density, badgePaint);
        } else if (!aboveHorizon) {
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
        if (!AstronomicalConverter.projectHorizontalToScreen(
                sun.getAzimuthDeg(), sun.getElevationDeg(), rotationMatrix, width, height,
                verticalFovDeg, scratchXy)) {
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
        if (!aboveHorizon) {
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
        if (!AstronomicalConverter.projectHorizontalToScreen(
                moon.getAzimuthDeg(), moon.getElevationDeg(), rotationMatrix, width, height,
                verticalFovDeg, scratchXy)) {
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
        if (!aboveHorizon) {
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

        if (visibleOnlyMode && !isNearBrightSpot(x, y, width, height)) {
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
        if (visibleOnlyMode) {
            canvas.drawText("Detected", x + r + 6f * density, y + 12f * density, badgePaint);
        } else if (!aboveHorizon) {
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
        float lockRadiusPx = 42f * density;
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
            float b = 14f * density;
            canvas.drawCircle(bestTarget.x, bestTarget.y, b, lockBracketPaint);
        }

        if (locked != lastLockedBody) {
            lastLockedBody = locked;
            if (crosshairLockListener != null) {
                crosshairLockListener.onCrosshairLockChanged(locked);
            }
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

    private boolean isNearBrightSpot(float sx, float sy, int width, int height) {
        if (brightSpotsNormalized.isEmpty()) {
            return false;
        }
        float thresholdPx = 56f * getResources().getDisplayMetrics().density;
        float thresholdSq = thresholdPx * thresholdPx;
        for (int i = 0; i < brightSpotsNormalized.size(); i++) {
            PointF pt = brightSpotsNormalized.get(i);
            float px = pt.x * width;
            float py = pt.y * height;
            float dx = px - sx;
            float dy = py - sy;
            if ((dx * dx + dy * dy) <= thresholdSq) {
                return true;
            }
        }
        return false;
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

    private static boolean isOnScreen(float x, float y, int width, int height) {
        return x >= 0 && x <= width && y >= 0 && y <= height;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            if (clickListener != null && !hitTargets.isEmpty()) {
                float tx = event.getX();
                float ty = event.getY();
                float maxRadiusPx = 56f * getResources().getDisplayMetrics().density;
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
            }
            if (emptySpaceTapListener != null) {
                emptySpaceTapListener.onEmptySpaceTapped();
                performClick();
                return true;
            }
        }
        return event.getAction() == MotionEvent.ACTION_DOWN || super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
