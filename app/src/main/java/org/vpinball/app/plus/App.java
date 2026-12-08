package org.vpinball.app.plus;

import android.app.Application;

import org.libsdl.app.SDL;

/** Loads the engine's libraries once for the whole app. */
public final class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        String[] libs = {"SDL3", "SDL3_image", "SDL3_ttf", "freeimage", "pinmame", "altsound", "winevbs", "dmdutil", "dof",
                "pupdmd", "vni", "avcodec", "avformat", "avutil", "swresample", "swscale", "vpinball"};
        for (String l : libs) {
            try { System.loadLibrary(l); } catch (Throwable t) { android.util.Log.w("VpxPlus", "lib " + l, t); }
        }
        SDL.setupJNI();
        SDL.initialize();
    }
}
