package jp.localvoice.core;

final class Engine {
    static { System.loadLibrary("pico_voice"); }
    static native long load(byte[] modelDir, byte[] llmPath);
    static native int modelVariant(long ptr);
    static native int sampleRate(long ptr);
    static native void release(long ptr);
    static native byte[] hear(long ptr, short[] pcm);
    static native boolean instructOnly(long ptr);
    static native boolean prompt(long ptr, byte[] text, boolean conversational);
    static native byte[] next(long ptr);
    interface Sink { boolean push(short[] pcm, int totalSamples); }
    static native void stream(long ptr, byte[] text, Sink sink);
}
