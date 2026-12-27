// Compile-time declarations only. ABI reference: PICO SpatialML sample, perception/platform-api.
package com.bytedance.pico.openmr.spatial.pack;
import android.os.SharedMemory;
public class SSMRJNIWrapper {
    public static native long createSessionHandle(long form, int x, int y, int w, int h, int d);
    public static native void destroySessionHandle(long session);
    public static native long createTensor(long session, int format, int[] shape);
    public static native void destroyTensor(long tensor);
    public static native void resetTensor(long tensor, SharedMemory data);
    public static native SharedMemory readbackSharedMemory(long tensor);
    public static class PipelineJNIWrapper {
        public static native long create(long session);
        public static native void destroy(long graph);
        public static native long createTensor(long graph, int format, int[] shape, boolean local);
        public static native void resetTensor(long graph, long tensor, SharedMemory data);
        public static native long addOperator(long graph, int op, String config);
        public static native void setOperand(long op, long tensor, String name);
        public static native void setOperand(long op, long tensor, int index);
        public static native void setResult(long op, long tensor, String name);
        public static native void setResult(long op, long tensor, int index);
        public static native long submit(long graph, long after, long condition, long bindings);
    }
}
