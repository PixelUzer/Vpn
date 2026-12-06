package io.github.dovecoteescapee.byedpi.core

/**
 * Fallback JNI binding matching upstream dovecoteescapee/ByeDPIAndroid `libbyedpi.so` symbol names.
 */
class ByeDpiProxy {
    external fun jniCreateSocketWithCommandLine(args: Array<String>): Int
    external fun jniStartProxy(fd: Int): Int
    external fun jniStopProxy(fd: Int): Int
    external fun jniForceClose(fd: Int): Int
}
