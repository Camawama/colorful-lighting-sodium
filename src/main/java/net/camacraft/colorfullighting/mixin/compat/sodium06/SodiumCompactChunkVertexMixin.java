package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.api.util.ColorARGB;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.impl.CompactChunkVertex;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Zero-stride 20-byte vertex encoder for Sodium 0.6.x and 0.8.x.
 * Keeps {@link CompactChunkVertex#STRIDE} at 20 bytes and {@link CompactChunkVertex#VERTEX_FORMAT}
 * completely unchanged (zero memory overhead, full compatibility with mods inspecting Sodium's
 * vertex format).
 *
 * <p>Bit layout for colored vertices ({@code ((vertex.light >>> 28) & 0xF) >= 8}), matched
 * bit-for-bit by {@code assets/sodium/shaders/include/cl_light.glsl}:
 * <ul>
 *   <li>{@code posHi} ({@code a_Position.x}) bit 31 = 1 (colored flag), bit 30 = {@code b5[4]}</li>
 *   <li>{@code posLo} ({@code a_Position.y}) bits 30..31 = {@code b5[3:2]}</li>
 *   <li>{@code light16} ({@code a_LightAndData.xy}) = {@code r5 | (g5 << 5) | (b5[1:0] << 10) | (sky4 << 12)}</li>
 *   <li>{@code material} ({@code a_LightAndData[2]}) bits 4..6 = face normal code (0 = none, 1..6 = Direction 3D value + 1)</li>
 * </ul>
 * Vanilla vertices leave all spare bits 0 and fall through to Sodium's exact stock encoding.
 */
@Pseudo
@Mixin(value = CompactChunkVertex.class, remap = false)
public abstract class SodiumCompactChunkVertexMixin {

    @Shadow
    private static int packPositionHi(int x, int y, int z) {
        throw new AssertionError();
    }

    @Shadow
    private static int packPositionLo(int x, int y, int z) {
        throw new AssertionError();
    }

    @Shadow
    private static int quantizePosition(float position) {
        throw new AssertionError();
    }

    @Shadow
    private static int packTexture(int u, int v) {
        throw new AssertionError();
    }

    @Shadow
    private static int encodeTexture(float center, float x) {
        throw new AssertionError();
    }

    @Shadow
    private static int encodeLight(int light) {
        throw new AssertionError();
    }

    @Shadow
    private static int packLightAndData(int light, int material, int section) {
        throw new AssertionError();
    }

    /**
     * @author Colorful Lighting
     * @reason Pack 5-5-5 RGB + 4-bit sky + 3-bit face normal into Sodium's existing 20-byte CompactChunkVertex
     */
    @Overwrite
    public ChunkVertexEncoder getEncoder() {
        return (ptr, material, vertices, section) -> {
            float texCentroidU = 0.0f;
            float texCentroidV = 0.0f;

            for (ChunkVertexEncoder.Vertex vertex : vertices) {
                texCentroidU += vertex.u;
                texCentroidV += vertex.v;
            }

            texCentroidU *= 0.25f;
            texCentroidV *= 0.25f;

            for (int i = 0; i < 4; i++) {
                ChunkVertexEncoder.Vertex vertex = vertices[i];

                int xQuantized = quantizePosition(vertex.x);
                int yQuantized = quantizePosition(vertex.y);
                int zQuantized = quantizePosition(vertex.z);

                int u = encodeTexture(texCentroidU, vertex.u);
                int v = encodeTexture(texCentroidV, vertex.v);

                int posHi = packPositionHi(xQuantized, yQuantized, zQuantized);
                int posLo = packPositionLo(xQuantized, yQuantized, zQuantized);

                int rawLight = vertex.light;
                int topNib = (rawLight >>> 28) & 0xF;
                int light16;
                int matByte;

                if (topNib >= 8) {
                    int r5 = Math.min(31, ((rawLight & 0xFF) * 31 + 127) / 255);
                    int g5 = Math.min(31, (((rawLight >>> 8) & 0xFF) * 31 + 127) / 255);
                    int s4 = (rawLight >>> 16) & 0xF;
                    int b5 = Math.min(31, (((rawLight >>> 20) & 0xFF) * 31 + 127) / 255);
                    int face3 = (topNib < 14) ? (topNib - 8) + 1 : 0;

                    posHi |= (1 << 31) | (((b5 >>> 4) & 1) << 30);
                    posLo |= (((b5 >>> 2) & 3) << 30);
                    light16 = (r5 & 31) | ((g5 & 31) << 5) | ((b5 & 3) << 10) | ((s4 & 15) << 12);
                    matByte = (material & 0x0F) | ((face3 & 7) << 4);
                } else {
                    light16 = encodeLight(rawLight);
                    matByte = material;
                }

                MemoryUtil.memPutInt(ptr + 0L, posHi);
                MemoryUtil.memPutInt(ptr + 4L, posLo);
                MemoryUtil.memPutInt(ptr + 8L, ColorARGB.mulRGB(vertex.color, vertex.ao));
                MemoryUtil.memPutInt(ptr + 12L, packTexture(u, v));
                MemoryUtil.memPutInt(ptr + 16L, packLightAndData(light16, matByte, section));

                ptr += 20L;
            }

            return ptr;
        };
    }
}
