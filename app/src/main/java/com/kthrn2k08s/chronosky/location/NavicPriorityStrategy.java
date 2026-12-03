package com.kthrn2k08s.chronosky.location;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;

/**
 * LocationStrategy that prioritizes hardware GNSS with GnssStatus.Callback monitoring
 * for Indian NavIC (CONSTELLATION_IRNSS) satellites, automatically falling back to
 * standard GNSS / network providers if hardware GPS is unavailable or times out.
 * Zero mock or demo coordinates are ever emitted.
 */
public class NavicPriorityStrategy implements LocationStrategy {

    private static final long GPS_MIN_TIME_MS = 1000L;
    private static final float GPS_MIN_DISTANCE_M = 0f;
    private static final long FALLBACK_TIMEOUT_MS = 10000L;

    private final Context appContext;
    private final LocationManager locationManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean running = false;
    private boolean hasHardwareGpsFix = false;
    private boolean fallbackActive = false;
    private boolean providerReceiverRegistered = false;

    private final BroadcastReceiver locationModeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!running || listener == null) {
                return;
            }
            if (!isSystemLocationEnabled()) {
                listener.onLocationServicesDisabled();
            } else {
                resumeAfterLocationEnabled();
            }
        }
    };

    private final Runnable fallbackTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (running && !hasHardwareGpsFix && !fallbackActive) {
                activateFallbackProvider("Hardware GNSS timeout");
            }
        }
    };

    private final GnssStatus.Callback gnssStatusCallback = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            if (!running || listener == null) {
                return;
            }
            int total = status.getSatelliteCount();
            int used = 0;
            int navicSignal = 0;
            int navicLocked = 0;
            int gpsCount = 0;
            int glonassCount = 0;
            int galileoCount = 0;
            int beidouCount = 0;

            for (int i = 0; i < total; i++) {
                boolean usedInFix = status.usedInFix(i);
                boolean hasValidSignal = status.getCn0DbHz(i) > 0.0f;
                if (usedInFix) {
                    used++;
                }
                int constellation = status.getConstellationType(i);
                if (constellation == GnssStatus.CONSTELLATION_IRNSS) {
                    if (hasValidSignal) {
                        navicSignal++;
                    }
                    if (usedInFix) {
                        navicLocked++;
                    }
                } else if (usedInFix || hasValidSignal) {
                    if (constellation == GnssStatus.CONSTELLATION_GPS) {
                        gpsCount++;
                    } else if (constellation == GnssStatus.CONSTELLATION_GLONASS) {
                        glonassCount++;
                    } else if (constellation == GnssStatus.CONSTELLATION_GALILEO) {
                        galileoCount++;
                    } else if (constellation == GnssStatus.CONSTELLATION_BEIDOU) {
                        beidouCount++;
                    }
                }
            }

            listener.onGnssTelemetryUpdated(new GnssTelemetry(
                    total, used, navicSignal, navicLocked, gpsCount, glonassCount, galileoCount, beidouCount
            ));
        }
    };

    private final LocationListener hardwareLocationListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            if (!running || listener == null) {
                return;
            }
            if (LocationManager.GPS_PROVIDER.equals(location.getProvider())) {
                hasHardwareGpsFix = true;
                mainHandler.removeCallbacks(fallbackTimeoutTask);
                if (fallbackActive) {
                    fallbackActive = false;
                    listener.onProviderChanged("GNSS (NavIC Priority)", false);
                }
            }
            emitLocation(location);
        }

        @Override
        public void onProviderEnabled(@NonNull String provider) {
            if (running && LocationManager.GPS_PROVIDER.equals(provider)) {
                requestGpsUpdates();
            }
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
            if (running && !isSystemLocationEnabled() && listener != null) {
                listener.onLocationServicesDisabled();
            }
            if (running && LocationManager.GPS_PROVIDER.equals(provider) && !fallbackActive) {
                activateFallbackProvider("GPS provider disabled");
            }
        }
    };

    public NavicPriorityStrategy(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.locationManager = (LocationManager) appContext.getSystemService(Context.LOCATION_SERVICE);
    }

    public boolean isSystemLocationEnabled() {
        return locationManager != null && LocationManagerCompat.isLocationEnabled(locationManager);
    }

    @Override
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    public void start(@NonNull Listener listener) {
        if (running || locationManager == null) {
            return;
        }
        this.listener = listener;
        this.running = true;
        this.hasHardwareGpsFix = false;
        this.fallbackActive = false;

        if (!providerReceiverRegistered) {
            IntentFilter filter = new IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION);
            filter.addAction(LocationManager.MODE_CHANGED_ACTION);
            ContextCompat.registerReceiver(appContext, locationModeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            providerReceiverRegistered = true;
        }

        if (!isSystemLocationEnabled()) {
            listener.onLocationServicesDisabled();
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                locationManager.registerGnssStatusCallback(ContextCompat.getMainExecutor(appContext), gnssStatusCallback);
            } else {
                locationManager.registerGnssStatusCallback(gnssStatusCallback, mainHandler);
            }
        } catch (SecurityException ignored) {
            // Handled by caller permission flow
        }

        boolean gpsEnabled = false;
        try {
            gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception ignored) {
        }

        // Emit freshest hardware last-known fix immediately on startup to prevent 0° freeze
        emitBestLastKnownLocation();

        if (gpsEnabled) {
            listener.onProviderChanged("GNSS (NavIC Priority)", false);
            requestGpsUpdates();
            requestImmediateIndoorFallback();
            mainHandler.postDelayed(fallbackTimeoutTask, FALLBACK_TIMEOUT_MS);
        } else {
            activateFallbackProvider("GPS hardware disabled");
        }
    }

    @Override
    @SuppressLint("MissingPermission")
    public void stop() {
        if (!running || locationManager == null) {
            return;
        }
        running = false;
        mainHandler.removeCallbacks(fallbackTimeoutTask);
        if (providerReceiverRegistered) {
            try {
                appContext.unregisterReceiver(locationModeReceiver);
            } catch (Exception ignored) {
            }
            providerReceiverRegistered = false;
        }
        try {
            locationManager.unregisterGnssStatusCallback(gnssStatusCallback);
        } catch (Exception ignored) {
        }
        try {
            locationManager.removeUpdates(hardwareLocationListener);
        } catch (Exception ignored) {
        }
        listener = null;
    }

    @Override
    public String getStrategyName() {
        return "NavIC Priority GNSS";
    }

    @SuppressLint("MissingPermission")
    private void requestGpsUpdates() {
        try {
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    GPS_MIN_TIME_MS,
                    GPS_MIN_DISTANCE_M,
                    hardwareLocationListener,
                    Looper.getMainLooper()
            );
        } catch (Exception ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void activateFallbackProvider(String reason) {
        if (!running || locationManager == null || listener == null) {
            return;
        }
        fallbackActive = true;

        String fallbackProvider = selectBestFallbackProvider();
        if (fallbackProvider == null) {
            listener.onProviderChanged("GNSS Unavailable", true);
            return;
        }

        listener.onProviderChanged("Fallback: " + fallbackProvider.toUpperCase(), true);
        try {
            locationManager.requestLocationUpdates(
                    fallbackProvider,
                    GPS_MIN_TIME_MS * 2,
                    GPS_MIN_DISTANCE_M,
                    hardwareLocationListener,
                    Looper.getMainLooper()
            );
            emitLastKnownIfPresent(fallbackProvider);
        } catch (Exception ignored) {
        }
    }

    private String selectBestFallbackProvider() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                    return LocationManager.FUSED_PROVIDER;
                }
            } catch (Exception ignored) {
            }
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                return LocationManager.NETWORK_PROVIDER;
            }
        } catch (Exception ignored) {
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
                return LocationManager.PASSIVE_PROVIDER;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private void emitBestLastKnownLocation() {
        Location best = null;
        String[] candidates = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new String[]{LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}
                : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};

        for (String provider : candidates) {
            try {
                Location loc = locationManager.getLastKnownLocation(provider);
                if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                    best = loc;
                }
            } catch (Exception ignored) {
            }
        }
        if (best != null) {
            emitLocation(best);
        }
    }

    @SuppressLint("MissingPermission")
    private void resumeAfterLocationEnabled() {
        if (!running || locationManager == null || listener == null) {
            return;
        }
        listener.onLocationServicesResumed();
        emitBestLastKnownLocation();
        boolean gpsEnabled = false;
        try {
            gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception ignored) {
        }
        if (gpsEnabled) {
            fallbackActive = false;
            listener.onProviderChanged("GNSS (NavIC Priority)", false);
            requestGpsUpdates();
            requestImmediateIndoorFallback();
            mainHandler.removeCallbacks(fallbackTimeoutTask);
            if (!hasHardwareGpsFix) {
                mainHandler.postDelayed(fallbackTimeoutTask, FALLBACK_TIMEOUT_MS);
            }
        } else {
            activateFallbackProvider("Location resumed without GPS hardware");
        }
    }

    @SuppressLint("MissingPermission")
    private void requestImmediateIndoorFallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            String fallback = selectBestFallbackProvider();
            if (fallback != null) {
                try {
                    locationManager.getCurrentLocation(
                            fallback,
                            null,
                            mainHandler::post,
                            loc -> {
                                if (running && loc != null && !hasHardwareGpsFix) {
                                    emitLocation(loc);
                                }
                            }
                    );
                } catch (Exception ignored) {
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void emitLastKnownIfPresent(String provider) {
        try {
            Location last = locationManager.getLastKnownLocation(provider);
            if (last != null) {
                emitLocation(last);
            }
        } catch (Exception ignored) {
        }
    }

    private void emitLocation(Location location) {
        if (listener == null) {
            return;
        }
        GnssFix fix = new GnssFix(
                location.getLatitude(),
                location.getLongitude(),
                location.hasAltitude() ? location.getAltitude() : 0.0,
                location.hasAccuracy() ? location.getAccuracy() : 0f,
                location.getProvider() != null ? location.getProvider() : "unknown",
                location.getTime() > 0 ? location.getTime() : System.currentTimeMillis()
        );
        listener.onLocationUpdated(fix);
    }
}
