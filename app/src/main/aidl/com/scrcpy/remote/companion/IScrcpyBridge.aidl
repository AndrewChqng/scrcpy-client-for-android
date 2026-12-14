package com.scrcpy.remote.companion;

import android.os.ParcelFileDescriptor;

interface IScrcpyBridge {
    boolean stageServerJar(in ParcelFileDescriptor source);
    int startBridge(int port, boolean tlsEnabled, String authSecret, String authPin);
    String getCertFingerprint();
    void stopBridge();
    boolean isRunning();
    int getActiveClients();
    void destroy();
}
