package com.scrcpy.remote.companion;

import android.os.ParcelFileDescriptor;

interface IScrcpyBridge {
    boolean stageServerJar(in ParcelFileDescriptor source, String destPath);
    int startBridge(String serverJarPath, int port);
    void stopBridge();
    boolean isRunning();
    int getActiveClients();
    void destroy();
}
