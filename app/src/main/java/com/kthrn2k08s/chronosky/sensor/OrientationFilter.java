package com.kthrn2k08s.chronosky.sensor;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import androidx.annotation.NonNull;

/**
 * Hardware orientation sensor fusion with smooth exponential low-pass filtering
 * over rotation vectors so AR celestial projections remain steady without jitter.
 */
public class OrientationFilter implements SensorEventListener {

    public interface Listener {
        void onOrientationUpdated(float[] rotationMatrix9, float azimuthDeg, float pitchDeg);
    }

    private static final float SMOOTHING_ALPHA = 0.18f;

    private final SensorManager sensorManager;
    private final Sensor rotationVectorSensor;
    private final Sensor accelerometerSensor;
    private final Sensor magneticSensor;

    private final float[] rawRotationMatrix = new float[9];
    private final float[] smoothedRotationMatrix = new float[9];
    private final float[] orientationAngles = new float[3];
    private final float[] accelData = new float[3];
    private final float[] magData = new float[3];

    private boolean hasAccel = false;
    private boolean hasMag = false;
    private boolean initialized = false;
    private volatile int lastAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM;
    private Listener listener;

    public OrientationFilter(@NonNull Context context) {
        this.sensorManager = (SensorManager) context.getApplicationContext()
                .getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            this.rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            this.accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            this.magneticSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        } else {
            this.rotationVectorSensor = null;
            this.accelerometerSensor = null;
            this.magneticSensor = null;
        }
    }

    public void start(@NonNull Listener listener) {
        this.listener = listener;
        if (sensorManager == null) {
            return;
        }
        if (rotationVectorSensor != null) {
            sensorManager.registerListener(this, rotationVectorSensor, SensorManager.SENSOR_DELAY_GAME);
        } else {
            if (accelerometerSensor != null) {
                sensorManager.registerListener(this, accelerometerSensor, SensorManager.SENSOR_DELAY_GAME);
            }
            if (magneticSensor != null) {
                sensorManager.registerListener(this, magneticSensor, SensorManager.SENSOR_DELAY_GAME);
            }
        }
    }

    public void stop() {
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        listener = null;
        initialized = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (listener == null) {
            return;
        }

        if (event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rawRotationMatrix, event.values);
            applyLowPassAndDispatch();
        } else if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, accelData, 0, 3);
            hasAccel = true;
            if (hasMag && SensorManager.getRotationMatrix(rawRotationMatrix, null, accelData, magData)) {
                applyLowPassAndDispatch();
            }
        } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, magData, 0, 3);
            hasMag = true;
            if (hasAccel && SensorManager.getRotationMatrix(rawRotationMatrix, null, accelData, magData)) {
                applyLowPassAndDispatch();
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        this.lastAccuracy = accuracy;
    }

    public String getCalibrationLabel() {
        switch (lastAccuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH:
                return "High Accuracy";
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM:
                return "Medium Accuracy";
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW:
                return "Low (Move phone in figure-8)";
            default:
                return "Uncalibrated (Move phone in figure-8)";
        }
    }

    private void applyLowPassAndDispatch() {
        if (!initialized) {
            System.arraycopy(rawRotationMatrix, 0, smoothedRotationMatrix, 0, 9);
            initialized = true;
        } else {
            for (int i = 0; i < 9; i++) {
                smoothedRotationMatrix[i] += SMOOTHING_ALPHA * (rawRotationMatrix[i] - smoothedRotationMatrix[i]);
            }
            reorthonormalize3x3(smoothedRotationMatrix);
        }

        SensorManager.getOrientation(smoothedRotationMatrix, orientationAngles);
        float azimuthDeg = computeCameraAzimuthDeg(smoothedRotationMatrix, orientationAngles[0]);
        float pitchDeg = computeCameraElevationDeg(smoothedRotationMatrix);

        listener.onOrientationUpdated(smoothedRotationMatrix, azimuthDeg, pitchDeg);
    }

    /**
     * Extracts rear-camera optical-axis azimuth in degrees [0, 360) from the 3x3 world rotation matrix.
     */
    public static float computeCameraAzimuthDeg(float[] m, float fallbackAzimuthRad) {
        if (m == null || m.length < 9) {
            return (float) ((Math.toDegrees(fallbackAzimuthRad) + 360.0) % 360.0);
        }
        double wx = -m[2];
        double wy = -m[5];
        if (wx * wx + wy * wy < 1e-6) {
            return (float) ((Math.toDegrees(fallbackAzimuthRad) + 360.0) % 360.0);
        }
        float az = (float) ((Math.toDegrees(Math.atan2(wx, wy)) + 360.0) % 360.0);
        return Float.isFinite(az) ? az : 0f;
    }

    /**
     * Extracts rear-camera optical-axis elevation in degrees strictly clamped to [-90, +90].
     * Horizon = 0 deg, straight up at zenith = +90 deg, straight down at nadir = -90 deg.
     */
    public static float computeCameraElevationDeg(float[] m) {
        if (m == null || m.length < 9) {
            return 0f;
        }
        double wx = -m[2];
        double wy = -m[5];
        double wz = -m[8];
        double norm = Math.sqrt(wx * wx + wy * wy + wz * wz);
        if (norm < 1e-6 || !Double.isFinite(norm)) {
            return 0f;
        }
        double sinEl = Math.max(-1.0, Math.min(1.0, wz / norm));
        float elDeg = (float) Math.toDegrees(Math.asin(sinEl));
        return Math.max(-90.0f, Math.min(90.0f, elDeg));
    }

    /**
     * Keeps the smoothed 3x3 rotation matrix orthonormal via Gram-Schmidt on rows.
     */
    private static void reorthonormalize3x3(float[] m) {
        // Row 0
        float norm0 = (float) Math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]);
        if (norm0 > 1e-5f) {
            m[0] /= norm0;
            m[1] /= norm0;
            m[2] /= norm0;
        }
        // Row 1 orthogonal to Row 0
        float dot01 = m[0] * m[3] + m[1] * m[4] + m[2] * m[5];
        m[3] -= dot01 * m[0];
        m[4] -= dot01 * m[1];
        m[5] -= dot01 * m[2];
        float norm1 = (float) Math.sqrt(m[3] * m[3] + m[4] * m[4] + m[5] * m[5]);
        if (norm1 > 1e-5f) {
            m[3] /= norm1;
            m[4] /= norm1;
            m[5] /= norm1;
        }
        // Row 2 = Row 0 x Row 1
        m[6] = m[1] * m[5] - m[2] * m[4];
        m[7] = m[2] * m[3] - m[0] * m[5];
        m[8] = m[0] * m[4] - m[1] * m[3];
    }
}
