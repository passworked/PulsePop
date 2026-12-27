// Only the PICO OS platform supplies this implementation.
package com.bytedance.pico.openmr.spatial.pack.utils;
public class PipelineTensorMap {
    public static native long create();
    public static native void add(long bindings, long local, long global);
    public static native void destroy(long bindings);
}
