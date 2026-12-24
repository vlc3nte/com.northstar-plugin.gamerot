package plugin.yodo1;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import com.ansca.corona.CoronaEnvironment;
import com.naef.jnlua.JavaFunction;
import com.naef.jnlua.LuaState;
import com.naef.jnlua.NamedJavaFunction;

public class LuaLoader implements JavaFunction, SensorEventListener {

    private static final String TAG = "NORTHSTAR";

    private SensorManager sensorManager;
    private Sensor activeSensor;

    private HandlerThread sensorThread;
    private Handler sensorHandler;

    private float qx = 0f;
    private float qy = 0f;
    private float qz = 0f;
    private float qw = 1f;

    private long lastTimestampNs = 0L;
    private float lastDt = 0f;

    private boolean hasData = false;
    private boolean running = false;

    private long sampleCount = 0;

    // ========================================================
    // LUA REGISTRATION
    // ========================================================

    @Override
    public int invoke(LuaState L) {

        NamedJavaFunction[] functions = new NamedJavaFunction[] {
            new StartWrapper(),
            new StopWrapper(),
            new GetQuatWrapper()
        };

        String libName = L.toString(1);

        L.register(libName, functions);

        return 1;
    }

    // ========================================================
    // SENSOR CALLBACK
    // ========================================================

    @Override
    public synchronized void onSensorChanged(SensorEvent event) {

        int type = event.sensor.getType();

        if (type != Sensor.TYPE_GAME_ROTATION_VECTOR &&
            type != Sensor.TYPE_ROTATION_VECTOR) {
            return;
        }

        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];

        float w;

        if (event.values.length >= 4) {

            w = event.values[3];

        } else {

            float t = 1f - (x*x + y*y + z*z);

            w = t > 0f
                ? (float) Math.sqrt(t)
                : 0f;
        }

        if (lastTimestampNs != 0L) {

            float dt = (event.timestamp - lastTimestampNs)
                * 1e-9f;

            if (dt > 0f && dt < 0.25f) {
                lastDt += dt;
            }
        }

        lastTimestampNs = event.timestamp;

        qx = x;
        qy = y;
        qz = z;
        qw = w;

        hasData = true;

        sampleCount++;

        // Log every 30 samples to avoid flooding Logcat.
        if (sampleCount % 30 == 0) {

            Log.d(
                TAG,
                "SAMPLES=" + sampleCount +
                " Q=(" +
                x + ", " +
                y + ", " +
                z + ", " +
                w + ")" +
                " DT=" + lastDt +
                " SENSOR=" + type
            );
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ========================================================
    // SENSOR START
    // ========================================================

    private synchronized boolean startSensor() {

        if (running) {
            return true;
        }

        Context context =
            CoronaEnvironment.getApplicationContext();

        if (context == null) {
            Log.e(TAG, "Application context unavailable");
            return false;
        }

        sensorManager = (SensorManager)
            context.getSystemService(Context.SENSOR_SERVICE);

        if (sensorManager == null) {
            Log.e(TAG, "SensorManager unavailable");
            return false;
        }

        activeSensor = sensorManager.getDefaultSensor(
            Sensor.TYPE_GAME_ROTATION_VECTOR
        );

        if (activeSensor == null) {

            Log.w(TAG, "Game Rotation Vector unavailable. Trying Rotation Vector.");

            activeSensor = sensorManager.getDefaultSensor(
                Sensor.TYPE_ROTATION_VECTOR
            );
        }

        if (activeSensor == null) {

            Log.e(TAG, "No compatible rotation sensor found");

            sensorManager = null;
            return false;
        }

        sensorThread = new HandlerThread(
            "NORTHSTAR-SensorThread"
        );

        sensorThread.start();

        sensorHandler = new Handler(
            sensorThread.getLooper()
        );

        lastTimestampNs = 0L;
        lastDt = 0f;
        sampleCount = 0;

        hasData = false;

        qx = 0f;
        qy = 0f;
        qz = 0f;
        qw = 1f;

        boolean registered = sensorManager.registerListener(
            this,
            activeSensor,
            SensorManager.SENSOR_DELAY_GAME,
            sensorHandler
        );

        if (!registered) {

            Log.e(TAG, "Sensor registration failed");

            sensorThread.quitSafely();

            sensorThread = null;
            sensorHandler = null;
            sensorManager = null;
            activeSensor = null;

            return false;
        }

        running = true;

        Log.i(
            TAG,
            "STARTED: " + activeSensor.getName() +
            " TYPE=" + activeSensor.getType() +
            " MIN_DELAY=" + activeSensor.getMinDelay()
        );

        return true;
    }

    // ========================================================
    // SENSOR STOP
    // ========================================================

    private synchronized void stopSensor() {

        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }

        running = false;

        if (sensorThread != null) {

            sensorThread.quitSafely();

            sensorThread = null;
            sensorHandler = null;
        }

        sensorManager = null;
        activeSensor = null;

        lastTimestampNs = 0L;
        lastDt = 0f;

        Log.i(TAG, "STOPPED");
    }

    // ========================================================
    // LUA START
    // ========================================================

    private class StartWrapper implements NamedJavaFunction {

        @Override
        public String getName() {
            return "start";
        }

        @Override
        public int invoke(LuaState L) {

            boolean result = startSensor();

            L.pushBoolean(result);

            return 1;
        }
    }

    // ========================================================
    // LUA STOP
    // ========================================================

    private class StopWrapper implements NamedJavaFunction {

        @Override
        public String getName() {
            return "stop";
        }

        @Override
        public int invoke(LuaState L) {

            stopSensor();

            return 0;
        }
    }

    // ========================================================
    // LUA QUATERNION
    // ========================================================

    private class GetQuatWrapper implements NamedJavaFunction {

        @Override
        public String getName() {
            return "getQuat";
        }

        @Override
        public int invoke(LuaState L) {

            synchronized (LuaLoader.this) {

                float dt = lastDt;

                lastDt = 0f;

                L.pushBoolean(hasData);

                L.pushNumber(qx);
                L.pushNumber(qy);
                L.pushNumber(qz);
                L.pushNumber(qw);

                L.pushNumber(dt);

                return 6;
            }
        }
    }
}
