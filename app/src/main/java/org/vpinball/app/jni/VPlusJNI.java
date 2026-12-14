package org.vpinball.app.jni;

/** VPX Plus additions to the engine (lib/bindings/java/jni/VPlus_JNI.cpp). */
public final class VPlusJNI {
    private VPlusJNI() {}

    /** info: width, height, format (0 luminance 0..255, 1 ARGB), frame id. Returns 1 new frame, 0 unchanged, -1 no DMD. */
    public static native int GetDmdFrame(int[] out, int[] info);
    public static native void SetPaused(boolean paused);

    public static final int VIEW_MODE = 0, VIEW_LOOKAT = 1, VIEW_FOV = 2, VIEW_LAYBACK = 3, VIEW_SCALE_X = 4, VIEW_SCALE_Y = 5,
            VIEW_SCALE_Z = 6, VIEW_X = 7, VIEW_Y = 8, VIEW_Z = 9, VIEW_HOFS = 10, VIEW_VOFS = 11, VIEW_ROTATION = 12;
    public static native void SetView(int field, float value);
    /** Ball cam: the ball nearest the flippers: x, y, z, table bottom, table right. Returns how many balls are in play. */
    public static native int GetBall(float[] out);

    /** Restarts the running ROM (leaves the operator menus at once, settings kept). False if no ROM is running. */
    public static native boolean ResetMachine();

    /** Rumble only on the n-th connected controller (whose turn it is); -1 = all. */
    public static native void SetRumblePad(int index);

    public static native boolean GetView(float[] out13);
    public static native void EndViewEdit();

    // engine -> app requests (menu, new controller, touch hint), delivered to the in-game overlay
    public static native void Install();
    public static void onEngine(String what, String arg) { org.vpinball.app.plus.GameOverlay.onEngine(what, arg); }

    public static native void SetHideTableDmd(boolean hide);
    public static native void SetControllerLayout(boolean triggerFlippers, boolean applyNow);
    public static native String[] Controllers();
    public static native int GetVolume(int which);
    public static native boolean IsLoading();
    public static native int PrepareMachine(String rom, String pinmamePath, int runMs);
    public static native void SetLight(int what, float value);
    public static native boolean GetLight(float[] out);
    public static native byte[] ReadCpu(int address, int size);
    public static native void SetPreferMono(boolean mono);
    public static native void Resync(int surfaceW, int surfaceH);
    public static native boolean GetDefaultCamera(float[] out);
    public static native void SetVolume(int which, int value);
    /** "index|label|buttons" for each input action */
    public static native String[] ListActions();
    public static native void StartCapture();
    public static native int PollCapture();
    public static native void CancelCapture();
    public static native void AssignCapture(int index, boolean add);
    /** mode 0 clears, 1 restores the default */
    public static native void ResetAction(int index, int mode);
    public static native void ResetAllActions();
    /** True while the engine shows its own loading/preparing screen. */
    public static native boolean EngineUiOpen();
    public static native void SetTouchOverlay(boolean show);
    public static native void FlashTouchAreas(int ms);
}
