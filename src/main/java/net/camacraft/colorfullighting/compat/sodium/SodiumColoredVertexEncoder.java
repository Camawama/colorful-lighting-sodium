package net.camacraft.colorfullighting.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import org.lwjgl.system.MemoryUtil;

/**
 * Stride-agnostic {@link ChunkVertexEncoder} wrapper for Sodium 0.6.x / 0.8.x vertex formats
 * whose first 20 bytes follow {@code CompactChunkVertex}'s attribute layout — including stock
 * Sodium's 20-byte {@code CompactChunkVertex} and Veil's 24-byte {@code VeilChunkVertex}
 * (which appends a 4-byte {@code NORMAL_INDEX} attribute at offset +20 and replaces
 * {@code ChunkMeshFormats.COMPACT} via mixin).
 *
 * <p>Delegates base quad encoding untouched (preserving position quantization, texture encoding,
 * AO color multiplication, and any extra trailing attributes), then patches only the colored-light
 * bits for vertices carrying Colorful Lighting's 32-bit packed light ({@code ((rawLight >>> 28) & 0xF) >= 8}):
 * <ul>
 *   <li>{@code +0} ({@code a_Position.x}) bit 31 = 1 (colored flag), bit 30 = {@code b5[4]}</li>
 *   <li>{@code +4} ({@code a_Position.y}) bits 30..31 = {@code b5[3:2]}</li>
 *   <li>{@code +16} ({@code a_LightAndData}) = {@code light16 | (matByte << 16) | (section << 24)}</li>
 * </ul>
 * Matched bit-for-bit by {@code assets/sodium/shaders/include/cl_light.glsl}.
 */
public final class SodiumColoredVertexEncoder implements ChunkVertexEncoder {
    private final ChunkVertexEncoder delegate;
    private final boolean preserveUpperLightData;

    private SodiumColoredVertexEncoder(ChunkVertexEncoder delegate, boolean preserveUpperLightData) {
        this.delegate = delegate;
        this.preserveUpperLightData = preserveUpperLightData;
    }

    public static ChunkVertexEncoder wrap(ChunkVertexEncoder delegate) {
        if (delegate == null || delegate instanceof SodiumColoredVertexEncoder) {
            return delegate;
        }
        return new SodiumColoredVertexEncoder(delegate, false);
    }

    /**
     * Wraps a Sodium 0.6/0.8 vertex encoder while preserving bits 16..31 of {@code a_LightAndData}
     * (offset +16), e.g. Iris's {@code XHFPTerrainVertex} tangent sign bit and section index.
     */
    public static ChunkVertexEncoder wrapPreserveUpper(ChunkVertexEncoder delegate) {
        if (delegate == null || delegate instanceof SodiumColoredVertexEncoder) {
            return delegate;
        }
        return new SodiumColoredVertexEncoder(delegate, true);
    }

    @Override
    public long write(long ptr, int material, Vertex[] vertices, int section) {
        long end = this.delegate.write(ptr, material, vertices, section);
        long stride = (end - ptr) >>> 2;
        if (stride < 20L) {
            return end;
        }

        for (int i = 0; i < 4; i++) {
            int rawLight = vertices[i].light;
            int topNib = (rawLight >>> 28) & 0xF;
            if (topNib >= 8) {
                long vPtr = ptr + i * stride;
                int r5 = Math.min(31, ((rawLight & 0xFF) * 31 + 127) / 255);
                int g5 = Math.min(31, (((rawLight >>> 8) & 0xFF) * 31 + 127) / 255);
                int s4 = (rawLight >>> 16) & 0xF;
                int b5 = Math.min(31, (((rawLight >>> 20) & 0xFF) * 31 + 127) / 255);
                int face3 = (topNib < 14) ? (topNib - 8) + 1 : 0;

                int posHi = (MemoryUtil.memGetInt(vPtr) & 0x3FFFFFFF)
                        | (1 << 31)
                        | (((b5 >>> 4) & 1) << 30);
                int posLo = (MemoryUtil.memGetInt(vPtr + 4L) & 0x3FFFFFFF)
                        | (((b5 >>> 2) & 3) << 30);
                int light16 = (r5 & 31) | ((g5 & 31) << 5) | ((b5 & 3) << 10) | ((s4 & 15) << 12);
                int lightAndData;
                if (this.preserveUpperLightData) {
                    lightAndData = (MemoryUtil.memGetInt(vPtr + 16L) & 0xFFFF0000) | (light16 & 0xFFFF);
                } else {
                    int matByte = (material & 0x0F) | ((face3 & 7) << 4);
                    lightAndData = (light16 & 0xFFFF)
                            | ((matByte & 0xFF) << 16)
                            | ((section & 0xFF) << 24);
                }

                MemoryUtil.memPutInt(vPtr, posHi);
                MemoryUtil.memPutInt(vPtr + 4L, posLo);
                MemoryUtil.memPutInt(vPtr + 16L, lightAndData);
            }
        }

        return end;
    }
}
