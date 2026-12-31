package com.dtou.nonroot;

/**
 * hev-socks5-tunnel 原生库的 JNI 桥接。
 * 原生库通过 src/main/cpp/jni_bridge.c 注册到此类的 native 方法。
 */
public final class TProxyBridge {

    private TProxyBridge() {
    }

    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    public static boolean start(String yamlConfig, int tunFd) {
        return nativeStart(yamlConfig, tunFd);
    }

    public static boolean stop() {
        return nativeStop();
    }

    public static boolean isRunning() {
        return nativeIsRunning();
    }

    public static long[] stats() {
        return nativeStats();
    }

    private static native boolean nativeStart(String yaml, int fd);
    private static native boolean nativeStop();
    private static native boolean nativeIsRunning();
    private static native long[] nativeStats();
}
