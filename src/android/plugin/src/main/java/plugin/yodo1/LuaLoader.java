package plugin.yodo1;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;

import com.ansca.corona.CoronaEnvironment;
import com.naef.jnlua.JavaFunction;
import com.naef.jnlua.LuaState;
import com.naef.jnlua.NamedJavaFunction;

public class LuaLoader implements JavaFunction, SensorEventListener {
    private SensorManager sensorManager;
    private Sensor gameRotSensor;

    private volatile float qx = 0f, qy = 0f, qz = 0f, qw = 1f;
    private volatile long lastTimestampNs = 0L;
    private volatile float lastDt = 0f;
    private volatile boolean hasData = false;

    @Override
    public int invoke(LuaState L) {
        NamedJavaFunction[] luaFunctions = new NamedJavaFunction[] {
            new StartWrapper(),
            new StopWrapper(),
            new GetQuatWrapper()
        };
        String libName = L.toString(1);
        L.register(libName, luaFunctions);
        return 1;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_GAME_ROTATION_VECTOR) return;

        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        float w;
        if (event.values.length >= 4) {
            w = event.values[3];
        } else {
            float t = 1.0f - (x * x + y * y + z * z);
            w = (t > 0f) ? (float) Math.sqrt(t) : 0f;
        }

        if (lastTimestampNs != 0L) {
            float dt = (event.timestamp - lastTimestampNs) * 1e-9f;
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
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private class StartWrapper implements NamedJavaFunction {
        @Override public String getName() { return "start"; }
        @Override public int invoke(LuaState L) {
            Context ctx = CoronaEnvironment.getApplicationContext();
            if (ctx != null && sensorManager == null) {
                sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
                gameRotSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
                if (gameRotSensor != null) {
                    lastTimestampNs = 0L;
                    lastDt = 0f;
                    boolean ok = sensorManager.registerListener(
                        LuaLoader.this,
                        gameRotSensor,
                        SensorManager.SENSOR_DELAY_GAME,
                        new Handler(Looper.getMainLooper())
                    );
                    L.pushBoolean(ok);
                    return 1;
                }
            }
            L.pushBoolean(false);
            return 1;
        }
    }

    private class StopWrapper implements NamedJavaFunction {
        @Override public String getName() { return "stop"; }
        @Override public int invoke(LuaState L) {
            if (sensorManager != null) {
                sensorManager.unregisterListener(LuaLoader.this);
                sensorManager = null;
            }
            return 0;
        }
    }

    private class GetQuatWrapper implements NamedJavaFunction {
        @Override public String getName() { return "getQuat"; }
        @Override public int invoke(LuaState L) {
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
