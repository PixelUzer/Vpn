package io.github.romanvht.byedpi.core

/**
 * Exact JNI binding matching native `libbyedpi.so` compiled from romanvht/ByeByeDPI + hufrea/byedpi.
 * Kept in the exact JNI package so `System.loadLibrary("byedpi")` resolves symbols cleanly.
 */
class ByeDpiProxy {
    external fun jniCreateSocketWithCommandLine(args: Array<String>): Int
    external fun jniStartProxy(fd: Int): Int
    external fun jniStopProxy(fd: Int): Int
    external fun jniForceClose(fd: Int): Int
}
