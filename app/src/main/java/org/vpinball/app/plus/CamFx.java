package org.vpinball.app.plus;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import org.vpinball.app.jni.VPlusJNI;

/**
 * Experiments in the View tab, Future Pinball style:
 *  - Ball cam: the camera follows the ball up and down the table;
 *  - Look around: tilt the device to move the point of view a little, as if leaning over the glass.
 * Both drive the engine's live camera (Camera view style) and put the view back exactly as it was when turned off.
 */
final class CamFx implements SensorEventListener {
    private final Context c;
    private boolean ballCam, look;
    private float[] base;           // the view before the experiment (13 fields, see GetView)
    private volatile boolean running;
    private Thread thread;
    private SensorManager sm;
    private float[] rot0;           // device orientation when Look around started
    private volatile float tiltX, tiltY;

    CamFx(Context c) { this.c = c; }

    boolean ballCam() { return ballCam; }
    boolean lookAround() { return look; }

    void set(boolean ball, boolean lookAround) {
        boolean wasOn = ballCam || look;
        ballCam = ball;
        look = lookAround;
        boolean on = ballCam || look;
        if (on && !wasOn) start();
        else if (!on && wasOn) stop();
        if (look) startTilt(); else stopTilt();
    }

    private void start() {
        float[] v = new float[13];
        try { if (!VPlusJNI.GetView(v)) return; } catch (Throwable t) { return; }
        base = v.clone();
        if (Math.round(v[0]) != 1) {
            // the live camera works in the Camera style: start from the engine's default camera
            float[] d = new float[13];
            if (VPlusJNI.GetDefaultCamera(d)) for (int i = 0; i < 13; i++) VPlusJNI.SetView(i, d[i]);
            v = d;
        }
        final float[] start = v;
        running = true;
        thread = new Thread(new Runnable() { public void run() { loop(start); } }, "CamFx");
        thread.start();
    }

    void stop() {
        running = false;
        stopTilt();
        if (thread != null) { try { thread.join(300); } catch (InterruptedException ignored) {} thread = null; }
        if (base != null) {
            for (int i = 0; i < 13; i++) VPlusJNI.SetView(i, base[i]);
            try { VPlusJNI.EndViewEdit(); } catch (Throwable ignored) {}
            base = null;
        }
        ballCam = false;
        look = false;
    }

    private void loop(float[] start) {
        float[] ball = new float[5];
        float lookAt = start[1], viewY = start[8], viewX = start[7];
        while (running) {
            float wantLook = start[1], wantY = start[8], wantX = start[7];
            if (ballCam) {
                int n = 0;
                try { n = VPlusJNI.GetBall(ball); } catch (Throwable ignored) {}
                if (n > 0 && ball[3] > 0) {
                    float frac = ball[1] / ball[3];               // 0 = top of the table, 1 = flippers
                    wantLook = Math.max(5f, Math.min(95f, frac * 100f));
                    // move the camera up the table with the ball (part of the way, so the flippers stay in reach)
                    wantY = start[8] + (1f - frac) * ball[3] * 0.55f;
                    wantX = start[7] + (ball[0] - ball[4] / 2f) * 0.25f;
                }
            }
            if (look) {
                float w = ball[4] > 0 ? ball[4] : 1000f;
                wantX += tiltX * w * 0.5f;
                wantLook += tiltY * 25f;
            }
            // ease towards the target so the camera never jumps
            lookAt += (wantLook - lookAt) * 0.12f;
            viewY += (wantY - viewY) * 0.10f;
            viewX += (wantX - viewX) * 0.12f;
            VPlusJNI.SetView(1, lookAt);
            VPlusJNI.SetView(8, viewY);
            VPlusJNI.SetView(7, viewX);
            try { Thread.sleep(33); } catch (InterruptedException e) { break; }
        }
    }

    // ------------------------------------------------------------------ tilt
    private void startTilt() {
        if (sm != null) return;
        sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (s == null && sm != null) s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s == null) { sm = null; return; }
        rot0 = null;
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
    }

    private void stopTilt() {
        if (sm != null) sm.unregisterListener(this);
        sm = null;
        tiltX = tiltY = 0;
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float[] r = new float[9], o = new float[3];
        SensorManager.getRotationMatrixFromVector(r, e.values);
        SensorManager.getOrientation(r, o);
        if (rot0 == null) { rot0 = o.clone(); return; }
        // roll left / right moves sideways; pitch looks further up or down the table (limited to about ±20°)
        tiltX = clamp((o[2] - rot0[2]) / 0.35f);
        tiltY = clamp((o[1] - rot0[1]) / 0.35f);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) {}

    static float clamp(float v) { return Math.max(-1f, Math.min(1f, v)); }
}
