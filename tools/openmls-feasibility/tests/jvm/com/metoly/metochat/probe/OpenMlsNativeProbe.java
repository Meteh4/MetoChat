package com.metoly.metochat.probe;

/** Manual Desktop JVM loader probe; this is not an application E2EE implementation. */
public final class OpenMlsNativeProbe {
    static {
        String library = System.getProperty("metochat.probe.jni");
        if (library == null || library.trim().isEmpty()) {
            throw new IllegalStateException("Pass -Dmetochat.probe.jni with the JNI library path");
        }
        System.load(library);
    }

    private OpenMlsNativeProbe() {}

    private static native int abiVersion();
    private static native int roundTrip(byte[] plaintext);

    public static void main(String[] args) {
        byte[] binary = {0x00, 0x41, (byte) 0xff, 0x42, 0x00};
        if (abiVersion() != 1) {
            throw new AssertionError("OpenMLS probe JNI ABI version mismatch");
        }
        if (roundTrip(binary) != 0) {
            throw new AssertionError("OpenMLS probe JNI binary round trip failed");
        }
        if (roundTrip(null) != 1 || roundTrip(new byte[0]) != 1) {
            throw new AssertionError("OpenMLS probe JNI accepted an invalid payload");
        }
        System.out.println("OpenMLS probe Desktop JVM host smoke passed");
    }
}
