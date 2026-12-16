package jp.localvoice.core;

final class Engine {
    static { System.loadLibrary("pico_voice"); }
    static native long load(byte[] modelDir);
    static native int sampleRate(long ptr);
    static native void release(long ptr);
    static native byte[] hear(long ptr, short[] pcm);
    static native void prompt(long ptr, byte[] text);
    static native byte[] next(long ptr);
    interface Sink { boolean push(short[] pcm, int totalSamples); }
    static native void stream(long ptr, byte[] text, Sink sink);
}
