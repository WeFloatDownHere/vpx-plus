package org.vpinball.app.jni;

public interface VPinballZipCallback {
    void onProgress(int current, int total, String filename);
}
