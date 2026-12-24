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
    private static final Object LOCK = new Object();

    private SensorManager sensorManager;
    private Sensor activeSensor;

    private HandlerThread sensorThread;
    private Handler sensorHandler;

    private float qx = 0f;
    private float qy = 0f;
    private float qz = 0f;
    private float qw = 1f;

    private long lastTimestampNs = 0L;
    private float accumulatedDt = 0f;

    private boolean hasData = false;
    private boolean running = false;
    private long sampleCount = 0L;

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

    @Override
    public void onSensorChanged(SensorEvent event) {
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
            float t = 1f - (x * x + y * y + z * z);
            w = t > 0f ? (float) Math.sqrt(t) : 0f;
        }

        long countNow;
        float dtNow;

        synchronized (LOCK) {
            if (!running) {
                return;
            }

            if (lastTimestampNs != 0L) {
                long diffNs = event.timestamp - lastTimestampNs;
                if (diffNs > 0L && diffNs < 250_000_000L) {
                    accumulatedDt += diffNs / 1_000_000_000.0f;
                }
            }
            lastTimestampNs = event.timestamp;

            qx = x;
            qy = y;
            qz = z;
            qw = w;
            hasData = true;
            sampleCount++;
            countNow = sampleCount;
            dtNow = accumulatedDt;
        }

        if (countNow % 60 == 0) {
            Log.d(
                TAG,
                "SAMPLES=" + countNow +
                " Q=(" + x + ", " + y + ", " + z + ", " + w + ")" +
                " ACC_DT=" + dtNow +
                " SENSOR=" + type
            );
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        Log.d(TAG, "Accuracy changed: " + accuracy);
    }

    private boolean startSensor(boolean useMagnetometer) {
        synchronized (LOCK) {
            if (running) {
                return true;
            }

            Context context = CoronaEnvironment.getApplicationContext();
            if (context == null) {
                Log.e(TAG, "Application context unavailable");
                return false;
            }

            SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) {
                Log.e(TAG, "SensorManager unavailable");
                return false;
            }

            Sensor sensor = null;
            if (useMagnetometer) {
                sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                if (sensor == null) {
                    Log.w(TAG, "Rotation Vector unavailable, falling back to Game Rotation Vector");
                    sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
                }
            } else {
                sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
                if (sensor == null) {
                    Log.w(TAG, "Game Rotation Vector unavailable, falling back to Rotation Vector");
                    sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                }
            }

            if (sensor == null) {
                Log.e(TAG, "No compatible rotation sensor found");
                return false;
            }

            HandlerThread thread = new HandlerThread("NORTHSTAR-SensorThread");
            thread.start();
            Handler handler = new Handler(thread.getLooper());

            lastTimestampNs = 0L;
            accumulatedDt = 0f;
            sampleCount = 0L;
            hasData = false;
            qx = 0f;
            qy = 0f;
            qz = 0f;
            qw = 1f;

            boolean registered = sm.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                handler
            );

            if (!registered) {
                Log.e(TAG, "Sensor registration failed");
                thread.quitSafely();
                return false;
            }

            sensorManager = sm;
            activeSensor = sensor;
            sensorThread = thread;
            sensorHandler = handler;
            running = true;

            Log.i(
                TAG,
                "STARTED: " + sensor.getName() +
                " TYPE=" + sensor.getType() +
                " MIN_DELAY_US=" + sensor.getMinDelay()
            );

            return true;
        }
    }

    private void stopSensor() {
        SensorManager smToUnregister;
        HandlerThread threadToQuit;

        synchronized (LOCK) {
            running = false;
            smToUnregister = sensorManager;
            threadToQuit = sensorThread;

            sensorManager = null;
            activeSensor = null;
            sensorThread = null;
            sensorHandler = null;
            lastTimestampNs = 0L;
            accumulatedDt = 0f;
        }

        if (smToUnregister != null) {
            smToUnregister.unregisterListener(this);
        }
        if (threadToQuit != null) {
            threadToQuit.quitSafely();
        }

        Log.i(TAG, "STOPPED");
    }

    private class StartWrapper implements NamedJavaFunction {
        @Override
        public String getName() {
            return "start";
        }

        @Override
        public int invoke(LuaState L) {
            boolean useMag = false;
            if (L.getTop() >= 1 && L.isBoolean(1)) {
                useMag = L.toBoolean(1);
            }
            boolean result = startSensor(useMag);
            L.pushBoolean(result);
            return 1;
        }
    }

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

    private class GetQuatWrapper implements NamedJavaFunction {
        @Override
        public String getName() {
            return "getQuat";
        }

        @Override
        public int invoke(LuaState L) {
            boolean ok;
            float x, y, z, w, dt;

            synchronized (LOCK) {
                ok = hasData;
                x = qx;
                y = qy;
                z = qz;
                w = qw;
                dt = accumulatedDt;
                accumulatedDt = 0f;
            }

            L.pushBoolean(ok);
            L.pushNumber(x);
            L.pushNumber(y);
            L.pushNumber(z);
            L.pushNumber(w);
            L.pushNumber(dt);
            return 6;
        }
    }
}
