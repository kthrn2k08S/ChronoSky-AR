package com.kthrn2k08s.chronosky;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;
import com.google.common.util.concurrent.ListenableFuture;
import com.kthrn2k08s.chronosky.data.AstrometricsDatabaseHelper;
import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.CelestialFactory;
import com.kthrn2k08s.chronosky.location.GnssFix;
import com.kthrn2k08s.chronosky.location.GnssTelemetry;
import com.kthrn2k08s.chronosky.location.LocationStrategy;
import com.kthrn2k08s.chronosky.location.NavicPriorityStrategy;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;
import com.kthrn2k08s.chronosky.sensor.OrientationFilter;
import com.kthrn2k08s.chronosky.sensor.SkySegmentationAnalyzer;
import com.kthrn2k08s.chronosky.spatial.SpatialStarIndex;
import com.kthrn2k08s.chronosky.ui.CelestialDetailBottomSheet;
import com.kthrn2k08s.chronosky.ui.QuickSearchBottomSheet;
import com.kthrn2k08s.chronosky.ui.SkyOverlayView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final long PROPAGATION_INTERVAL_MS = 1000L;

    private static final String STATE_VISIBLE_ONLY = "state_visible_only";
    private static final String STATE_RED_LIGHT = "state_red_light";
    private static final String STATE_SKY_DOME = "state_sky_dome";
    private static final String STATE_HUD_VISIBLE = "state_hud_visible";
    private static final String STATE_TIME_OFFSET = "state_time_offset";
    private static final String STATE_GUIDED_ID = "state_guided_id";
    private static final String PREFS_NAME = "chronosky_prefs";
    private static final String KEY_ONLINE_MODE = "online_mode_enabled";

    private PreviewView cameraPreviewView;
    private View redLightTintOverlay;
    private SkyOverlayView skyOverlayView;
    private View gnssStatusPill;
    private View viewGnssDot;
    private View onlineTogglePill;
    private View viewOnlineDot;
    private TextView tvOnlineBadge;
    private View modeToggleTrack;
    private View bottomHud;
    private LinearLayout autoLockCard;
    private LinearLayout permissionCard;

    private TextView tvNavicBadge;
    private TextView tvCompassTelemetry;
    private TextView tvNavGeoStatus;
    private TextView tvTimeOffset;
    private TextView tvAutoLockTitle;
    private TextView tvAutoLockMeta;
    private TextView tabVisibleOnly;
    private TextView tabAllSkyXray;
    private ImageButton btnSkyDomeToggle;
    private ImageButton btnQuickSearch;
    private ImageButton btnRedLightToggle;

    private Chip chipStars;
    private Chip chipConstellations;
    private Chip chipPlanets;
    private Chip chipSatellites;
    private Slider timeTravelSlider;

    private LocationStrategy locationStrategy;
    private OrientationFilter orientationFilter;
    private SkySegmentationAnalyzer skySegmentationAnalyzer;
    private final ExecutorService backgroundExecutor = Executors.newFixedThreadPool(3);
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private List<CelestialBody> catalog = Collections.emptyList();
    private GnssFix latestFix;
    private GnssTelemetry latestTelemetry;
    private String activeFallbackAgent = "GPS";
    private CelestialBody currentLockedBody;
    private String pendingGuidedTargetId;

    private float latestAzimuthDeg = 0f;
    private float latestElevationDeg = 0f;
    private boolean hasOrientationReadout = false;

    private long timeOffsetMillis = 0L;
    private boolean visibleOnlyMode = false;
    private boolean redLightMode = false;
    private boolean skyDomeEnabled = false;
    private boolean hudVisible = true;
    private boolean onlineModeEnabled = false;
    private boolean locationPromptShown = false;
    private AlertDialog locationPromptDialog;
    private boolean sensorsActive = false;

    private final Runnable propagationTicker = new Runnable() {
        @Override
        public void run() {
            propagateCatalog();
            mainHandler.postDelayed(this, PROPAGATION_INTERVAL_MS);
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (hasRequiredPermissions()) {
                    permissionCard.setVisibility(View.GONE);
                    startCameraAndSensors();
                } else {
                    permissionCard.setVisibility(View.VISIBLE);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        bindViews();
        applyWindowInsets();

        locationStrategy = new NavicPriorityStrategy(this);
        orientationFilter = new OrientationFilter(this);
        skySegmentationAnalyzer = new SkySegmentationAnalyzer((maskBitmap, openSkyFraction) ->
                skyOverlayView.setSkyOcclusionMask(maskBitmap)
        );
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        onlineModeEnabled = prefs.getBoolean(KEY_ONLINE_MODE, false);

        if (savedInstanceState != null) {
            restoreUiState(savedInstanceState);
        }

        loadLocalCatalogs();
        setupInteractions();
        applyAllUiStates();

        if (hasRequiredPermissions()) {
            startCameraAndSensors();
        } else {
            permissionCard.setVisibility(View.VISIBLE);
            requestRequiredPermissions();
        }
    }

    private void bindViews() {
        cameraPreviewView = findViewById(R.id.cameraPreviewView);
        redLightTintOverlay = findViewById(R.id.redLightTintOverlay);
        skyOverlayView = findViewById(R.id.skyOverlayView);
        gnssStatusPill = findViewById(R.id.gnssStatusPill);
        viewGnssDot = findViewById(R.id.viewGnssDot);
        onlineTogglePill = findViewById(R.id.onlineTogglePill);
        viewOnlineDot = findViewById(R.id.viewOnlineDot);
        tvOnlineBadge = findViewById(R.id.tvOnlineBadge);
        modeToggleTrack = findViewById(R.id.modeToggleTrack);
        bottomHud = findViewById(R.id.bottomHud);
        autoLockCard = findViewById(R.id.autoLockCard);
        permissionCard = findViewById(R.id.permissionCard);

        tvNavicBadge = findViewById(R.id.tvNavicBadge);
        tvCompassTelemetry = findViewById(R.id.tvCompassTelemetry);
        tvNavGeoStatus = findViewById(R.id.tvNavGeoStatus);
        tvTimeOffset = findViewById(R.id.tvTimeOffset);
        tvAutoLockTitle = findViewById(R.id.tvAutoLockTitle);
        tvAutoLockMeta = findViewById(R.id.tvAutoLockMeta);
        tabVisibleOnly = findViewById(R.id.tabVisibleOnly);
        tabAllSkyXray = findViewById(R.id.tabAllSkyXray);
        btnSkyDomeToggle = findViewById(R.id.btnSkyDomeToggle);
        btnQuickSearch = findViewById(R.id.btnQuickSearch);
        btnRedLightToggle = findViewById(R.id.btnRedLightToggle);

        chipStars = findViewById(R.id.chipStars);
        chipConstellations = findViewById(R.id.chipConstellations);
        chipPlanets = findViewById(R.id.chipPlanets);
        chipSatellites = findViewById(R.id.chipSatellites);
        timeTravelSlider = findViewById(R.id.timeTravelSlider);

        MaterialButton btnGrant = findViewById(R.id.btnGrantPermissions);
        btnGrant.setOnClickListener(v -> requestRequiredPermissions());
    }

    private void applyWindowInsets() {
        View rootLayout = findViewById(R.id.main);
        View hudContainer = findViewById(R.id.hudOverlayContainer);
        View topScrim = findViewById(R.id.topGradientScrim);

        // Configure crisp white icons over the top status bar gradient scrim
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), rootLayout);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(14f * density);
        int padTop = Math.round(10f * density);
        int padBottom = Math.round(10f * density);
        int scrimFadePx = Math.round(48f * density);

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, (v, insets) -> {
            Insets safeArea = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            hudContainer.setPadding(
                    safeArea.left + padH,
                    safeArea.top + padTop,
                    safeArea.right + padH,
                    safeArea.bottom + padBottom
            );
            topScrim.getLayoutParams().height = safeArea.top + scrimFadePx;
            topScrim.requestLayout();
            return insets;
        });
        ViewCompat.requestApplyInsets(rootLayout);
    }

    private void setupInteractions() {
        skyOverlayView.setOnCelestialBodyClickListener(this::openCelestialDetailSheet);
        skyOverlayView.setOnEmptySpaceTapListener(this::toggleHudVisibility);
        skyOverlayView.setOnFovChangedListener((verticalFovDeg, maxVisibleMag) -> {
            skySegmentationAnalyzer.updateCameraOrientation(
                    latestElevationDeg, (float) verticalFovDeg
            );
            updateMicroTelemetry();
        });

        skyOverlayView.setOnCrosshairLockListener(lockedBody -> {
            currentLockedBody = lockedBody;
            if (lockedBody == null || !hudVisible) {
                autoLockCard.setVisibility(View.GONE);
            } else {
                autoLockCard.setVisibility(View.VISIBLE);
                tvAutoLockTitle.setText(lockedBody.getName() + "  [" + lockedBody.getBodyType().name() + "]");
                String horizonNote = lockedBody.isVisibleAboveHorizon() ? "" : " • Below Horizon";
                tvAutoLockMeta.setText(String.format(
                        Locale.US,
                        "AZ %.1f° • EL %.1f° • MAG %.1f%s",
                        lockedBody.getAzimuthDeg(),
                        lockedBody.getElevationDeg(),
                        lockedBody.getMagnitude(),
                        horizonNote
                ));
            }
        });

        autoLockCard.setOnClickListener(v -> {
            if (currentLockedBody != null) {
                openCelestialDetailSheet(currentLockedBody);
            }
        });

        // Thumb-Zone Mode Switcher: Visible Only vs All-Sky X-Ray
        tabVisibleOnly.setOnClickListener(v -> selectMode(true));
        tabAllSkyXray.setOnClickListener(v -> selectMode(false));

        // Quick Search Modal
        btnQuickSearch.setOnClickListener(v -> {
            QuickSearchBottomSheet searchSheet = new QuickSearchBottomSheet();
            searchSheet.setCatalog(catalog);
            searchSheet.setOnTargetSelectedListener(selected -> {
                skyOverlayView.setGuidedTarget(selected);
                openCelestialDetailSheet(selected);
            });
            searchSheet.show(getSupportFragmentManager(), "quick_search");
        });

        // Tap-to-view GNSS & Coordinate Details Dialog
        gnssStatusPill.setOnClickListener(v -> showGnssDetailsDialog());
        tvNavGeoStatus.setOnClickListener(v -> showGnssDetailsDialog());

        // Synchronized Offline / Online API Mode Switch
        onlineTogglePill.setOnClickListener(v -> {
            setOnlineModeEnabled(!onlineModeEnabled);
            Toast.makeText(
                    this,
                    onlineModeEnabled
                            ? "Online Sync Enabled (SIMBAD / DSS2 / OpenSky cached)"
                            : "Offline Core Active (Zero Network Mode)",
                    Toast.LENGTH_SHORT
            ).show();
        });

        // Sky Dome Shading Toggle
        btnSkyDomeToggle.setOnClickListener(v -> {
            skyDomeEnabled = !skyDomeEnabled;
            applySkyDomeState();
        });

        // Astronomer Red-Light Toggle
        btnRedLightToggle.setOnClickListener(v -> {
            redLightMode = !redLightMode;
            applyRedLightState();
        });

        // Time Travel Scrubber (-12h to +12h)
        timeTravelSlider.addOnChangeListener((slider, value, fromUser) -> {
            int offsetMinutes = Math.round(value);
            timeOffsetMillis = offsetMinutes * 60_000L;
            updateTimeOffsetLabel(offsetMinutes);
            propagateCatalog();
        });

        findViewById(R.id.btnResetLiveTime).setOnClickListener(v -> timeTravelSlider.setValue(0f));

        View.OnClickListener filterListener = v -> skyOverlayView.setLayerVisibility(
                chipStars.isChecked(),
                chipConstellations.isChecked(),
                chipPlanets.isChecked(),
                chipSatellites.isChecked()
        );
        chipStars.setOnClickListener(filterListener);
        chipConstellations.setOnClickListener(filterListener);
        chipPlanets.setOnClickListener(filterListener);
        chipSatellites.setOnClickListener(filterListener);
    }

    private void selectMode(boolean visibleOnly) {
        if (this.visibleOnlyMode == visibleOnly) {
            return;
        }
        this.visibleOnlyMode = visibleOnly;
        skyOverlayView.setVisibleOnlyMode(visibleOnly);
        skySegmentationAnalyzer.setEnabled(visibleOnly && !skyDomeEnabled);
        applyModeToggleStyling();
    }

    private void toggleHudVisibility() {
        hudVisible = !hudVisible;
        setHudControlsVisibility(hudVisible ? View.VISIBLE : View.GONE);
        if (!hudVisible) {
            autoLockCard.setVisibility(View.GONE);
        } else if (currentLockedBody != null) {
            autoLockCard.setVisibility(View.VISIBLE);
        }
    }

    private void setHudControlsVisibility(int visibility) {
        gnssStatusPill.setVisibility(visibility);
        tvNavGeoStatus.setVisibility(visibility);
        onlineTogglePill.setVisibility(visibility);
        btnSkyDomeToggle.setVisibility(visibility);
        btnQuickSearch.setVisibility(visibility);
        btnRedLightToggle.setVisibility(visibility);
        modeToggleTrack.setVisibility(visibility);
        bottomHud.setVisibility(visibility);
    }

    private void applySkyDomeState() {
        skyOverlayView.setSkyDomeEnabled(skyDomeEnabled);
        cameraPreviewView.setVisibility(skyDomeEnabled ? View.GONE : View.VISIBLE);
        if (skySegmentationAnalyzer != null) {
            skySegmentationAnalyzer.setEnabled(visibleOnlyMode && !skyDomeEnabled);
        }
        btnSkyDomeToggle.setAlpha(skyDomeEnabled ? 1.0f : 0.65f);
    }

    private void applyRedLightState() {
        skyOverlayView.setRedLightMode(redLightMode);
        redLightTintOverlay.setVisibility(redLightMode ? View.VISIBLE : View.GONE);
        btnRedLightToggle.setAlpha(redLightMode ? 1.0f : 0.78f);
        int textAccent = redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(248, 250, 252);
        tvCompassTelemetry.setTextColor(textAccent);
        tvNavGeoStatus.setTextColor(redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(203, 213, 225));
        applyOnlineModeStyling();
    }

    private void applyModeToggleStyling() {
        int activeNavy = Color.rgb(6, 11, 25);
        int inactiveMuted = Color.rgb(148, 163, 184);

        if (visibleOnlyMode) {
            tabVisibleOnly.setBackgroundResource(R.drawable.bg_mode_tab_active);
            tabVisibleOnly.setTextColor(activeNavy);
            tabVisibleOnly.setTypeface(null, Typeface.BOLD);

            tabAllSkyXray.setBackground(null);
            tabAllSkyXray.setTextColor(inactiveMuted);
            tabAllSkyXray.setTypeface(null, Typeface.NORMAL);
        } else {
            tabVisibleOnly.setBackground(null);
            tabVisibleOnly.setTextColor(inactiveMuted);
            tabVisibleOnly.setTypeface(null, Typeface.NORMAL);

            tabAllSkyXray.setBackgroundResource(R.drawable.bg_mode_tab_active);
            tabAllSkyXray.setTextColor(activeNavy);
            tabAllSkyXray.setTypeface(null, Typeface.BOLD);
        }
    }

    private void applyAllUiStates() {
        skyOverlayView.setVisibleOnlyMode(visibleOnlyMode);
        skyOverlayView.setLayerVisibility(
                chipStars.isChecked(),
                chipConstellations.isChecked(),
                chipPlanets.isChecked(),
                chipSatellites.isChecked()
        );
        skySegmentationAnalyzer.setEnabled(visibleOnlyMode && !skyDomeEnabled);
        applyModeToggleStyling();
        applySkyDomeState();
        applyRedLightState();
        int offsetMins = (int) (timeOffsetMillis / 60_000L);
        timeTravelSlider.setValue(Math.max(-720f, Math.min(720f, offsetMins)));
        updateTimeOffsetLabel(offsetMins);
        applyOnlineModeStyling();
        setHudControlsVisibility(hudVisible ? View.VISIBLE : View.GONE);
    }

    private void setOnlineModeEnabled(boolean enabled) {
        onlineModeEnabled = enabled;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ONLINE_MODE, enabled)
                .apply();
        applyOnlineModeStyling();
    }

    private void applyOnlineModeStyling() {
        if (tvOnlineBadge == null || viewOnlineDot == null) {
            return;
        }
        if (onlineModeEnabled) {
            tvOnlineBadge.setText("ONLINE");
            tvOnlineBadge.setTextColor(redLightMode ? Color.rgb(252, 165, 165) : Color.rgb(52, 211, 153));
            viewOnlineDot.setBackgroundTintList(ColorStateList.valueOf(
                    redLightMode ? Color.rgb(239, 68, 68) : Color.rgb(16, 185, 129)
            ));
        } else {
            tvOnlineBadge.setText("OFFLINE");
            tvOnlineBadge.setTextColor(redLightMode ? Color.rgb(248, 113, 113) : Color.rgb(203, 213, 225));
            viewOnlineDot.setBackgroundTintList(ColorStateList.valueOf(
                    redLightMode ? Color.rgb(185, 28, 28) : Color.rgb(148, 163, 184)
            ));
        }
    }

    private void updateTimeOffsetLabel(int offsetMinutes) {
        if (offsetMinutes == 0) {
            tvTimeOffset.setText("LIVE");
        } else {
            int absMins = Math.abs(offsetMinutes);
            int hrs = absMins / 60;
            int mins = absMins % 60;
            String sign = offsetMinutes > 0 ? "+" : "-";
            tvTimeOffset.setText(String.format(Locale.US, "%s%dh%02dm", sign, hrs, mins));
        }
    }

    private void restoreUiState(@NonNull Bundle state) {
        visibleOnlyMode = state.getBoolean(STATE_VISIBLE_ONLY, false);
        redLightMode = state.getBoolean(STATE_RED_LIGHT, false);
        skyDomeEnabled = state.getBoolean(STATE_SKY_DOME, false);
        hudVisible = state.getBoolean(STATE_HUD_VISIBLE, true);
        timeOffsetMillis = state.getLong(STATE_TIME_OFFSET, 0L);
        pendingGuidedTargetId = state.getString(STATE_GUIDED_ID, null);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_VISIBLE_ONLY, visibleOnlyMode);
        outState.putBoolean(STATE_RED_LIGHT, redLightMode);
        outState.putBoolean(STATE_SKY_DOME, skyDomeEnabled);
        outState.putBoolean(STATE_HUD_VISIBLE, hudVisible);
        outState.putLong(STATE_TIME_OFFSET, timeOffsetMillis);
        CelestialBody guided = skyOverlayView.getGuidedTarget();
        outState.putString(STATE_GUIDED_ID, guided != null ? guided.getId() : null);
    }

    private void openCelestialDetailSheet(@NonNull CelestialBody body) {
        boolean isGuided = skyOverlayView.getGuidedTarget() == body;
        double lat = latestFix != null ? latestFix.getLatitudeDeg() : 0.0;
        double lon = latestFix != null ? latestFix.getLongitudeDeg() : 0.0;
        CelestialDetailBottomSheet sheet = CelestialDetailBottomSheet.newInstance(
                body, isGuided, onlineModeEnabled, lat, lon
        );
        sheet.setOnOnlineModeSyncListener(this::setOnlineModeEnabled);
        sheet.setOnGuideTargetListener((bodyId, enableGuidance) -> {
            if (!enableGuidance) {
                skyOverlayView.setGuidedTarget(null);
                return;
            }
            for (CelestialBody candidate : catalog) {
                if (candidate.getId().equals(bodyId)) {
                    skyOverlayView.setGuidedTarget(candidate);
                    break;
                }
            }
        });
        sheet.show(getSupportFragmentManager(), "celestial_detail");
    }

    private void loadLocalCatalogs() {
        final android.content.Context appCtx = getApplicationContext();

        // Background Task 1: Fast-path SQLite verification / async extraction
        AstrometricsDatabaseHelper.getInstance(appCtx).warmupAsync(backgroundExecutor, null);

        // Background Task 2: Instant Tier-1 stream (Constellations, Solar System, Satellites & Landmark Stars)
        backgroundExecutor.execute(() -> {
            try {
                List<CelestialBody> tier1 = CelestialFactory.loadTier1LandmarkCatalog(appCtx);
                runOnUiThread(() -> {
                    catalog = new ArrayList<>(tier1);
                    skyOverlayView.setCelestialBodies(catalog);
                    if (pendingGuidedTargetId != null) {
                        for (CelestialBody b : catalog) {
                            if (b.getId().equals(pendingGuidedTargetId)) {
                                skyOverlayView.setGuidedTarget(b);
                                pendingGuidedTargetId = null;
                                break;
                            }
                        }
                    }
                    propagateCatalog();
                });
            } catch (Exception e) {
                runOnUiThread(() -> tvCompassTelemetry.setText("Catalog error"));
            }
        });

        // Background Task 3: Async Spatial Quadtree + Tier-2 deep stars and purified DSOs
        backgroundExecutor.execute(() -> {
            try {
                SpatialStarIndex starIndex = SpatialStarIndex.loadFromAssets(appCtx.getAssets());
                runOnUiThread(() -> skyOverlayView.setSpatialStarIndex(starIndex));

                List<CelestialBody> tier2 = CelestialFactory.loadTier2DeepCatalog(appCtx);
                runOnUiThread(() -> {
                    List<CelestialBody> merged = new ArrayList<>(catalog.size() + tier2.size());
                    merged.addAll(catalog);
                    merged.addAll(tier2);
                    catalog = merged;
                    skyOverlayView.appendCatalogBodies(tier2);
                    if (pendingGuidedTargetId != null) {
                        for (CelestialBody b : catalog) {
                            if (b.getId().equals(pendingGuidedTargetId)) {
                                skyOverlayView.setGuidedTarget(b);
                                break;
                            }
                        }
                        pendingGuidedTargetId = null;
                    }
                    propagateCatalog();
                });
            } catch (Exception ignored) {
            }
        });
    }

    private boolean hasRequiredPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestRequiredPermissions() {
        permissionLauncher.launch(new String[]{
                Manifest.permission.CAMERA,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    private void startCameraAndSensors() {
        startCameraX();
        startSensorsIfPermitted();
    }

    private void startCameraX() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
                ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            if (isDestroyed() || isFinishing()) {
                return;
            }
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(cameraPreviewView.getSurfaceProvider());

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                imageAnalysis.setAnalyzer(analysisExecutor, skySegmentationAnalyzer);

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalysis
                );
            } catch (ExecutionException | InterruptedException ignored) {
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void startSensorsIfPermitted() {
        if (!hasRequiredPermissions() || sensorsActive) {
            return;
        }
        sensorsActive = true;

        locationStrategy.start(new LocationStrategy.Listener() {
            @Override
            public void onLocationUpdated(@NonNull GnssFix fix) {
                latestFix = fix;
                locationPromptShown = false;
                dismissLocationPromptDialog();
                updateMicroTelemetry();
                propagateCatalog();
            }

            @Override
            public void onGnssTelemetryUpdated(@NonNull GnssTelemetry telemetry) {
                latestTelemetry = telemetry;
                updateNavicStatusBadge();
            }

            @Override
            public void onProviderChanged(@NonNull String activeProviderLabel, boolean isFallback) {
                if (isFallback) {
                    activeFallbackAgent = activeProviderLabel.replace("Fallback: ", "").trim();
                } else {
                    activeFallbackAgent = "GPS";
                }
                updateNavicStatusBadge();
            }

            @Override
            public void onLocationServicesDisabled() {
                runOnUiThread(() -> showEnableLocationModalPrompt());
            }

            @Override
            public void onLocationServicesResumed() {
                runOnUiThread(() -> {
                    locationPromptShown = false;
                    dismissLocationPromptDialog();
                    updateMicroTelemetry();
                    propagateCatalog();
                });
            }
        });

        orientationFilter.start((rotationMatrix9, azimuthDeg, pitchDeg) -> {
            skyOverlayView.updateOrientation(rotationMatrix9);
            latestAzimuthDeg = azimuthDeg;
            latestElevationDeg = pitchDeg;
            hasOrientationReadout = true;
            skySegmentationAnalyzer.updateCameraOrientation(
                    pitchDeg, (float) skyOverlayView.getVerticalFovDeg()
            );
            updateMicroTelemetry();
        });

        mainHandler.removeCallbacks(propagationTicker);
        mainHandler.post(propagationTicker);
    }

    private void showEnableLocationModalPrompt() {
        if (locationPromptShown || isFinishing() || isDestroyed()) {
            return;
        }
        locationPromptShown = true;
        locationPromptDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Enable Location Services")
                .setMessage("Device Location Services are turned off. Enable GPS & NavIC location services so ChronoSky AR can compute exact Local Sidereal Time and accurate star positions for your sky.")
                .setCancelable(false)
                .setPositiveButton("Open Location Settings", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton("Not Now", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void dismissLocationPromptDialog() {
        if (locationPromptDialog != null && locationPromptDialog.isShowing()) {
            locationPromptDialog.dismiss();
        }
        locationPromptDialog = null;
    }

    private void updateMicroTelemetry() {
        double fov = skyOverlayView.getVerticalFovDeg();
        double zoomX = SkyOverlayView.computeZoomFactor(fov);
        if (hasOrientationReadout) {
            String cardinal = AstronomicalConverter.azimuthToCardinal(latestAzimuthDeg);
            tvCompassTelemetry.setText(String.format(
                    Locale.US,
                    "AZ %03.0f° %s • EL %+03.0f° • %.1fx",
                    latestAzimuthDeg,
                    cardinal,
                    latestElevationDeg,
                    zoomX
            ));
        } else {
            tvCompassTelemetry.setText(String.format(Locale.US, "AZ ---° • EL ---° • %.1fx", zoomX));
        }

        String navSource = latestTelemetry != null
                ? latestTelemetry.formatStatusModeLabel()
                : activeFallbackAgent;
        String coordsStr = latestFix != null
                ? String.format(
                        Locale.US,
                        "%.2f°%s, %.2f°%s",
                        Math.abs(latestFix.getLatitudeDeg()),
                        latestFix.getLatitudeDeg() >= 0 ? "N" : "S",
                        Math.abs(latestFix.getLongitudeDeg()),
                        latestFix.getLongitudeDeg() >= 0 ? "E" : "W"
                )
                : "--.--°, --.--°";
        String calLabel = orientationFilter.getCalibrationLabel();
        String calShort = calLabel.startsWith("High")
                ? "CAL OK"
                : (calLabel.startsWith("Medium") ? "CAL MED" : "CAL LOW");
        tvNavGeoStatus.setText(String.format(Locale.US, "%s • %s • %s", navSource, coordsStr, calShort));
    }

    private void updateNavicStatusBadge() {
        if (latestTelemetry == null) {
            tvNavicBadge.setText("Searching…");
            viewGnssDot.setBackgroundTintList(ColorStateList.valueOf(Color.rgb(245, 158, 11)));
            updateMicroTelemetry();
            return;
        }

        tvNavicBadge.setText(latestTelemetry.formatConciseBadge());
        int dotColor = latestTelemetry.isNavicDetected()
                ? Color.rgb(0, 229, 255)
                : Color.rgb(245, 158, 11);
        viewGnssDot.setBackgroundTintList(ColorStateList.valueOf(dotColor));
        updateMicroTelemetry();
    }

    private void showGnssDetailsDialog() {
        StringBuilder msg = new StringBuilder();
        double fov = skyOverlayView.getVerticalFovDeg();
        double maxMag = SkyOverlayView.computeMaxVisibleMagnitude(fov);
        double zoomX = SkyOverlayView.computeZoomFactor(fov);

        if (latestTelemetry != null) {
            msg.append(String.format(Locale.US, "Status    : %s\n", latestTelemetry.formatStatusModeLabel()));
        }
        if (latestFix != null) {
            double lat = latestFix.getLatitudeDeg();
            double lon = latestFix.getLongitudeDeg();
            msg.append(String.format(
                    Locale.US,
                    "Latitude  : %.5f° %s\nLongitude : %.5f° %s\nAltitude  : %.1f m (±%.0f m)\nProvider  : %s\n",
                    Math.abs(lat), lat >= 0 ? "N" : "S",
                    Math.abs(lon), lon >= 0 ? "E" : "W",
                    latestFix.getAltitudeMeters(),
                    latestFix.getAccuracyMeters(),
                    latestFix.getProvider().toUpperCase(Locale.US)
            ));
        } else {
            msg.append("Location  : Acquiring Fix…\nFallback  : ").append(activeFallbackAgent).append("\n");
        }

        msg.append(String.format(
                Locale.US,
                "Sensors   : %s\nOptics    : FOV %.1f° (%.1fx Zoom • Mag %.1f)\n",
                orientationFilter.getCalibrationLabel(),
                fov,
                zoomX,
                maxMag
        ));

        msg.append("\nConstellations:\n");
        if (latestTelemetry != null) {
            msg.append(latestTelemetry.formatDetailedBreakdown());
        } else {
            msg.append("Scanning hardware GNSS channels…");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Live GNSS, NavIC & Optics Telemetry")
                .setMessage(msg.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void propagateCatalog() {
        if (latestFix == null || catalog.isEmpty()) {
            return;
        }
        long targetUtc = System.currentTimeMillis() + timeOffsetMillis;
        for (CelestialBody body : catalog) {
            body.updateHorizontalCoordinates(
                    latestFix.getLatitudeDeg(),
                    latestFix.getLongitudeDeg(),
                    latestFix.getAltitudeMeters(),
                    targetUtc
            );
        }
        skyOverlayView.setObserverContext(
                latestFix.getLatitudeDeg(),
                latestFix.getLongitudeDeg(),
                latestFix.getAltitudeMeters(),
                targetUtc
        );
        skyOverlayView.invalidate();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasRequiredPermissions()) {
            startSensorsIfPermitted();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorsActive) {
            sensorsActive = false;
            locationStrategy.stop();
            orientationFilter.stop();
            mainHandler.removeCallbacks(propagationTicker);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dismissLocationPromptDialog();
        skyOverlayView.releaseResources();
        backgroundExecutor.shutdownNow();
        analysisExecutor.shutdownNow();
    }
}
