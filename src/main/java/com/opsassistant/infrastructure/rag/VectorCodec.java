package com.opsassistant.infrastructure.rag;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class VectorCodec {
    private VectorCodec() {}

    public static byte[] encode(float[] vector) {
        if (vector == null || vector.length == 0) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buf.putFloat(v);
        }
        return buf.array();
    }

    public static float[] decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length % Float.BYTES != 0) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int len = bytes.length / Float.BYTES;
        float[] vector = new float[len];
        for (int i = 0; i < len; i++) {
            vector[i] = buf.getFloat();
        }
        return vector;
    }
}
