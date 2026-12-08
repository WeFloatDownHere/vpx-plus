package org.vpinball.app.jni;

/** Engine events (see VPinballLib: INIT_COMPLETE 0, EXTRACT_SCRIPT 1, LOADING 2, PLAYER_READY 3, PLAYER_CLOSED 4, PLAYER_FAILED 5, WEB_SERVER 6, COMMAND 7). */
public interface VPinballEventCallback {
    void onEvent(int event, String jsonData);
}
