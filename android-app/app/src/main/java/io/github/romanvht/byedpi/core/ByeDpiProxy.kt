package io.github.romanvht.byedpi.core

/**
 * Exact JNI binding matching native `libbyedpi.so` compiled from `romanvht/ByeByeDPI`
 * (`app/src/main/cpp/byedpi-jni.c`):
 * - `Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStartProxy(JNIEnv*, jobject, jobjectArray args)`
 * - `Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStopProxy(JNIEnv*, jobject)`
 * Also keeps legacy `jniCreateSocketWithCommandLine` / `jniStartProxy(fd)` declarations for older
 * ByeByeDPI builds so both ABI contracts work seamlessly.
 */
class ByeDpiProxy {
    // Modern romanvht/ByeByeDPI JNI contract (blocking main(argc, argv) inside jniStartProxy)
    external fun jniStartProxy(args: Array<String>): Int
    external fun jniStopProxy(): Int

    // Legacy romanvht/ByeByeDPI / dovecoteescapee JNI contract (two-step fd creation + start)
    external fun jniCreateSocketWithCommandLine(args: Array<String>): Int
    external fun jniStartProxy(fd: Int): Int
    external fun jniStopProxy(fd: Int): Int
    external fun jniForceClose(fd: Int): Int
}
