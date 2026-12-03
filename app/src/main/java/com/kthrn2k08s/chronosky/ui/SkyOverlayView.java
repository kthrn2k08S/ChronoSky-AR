package com.kthrn2k08s.chronosky.ui;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Custom AR View rendered over CameraX PreviewView.
 * Implements:
 * - Strict above-horizon culling in Visible Only mode (elevation <= 0 skipped unconditionally)
 * - Underground constellation line culling (never renders below-horizon dashed lines)
 * - 3dp bright cyan constellation stick figures with soft drop shadows over translucent mythological silhouettes
 * - Planet rendering with dotted Ecliptic arc
 * - Orbital Trajectory Arcs, Crosshair Auto-Lock, Target Finder Arrow, and Astronomer Red-Light Mode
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
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eclipticPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardinalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint silhouetteFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint silhouetteStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
    private final Path diamondPath = new Path();
    private final Path arrowPath = new Path();
    private final Path silhouettePath = new Path();
    private final List<RenderedTarget> hitTargets = new ArrayList<>();

    private List<CelestialBody> bodies = Collections.emptyList();
    private List<PointF> brightSpotsNormalized = Collections.emptyList();

    private boolean hasOrientation = false;
    private boolean hasGnssFix = false;
    private double observerLatDeg;
    private double observerLonDeg;
    private double observerAltMeters;
    private long targetUtcMillis = System.currentTimeMillis();

    private boolean showStars = true;
    private boolean showConstellations = true;
    private boolean showPlanets = true;
    private boolean showSatellites = true;
    private boolean visibleOnlyMode = false;
    private boolean redLightMode = false;

    private CelestialBody guidedTarget;
    private CelestialBody lastLockedBody;

    private OnCelestialBodyClickListener clickListener;
    private OnCrosshairLockListener crosshairLockListener;
    private OnEmptySpaceTapListener emptySpaceTapListener;

    public SkyOverlayView(Context context) {
        super(context);
        initPaints();
    }

    public SkyOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        initPaints();
    }

    public SkyOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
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

        cardinalPaint.setTextSize(12f * density);
        cardinalPaint.setTextAlign(Paint.Align.CENTER);

        silhouetteFillPaint.setStyle(Paint.Style.FILL);
        silhouetteStrokePaint.setStyle(Paint.Style.STROKE);
        silhouetteStrokePaint.setStrokeWidth(1f * density);

        // Dual-pass constellation stroke: soft blurred outer glow + crisp inner hairline
        constellationGlowPaint.setStyle(Paint.Style.STROKE);
        constellationGlowPaint.setStrokeWidth(6.5f * density);
        constellationGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        constellationGlowPaint.setStrokeJoin(Paint.Join.ROUND);
        constellationGlowPaint.setMaskFilter(new BlurMaskFilter(6f * density, BlurMaskFilter.Blur.NORMAL));

        constellationLinePaint.setStyle(Paint.Style.STROKE);
        constellationLinePaint.setStrokeWidth(1.8f * density);
        constellationLinePaint.setStrokeCap(Paint.Cap.ROUND);
        constellationLinePaint.setStrokeJoin(Paint.Join.ROUND);

        constellationNodePaint.setStyle(Paint.Style.FILL);

        // Multi-pass star glow: pre-allocated BlurMaskFilter for 60fps zero-GC rendering
        starGlowPaint.setStyle(Paint.Style.FILL);
        starGlowPaint.setMaskFilter(new BlurMaskFilter(8f * density, BlurMaskFilter.Blur.NORMAL));
        starCorePaint.setStyle(Paint.Style.FILL);
        starSpikePaint.setStyle(Paint.Style.STROKE);
        starSpikePaint.setStrokeWidth(1.0f * density);
        starSpikePaint.setStrokeCap(Paint.Cap.ROUND);

        planetGlowPaint.setStyle(Paint.Style.FILL);
        planetGlowPaint.setMaskFilter(new BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL));
        planetCorePaint.setStyle(Paint.Style.FILL);
        planetCorePaint.setShadowLayer(5f * density, 0f, 0f, Color.argb(220, 0, 0, 0));
        planetRingPaint.setStyle(Paint.Style.STROKE);
        planetRingPaint.setStrokeWidth(1.6f * density);

        belowHorizonRingPaint.setStyle(Paint.Style.STROKE);
        belowHorizonRingPaint.setStrokeWidth(1.5f * density);
        belowHorizonRingPaint.setPathEffect(dashedEffect);

        satellitePaint.setStyle(Paint.Style.STROKE);
        satellitePaint.setStrokeWidth(2f * density);

        satelliteDashedPaint.setStyle(Paint.Style.STROKE);
        satelliteDashedPaint.setStrokeWidth(1.8f * density);
        satelliteDashedPaint.setPathEffect(dashedEffect);

        trajectoryPaint.setStyle(Paint.Style.STROKE);
        trajectoryPaint.setStrokeWidth(1.5f * density);
        trajectoryPaint.setPathEffect(new DashPathEffect(new float[]{8f * density, 5f * density}, 0f));

        labelPaint.setTextSize(11.5f * density);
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
        this.bodies = bodies;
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
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }

        applyThemePalette();
        drawCenterReticle(canvas, width, height);

        if (!hasOrientation) {
            return;
        }

        drawHorizonGrid(canvas, width, height);

        if (!hasGnssFix) {
            return;
        }

        if (showPlanets) {
            drawEclipticArc(canvas, width, height);
        }

        hitTargets.clear();

        if (showConstellations) {
            for (CelestialBody body : bodies) {
                if (body instanceof Constellation) {
                    drawConstellation(canvas, (Constellation) body, width, height);
                }
            }
        }

        if (showStars) {
            for (CelestialBody body : bodies) {
                if (body instanceof Star) {
                    drawStar(canvas, (Star) body, width, height);
                }
            }
        }

        if (showPlanets) {
            for (CelestialBody body : bodies) {
                if (body instanceof Planet) {
                    drawPlanet(canvas, (Planet) body, width, height);
                }
            }
        }

        if (showSatellites) {
            for (CelestialBody body : bodies) {
                if (body instanceof Satellite) {
                    drawSatellite(canvas, (Satellite) body, width, height);
                }
            }
        }

        evaluateCrosshairAutoLock(canvas, width, height);

        if (guidedTarget != null) {
            drawTargetFinderArrow(canvas, guidedTarget, width, height);
        }
    }

    private void applyThemePalette() {
        if (redLightMode) {
            gridPaint.setColor(Color.argb(70, 220, 38, 38));
            eclipticPaint.setColor(Color.argb(110, 239, 68, 68));
            cardinalPaint.setColor(Color.argb(200, 239, 68, 68));
            silhouetteFillPaint.setColor(Color.argb(20, 239, 68, 68));
            silhouetteStrokePaint.setColor(Color.argb(50, 239, 68, 68));
            constellationGlowPaint.setColor(Color.argb(95, 239, 68, 68));
            constellationLinePaint.setColor(Color.argb(220, 248, 113, 113));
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
            gridPaint.setColor(Color.argb(60, 56, 189, 248));
            eclipticPaint.setColor(Color.argb(135, 250, 204, 21));
            cardinalPaint.setColor(Color.argb(195, 56, 189, 248));
            silhouetteFillPaint.setColor(Color.argb(24, 56, 189, 248));
            silhouetteStrokePaint.setColor(Color.argb(60, 56, 189, 248));
            constellationGlowPaint.setColor(Color.argb(115, 34, 211, 238));
            constellationLinePaint.setColor(Color.argb(235, 165, 243, 252));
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

    private void drawHorizonGrid(Canvas canvas, int width, int height) {
        float prevX = 0f;
        float prevY = 0f;
        boolean hasPrev = false;

        for (int az = 0; az <= 360; az += 10) {
            boolean visible = AstronomicalConverter.projectHorizontalToScreen(
                    az % 360, 0.0, rotationMatrix, width, height, DEFAULT_VERTICAL_FOV_DEG, scratchXy
            );
            if (visible && hasPrev) {
                canvas.drawLine(prevX, prevY, scratchXy[0], scratchXy[1], gridPaint);
            }
            prevX = scratchXy[0];
            prevY = scratchXy[1];
            hasPrev = visible;
        }

        for (int i = 0; i < CARDINALS.length; i++) {
            double az = i * 45.0;
            if (AstronomicalConverter.projectHorizontalToScreen(
                    az, 1.5, rotationMatrix, width, height, DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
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
                    azEl[0], azEl[1], rotationMatrix, width, height, DEFAULT_VERTICAL_FOV_DEG, scratchXy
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
        // Strict above-horizon culling in Visible Only mode
        if (visibleOnlyMode && c.getElevationDeg() <= 0.0) {
            return;
        }

        List<Constellation.Node> nodes = c.getNodes();
        if (visibleOnlyMode) {
            boolean cameraDetected = false;
            for (Constellation.Node node : nodes) {
                if (node.getElevationDeg() > 0.0 && AstronomicalConverter.projectHorizontalToScreen(
                        node.getAzimuthDeg(), node.getElevationDeg(), rotationMatrix, width, height,
                        DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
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

        // 1. Translucent mythological vector silhouette hull behind stick figure
        silhouettePath.reset();
        int hullCount = 0;
        for (Constellation.Node node : nodes) {
            if (node.getElevationDeg() <= 0.0) {
                continue;
            }
            if (AstronomicalConverter.projectHorizontalToScreen(
                    node.getAzimuthDeg(), node.getElevationDeg(), rotationMatrix, width, height,
                    DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
                if (hullCount == 0) {
                    silhouettePath.moveTo(scratchXy[0], scratchXy[1]);
                } else {
                    silhouettePath.lineTo(scratchXy[0], scratchXy[1]);
                }
                hullCount++;
            }
        }
        if (hullCount >= 3) {
            silhouettePath.close();
            canvas.drawPath(silhouettePath, silhouetteFillPaint);
            canvas.drawPath(silhouettePath, silhouetteStrokePaint);
        }

        // 2. Dual-pass glowing constellation asterism lines:
        //    Pass 1: soft blurred outer glow | Pass 2: crisp inner hairline
        // Strictly cull lines if BOTH endpoint stars are underground
        float density = getResources().getDisplayMetrics().density;
        for (Constellation.Edge edge : c.getEdges()) {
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
                    DEFAULT_VERTICAL_FOV_DEG, scratchXy
            );
            boolean v2 = AstronomicalConverter.projectHorizontalToScreen(
                    n2.getAzimuthDeg(), n2.getElevationDeg(), rotationMatrix, width, height,
                    DEFAULT_VERTICAL_FOV_DEG, scratchXy2
            );
            if (v1 && v2) {
                canvas.drawLine(scratchXy[0], scratchXy[1], scratchXy2[0], scratchXy2[1], constellationGlowPaint);
                canvas.drawLine(scratchXy[0], scratchXy[1], scratchXy2[0], scratchXy2[1], constellationLinePaint);
            }
        }

        for (Constellation.Node node : nodes) {
            if (node.getElevationDeg() <= 0.0) {
                continue;
            }
            if (AstronomicalConverter.projectHorizontalToScreen(
                    node.getAzimuthDeg(), node.getElevationDeg(), rotationMatrix, width, height,
                    DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
                canvas.drawCircle(scratchXy[0], scratchXy[1], 2.6f * density, constellationNodePaint);
            }
        }

        if (AstronomicalConverter.projectHorizontalToScreen(
                c.getAzimuthDeg(), c.getElevationDeg(), rotationMatrix, width, height,
                DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
            float x = scratchXy[0];
            float y = scratchXy[1];
            if (isOnScreen(x, y, width, height)) {
                labelPaint.setColor(redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(165, 243, 252));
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

    private void drawStar(Canvas canvas, Star star, int width, int height) {
        boolean aboveHorizon = star.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!AstronomicalConverter.projectHorizontalToScreen(
                star.getAzimuthDeg(), star.getElevationDeg(), rotationMatrix, width, height,
                DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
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
        // Scale radius and luminous brightness from apparent magnitude (-1.5 .. +3.5)
        float magFactor = (float) Math.max(0.25, Math.min(1.0, (4.0 - star.getMagnitude()) / 5.5));
        float coreRadius = (1.6f + 3.4f * magFactor) * density;

        if (aboveHorizon) {
            int spectralColor = redLightMode
                    ? Color.rgb(239, 68, 68)
                    : getSpectralBaseColor(star.getSpectralType());
            int glowAlpha = Math.round(105 + 145 * magFactor);
            starGlowPaint.setColor(Color.argb(
                    glowAlpha,
                    Color.red(spectralColor),
                    Color.green(spectralColor),
                    Color.blue(spectralColor)
            ));

            // Pass 1: Blurred spectral outer halo
            canvas.drawCircle(x, y, coreRadius * 2.5f, starGlowPaint);

            // Pass 2: Crisp luminous core scaled by magnitude
            int coreAlpha = Math.round(185 + 70 * magFactor);
            starCorePaint.setAlpha(coreAlpha);
            canvas.drawCircle(x, y, coreRadius, starCorePaint);

            // Pass 3: Subtle 4-point diffraction spikes on bright first-magnitude stars
            if (star.getMagnitude() < 1.2) {
                float spikeLen = coreRadius * 2.6f;
                canvas.drawLine(x - spikeLen, y, x + spikeLen, y, starSpikePaint);
                canvas.drawLine(x, y - spikeLen, x, y + spikeLen, starSpikePaint);
            }
        } else {
            canvas.drawCircle(x, y, coreRadius + 2f * density, belowHorizonRingPaint);
        }

        labelPaint.setColor(redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(255, 255, 255));
        canvas.drawText(star.getName(), x + coreRadius + 6f * density, y + 4f * density, labelPaint);
        if (visibleOnlyMode) {
            canvas.drawText("Detected", x + coreRadius + 6f * density, y + 16f * density, badgePaint);
        } else if (!aboveHorizon) {
            canvas.drawText("Below Horizon", x + coreRadius + 6f * density, y + 16f * density, subLabelPaint);
        }
        hitTargets.add(new RenderedTarget(star, x, y));
    }

    private void drawPlanet(Canvas canvas, Planet planet, int width, int height) {
        boolean aboveHorizon = planet.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }
        if (!AstronomicalConverter.projectHorizontalToScreen(
                planet.getAzimuthDeg(), planet.getElevationDeg(), rotationMatrix, width, height,
                DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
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

        planetGlowPaint.setColor(Color.argb(75, Color.red(planetColor), Color.green(planetColor), Color.blue(planetColor)));
        planetCorePaint.setColor(planetColor);

        if (aboveHorizon) {
            canvas.drawCircle(x, y, radius * 2.2f, planetGlowPaint);
            canvas.drawCircle(x, y, radius, planetCorePaint);
        } else {
            canvas.drawCircle(x, y, radius + 2f * density, belowHorizonRingPaint);
        }

        // Draw Saturn's characteristic ring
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

    private void drawSatellite(Canvas canvas, Satellite sat, int width, int height) {
        boolean aboveHorizon = sat.getElevationDeg() > 0.0;
        if (visibleOnlyMode && !aboveHorizon) {
            return;
        }

        drawOrbitalTrajectoryArc(canvas, sat, width, height, aboveHorizon);

        if (!AstronomicalConverter.projectHorizontalToScreen(
                sat.getAzimuthDeg(), sat.getElevationDeg(), rotationMatrix, width, height,
                DEFAULT_VERTICAL_FOV_DEG, scratchXy)) {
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
                    DEFAULT_VERTICAL_FOV_DEG, scratchXy2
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

        for (RenderedTarget target : hitTargets) {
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
            float tx = bestTarget.x;
            float ty = bestTarget.y;
            canvas.drawCircle(tx, ty, b, lockBracketPaint);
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
        for (PointF pt : brightSpotsNormalized) {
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

    private static int getSpectralBaseColor(String spectralType) {
        if (spectralType == null || spectralType.isEmpty()) {
            return Color.rgb(125, 211, 252);
        }
        char c = Character.toUpperCase(spectralType.charAt(0));
        switch (c) {
            case 'O':
            case 'B':
                return Color.rgb(96, 165, 250);   // Hot blue-white
            case 'A':
                return Color.rgb(224, 242, 254);  // Luminous ice-white
            case 'F':
            case 'G':
                return Color.rgb(253, 224, 71);   // Solar gold-white
            case 'K':
            case 'M':
                return Color.rgb(251, 146, 60);   // Amber-crimson giant
            default:
                return Color.rgb(125, 211, 252);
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

                for (RenderedTarget target : hitTargets) {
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
