package net.camacraft.colorfullighting.compat.distanthorizons;

import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShaderProgram;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3f;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Replacement for DH's terrain shader program that samples the remembered colour volume and tints
 * the block-light part of every LOD fragment. Registered through {@code DhApi.overrides}, so no DH
 * internals are touched; if anything in here fails, {@link #overrideThisFrame()} starts returning
 * false and DH silently falls back to its own shader.
 *
 * <p>Supports DH 3.1.2 and DH 3.2.0. Under 3.2.0 (detected via the shader contract check) the
 * third vertex attribute carries {@code irisData} (face normal + block texture tile id) and DH
 * binds a block texture atlas on texture unit 1; the tile modulation from DH's terrain frag is
 * replicated so textured LODs keep their textures when colored. 3.2.0 also fixed the
 * always-uses-bound-override quirk (it consults {@code overrideThisFrame()}), and its
 * {@code uClipDistance} value is unchanged (nearClipPlane + 16).
 *
 * <p>Mirrors {@code GlDhTerrainShaderProgram_forge} (DH 3.1.2, decompiled 2026-08-05):
 * <ul>
 * <li>Vertex format, stride 16: attr0 = 4 x u16 as integers ({@code uvec4 vPosition}: xyz local to
 *     the buffer + 16-bit meta whose low byte is {@code sky*16+block} light and bits 8-13 a micro
 *     offset), attr1 = 4 x u8 normalized (albedo), attr2 = 4 x u8 (unused).</li>
 * <li>Attribute names bound pre-link: {@code vPosition} to 0, {@code color} to 1.</li>
 * <li>{@code uCombinedMatrix} = dhProjection x dhModelView. DH's {@code storeMatrixInBuffer} writes
 *     column-major ({@code bufferIndex(row,col) = col*4 + row}); {@code putValuesInArray} is
 *     row-major, so the upload uses transpose=true.</li>
 * <li>{@code uModelOffset} per buffer = minCornerBlockPos - exactCameraPosition, via
 *     {@link #setModelOffsetPos}; vertex world pos is camera-relative, so absolute position =
 *     vertexWorldPos + camera.</li>
 * <li>{@code uClipDistance} = nearClipPlane + 16 with dithered fade, DH's default. (The July 2026
 *     attempt guessed renderDistance*16 here, which drew a wrong-sized transparent ring.)</li>
 * <li>DH calls {@code bind()} FIRST (not {@code overrideThisFrame()}), so GL init is lazy in every
 *     entry point. The element buffer DH binds after {@code bind()} lands in our VAO, as intended.</li>
 * </ul>
 *
 * <p>Every DH-facing callback is wrapped: one failure flips {@link #failed} and the override backs
 * off for the rest of the session instead of blanking DH's LODs.
 */
public final class DhTerrainColorShaderProgram implements IDhApiShaderProgram {
    private static final String VERT_PATH = "/assets/colorful_lighting/shaders/dh/colorful_dh_terrain.vert";
    private static final String FRAG_PATH = "/assets/colorful_lighting/shaders/dh/colorful_dh_terrain.frag";
    private static final int VERTEX_STRIDE_16 = 16;
    private static final int VERTEX_STRIDE_24 = 24;
    /** Well clear of unit 0, where DH binds the vanilla lightmap. */
    private static final int NEAR_VOLUME_TEXTURE_UNIT = 4;
    private static final int FAR_VOLUME_TEXTURE_UNIT = 5;
    private static final int ULTRA_VOLUME_TEXTURE_UNIT = 6;

    private boolean initialized;
    private volatile boolean failed;
    private int program;
    private int vao;
    /** DH 3.4+ 24-byte vertex format VAO (includes offsetData @ 16 and uvNormal @ 20). */
    private int offsetVao;
    /** Whether the current frame uses DH 3.4+'s 24-byte offset vertex format. */
    private boolean hasOffsetData;
    /**
     * GL 4.1 {@code glProgramUniform*} writes a uniform on OUR program regardless of which program
     * is bound, so the hot per-buffer paths skip the GL_CURRENT_PROGRAM query + glUseProgram guard
     * entirely (they were ~5% of render-thread time in the 2026-08-06 profile at DH distances).
     */
    private boolean dsaUniforms;
    /**
     * GL 4.3's separate vertex formats (2.14.6): the attributes' layout is set on our vertex array once, and each LOD buffer
     * is one {@code glBindVertexBuffer} instead of an array buffer bind and two or three attribute pointers (0.5% of the
     * render thread in a profile of 2026-11-30). {@code -Dcolorful_lighting.dhAttribBinding=false} for the pointers.
     */
    private boolean attribBinding;
    private static final boolean ATTRIB_BINDING = !"false".equalsIgnoreCase(System.getProperty("colorful_lighting.dhAttribBinding"));

    private int uCombinedMatrix;
    private int uModelOffset;
    private int uWorldYOffset;
    private int uMircoOffset;
    private int uLightMap;
    private int uClipDistance;
    /** A clip past any LOD: every fragment is discarded (dhLodsHiddenInFluids). */
    static final float HIDDEN_CLIP = 1.0e9f;
    /** LOD passes drawn empty because the camera was in a fluid or blind (the pack harness reads it). */
    public static volatile int hiddenPasses;
    private int uClHardClip;
    private int uClWaterClip;
    private int uClVolumeNear;
    private int uClVolumeFar;
    private int uClCameraPos;
    private int uClNearMin;
    private int uClNearInvSize;
    private int uClFarMin;
    private int uClFarInvSize;
    private int uClVolumeUltra;
    private int uClUltraMin;
    private int uClUltraInvSize;
    private int uClDebugMode;
    private int uClHasNormals;
    private int uClHalfTexel;
    private int uClNightVibrancy;
    /** DH 3.2+ textured LODs: DH binds its block atlas on this unit before draw (after fillUniformData on 3.4+). */
    private static final int BLOCK_ATLAS_TEXTURE_UNIT = 1;
    private int uClBlockAtlas;
    private int uClTexturedLods;
    private int uClHasOffsetData;

    private final float[] matrixScratch = new float[16];

    /**
     * Our program and vertex array were bound by this pass's first {@link #bind()} (2.14.6). DH binds its own programs (SSAO,
     * fog, its generic objects) between its passes without calling {@link #unbind()}, but inside one pass's buffer loop
     * nothing else switches them: DH calls {@code bind()}, {@code setModelOffsetPos}, its before-buffer event,
     * {@code bindVertexBuffer} and draws, and a listener that switched the program there would break DH's own program too.
     * So the program is checked at the first {@code bind()} after DH's before-pass event (and after {@link #unbind()},
     * {@link #fillUniformData}) and trusted for the rest of the pass: the GL_CURRENT_PROGRAM query and the vertex array bind
     * per LOD buffer were 0.8% of the render thread in a profile of 2026-11-30 (DH at 128 chunks). Only while DH's
     * before-pass event reaches us ({@link #passEvents}); otherwise, and with {@code -Dcolorful_lighting.dhBindEachBuffer=true},
     * every buffer checks as before.
     */
    private volatile boolean boundThisPass;
    private static volatile boolean passEvents;
    private static final boolean BIND_EACH_BUFFER = Boolean.getBoolean("colorful_lighting.dhBindEachBuffer");

    /** DH's before-pass event (DH 3.3's {@code DhApiBeforeRenderPassEvent}) reaches this program: a pass starts. */
    void passStarted() {
        boundThisPass = false;
    }

    /** Whether DH tells us of each pass (set once the before-pass listener is registered). */
    static void setPassEvents(boolean on) {
        passEvents = on;
    }

    @Override
    public boolean overrideThisFrame() {
        return !failed && DhCompat.isOverrideEnabled() && ColoredLightEngine.isEnabled() && ensureInitialized();
    }

    @Override
    public int getId() {
        ensureInitialized();
        return program;
    }

    /**
     * DH calls {@code bind()} once per LOD buffer, and re-issuing glUseProgram per buffer was
     * ~4% of render-thread time in profiling (a redundant glUseProgram still invalidates the
     * driver's derived state). Also the fallback for uniform updates when GL 4.1's
     * glProgramUniform is unavailable. Skipping is only
     * safe when our program really is current, and that CANNOT be tracked with a flag: DH
     * switches to its own programs (SSAO, fog, clouds) between the opaque and transparent
     * passes without calling {@code unbind()} on the override — a flag-based skip drew the
     * water pass through DH's fog program and made LOD water invisible. GL_CURRENT_PROGRAM is
     * client-side state, so querying it is nanoseconds and immune to whatever DH ran in
     * between.
     */
    private void useProgram() {
        if (boundThisPass && passEvents && !BIND_EACH_BUFFER) return;
        if (GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != program) {
            GL20.glUseProgram(program);
        }
    }

    @Override
    public void bind() {
        if (!ensureInitialized()) return;
        try {
            if (boundThisPass && passEvents && !BIND_EACH_BUFFER) return;
            useProgram();
            GL30.glBindVertexArray(hasOffsetData && offsetVao != 0 ? offsetVao : vao);
            boundThisPass = true;
        } catch (Throwable t) {
            fail("bind", t);
        }
    }

    @Override
    public void unbind() {
        boundThisPass = false;
        try {
            GL30.glBindVertexArray(0);
            GL20.glUseProgram(0);
        } catch (Throwable t) {
            fail("unbind", t);
        }
    }

    @Override
    public void bindVertexBuffer(int vbo) {
        if (!ensureInitialized()) return;
        try {
            boolean useOffset = hasOffsetData && offsetVao != 0;
            int stride = useOffset ? VERTEX_STRIDE_24 : VERTEX_STRIDE_16;
            if (attribBinding) {
                // the layout lives on our vertex array (init); only the buffer changes
                GL43.glBindVertexBuffer(0, vbo, 0, stride);
                return;
            }
            // Pointer state is per-buffer in core GL, so respecify on every buffer like DH's
            // pre-GL43 path does. Our VAO is bound (bind() ran earlier in DH's draw loop).
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL30.glVertexAttribIPointer(0, 4, GL11.GL_UNSIGNED_SHORT, stride, 0);
            GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, stride, 8);
            if (DhCompatImpl.isTexturedLodContract() || useOffset) {
                // DH 3.2+: the third attribute (bytes 12-15, unused padding in 3.1.2) carries
                // irisData — y = face normal index, zw = block texture tile id.
                GL30.glVertexAttribIPointer(2, 4, GL11.GL_UNSIGNED_BYTE, stride, 12);
            }
            if (useOffset) {
                // DH 3.4+: bytes 16-19 carry offsetData (sub-block offset + model flags),
                // bytes 20-23 carry uvNormal (model texture UV + normal).
                GL30.glVertexAttribIPointer(3, 4, GL11.GL_UNSIGNED_BYTE, stride, 16);
                GL30.glVertexAttribIPointer(4, 4, GL11.GL_UNSIGNED_BYTE, stride, 20);
            }
        } catch (Throwable t) {
            fail("bindVertexBuffer", t);
        }
    }

    @Override
    public void setModelOffsetPos(DhApiVec3f modelPos) {
        if (!ensureInitialized()) return;
        try {
            // Hottest override entry point: called once per LOD buffer, right after bind(). Within a pass our program is
            // the bound one (2.14.6), so the plain uniform call does: the program-targeted one looks the program up again
            // each time (1.4% to 2.5% of the render thread in the harness's perf_explore, 2026-11-29).
            if (boundThisPass && passEvents && !BIND_EACH_BUFFER) GL20.glUniform3f(uModelOffset, modelPos.x, modelPos.y, modelPos.z);
            else uniform3f(uModelOffset, modelPos.x, modelPos.y, modelPos.z);
        } catch (Throwable t) {
            fail("setModelOffsetPos", t);
        }
    }

    // Program-targeted uniform setters: with GL 4.1 they need no current program at all; the
    // fallback keeps the pre-4.1 behaviour (callers ran useProgram() before them anyway).
    private void uniform1i(int location, int value) {
        if (dsaUniforms) GL41.glProgramUniform1i(program, location, value);
        else { useProgram(); GL20.glUniform1i(location, value); }
    }

    private void uniform1f(int location, float value) {
        if (dsaUniforms) GL41.glProgramUniform1f(program, location, value);
        else { useProgram(); GL20.glUniform1f(location, value); }
    }

    private void uniform3f(int location, float x, float y, float z) {
        if (dsaUniforms) GL41.glProgramUniform3f(program, location, x, y, z);
        else { useProgram(); GL20.glUniform3f(location, x, y, z); }
    }

    private void uniformMatrix4(int location, boolean transpose, float[] values) {
        if (dsaUniforms) GL41.glProgramUniformMatrix4fv(program, location, transpose, values);
        else { useProgram(); GL20.glUniformMatrix4fv(location, transpose, values); }
    }

    @Override
    public void fillUniformData(DhApiRenderParam param) {
        // a pass's set-up: whatever DH ran since our last bind may hold the program now
        boundThisPass = false;
        if (!ensureInitialized()) return;
        try {
            // Keep the colour volume fresh; internally throttled, usually a no-op.
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            DhColorVolume volume = DhCompat.getOrCreateVolume();
            if (volume == null) return;
            volume.update(DhCompat.getActiveCache(), camera.x, camera.y, camera.z);

            DhApiMat4f combined = new DhApiMat4f(param.dhProjectionMatrix);
            combined.multiply(param.dhModelViewMatrix);
            combined.putValuesInArray(matrixScratch);
            // putValuesInArray is row-major (mRC rows first); DH's own storeMatrixInBuffer writes
            // col*4+row (column-major), so upload with transpose=true to match. Getting this wrong
            // renders the LODs as a camera-glued inverted-rotation sheet (test #2, 2026-08-05).
            uniformMatrix4(uCombinedMatrix, true, matrixScratch);

            uniform1f(uMircoOffset, 0.01f);
            uniform1i(uLightMap, 0);
            uniform1f(uWorldYOffset, param.worldYOffset);
            // DH's own near clip (nearClipPlane + 16, dithered to 1.5x) lets LODs under the vanilla terrain show
            // through non-full blocks from about half the render distance; with dhLodsStartAtVanillaFade they start
            // outright where DH begins fading the vanilla terrain into them, (nearClipPlane + 16) x 1.5
            // (kept a chunk inside the vanilla render distance, or a ring of nothing could open past it)
            boolean atFade = ColorfulLightingConfig.dhLodsStartAtVanillaFade();
            float clip = param.nearClipPlane + 16.0f;
            // dhTranslucentLodsKeepDhFade: translucent LODs (the sea's surface) keep DH's own dithered start from its near
            // clip, or the vanilla sea floor is swapped for the LOD sea outright at the fade start (a sharp ring on deep water)
            float waterClip = atFade && ColorfulLightingConfig.dhTranslucentLodsKeepDhFade() ? clip : 0.0f;
            if (atFade) clip = Math.min(clip * 1.5f, (Minecraft.getInstance().options.getEffectiveRenderDistance() - 1) * 16f);
            // with the camera in a fluid or blind DH paints every LOD in the fog colour, which stood out against a sky
            // drawn without that fog: no LOD at all then (dhLodsHiddenInFluids; DhFogState mirrors DH's own test)
            boolean hide = ColorfulLightingConfig.dhLodsHiddenInFluids() && DhFogState.special();
            if (hide) {
                clip = HIDDEN_CLIP;
                hiddenPasses++;
            }
            uniform1f(uClipDistance, clip);
            if (uClHardClip >= 0) uniform1i(uClHardClip, atFade || hide ? 1 : 0);
            if (uClWaterClip >= 0) uniform1f(uClWaterClip, hide ? 0.0f : waterClip);

            uniform1i(uClVolumeNear, NEAR_VOLUME_TEXTURE_UNIT);
            uniform1i(uClVolumeFar, FAR_VOLUME_TEXTURE_UNIT);
            uniform1i(uClVolumeUltra, ULTRA_VOLUME_TEXTURE_UNIT);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + NEAR_VOLUME_TEXTURE_UNIT);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, volume.nearTextureId());
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + FAR_VOLUME_TEXTURE_UNIT);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, volume.farTextureId());
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + ULTRA_VOLUME_TEXTURE_UNIT);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, volume.ultraTextureId());
            GL13.glActiveTexture(GL13.GL_TEXTURE0);

            uniform3f(uClCameraPos, (float) camera.x, (float) camera.y, (float) camera.z);
            uniform3f(uClNearMin, volume.nearMinX(), volume.nearMinY(), volume.nearMinZ());
            uniform1f(uClNearInvSize, volume.nearInvSizeBlocks());
            uniform3f(uClFarMin, volume.farMinX(), volume.farMinY(), volume.farMinZ());
            uniform1f(uClFarInvSize, volume.farInvSizeBlocks());
            uniform3f(uClUltraMin, volume.ultraMinX(), volume.ultraMinY(), volume.ultraMinZ());
            uniform1f(uClUltraInvSize, volume.ultraInvSizeBlocks());
            uniform1i(uClDebugMode, DhCompat.getDebugMode());
            // The volumes are read half a texel in front of each face (DH 3.2+ sends face normals).
            uniform1i(uClHasNormals, DhCompatImpl.isTexturedLodContract() ? 1 : 0);
            uniform3f(uClHalfTexel, DhColorVolume.NEAR_BLOCKS_PER_TEXEL * 0.5f,
                    DhColorVolume.FAR_BLOCKS_PER_TEXEL * 0.5f, DhColorVolume.ULTRA_BLOCKS_PER_TEXEL * 0.5f);
            uniform1f(uClNightVibrancy, nightVibrancy());

            // DH 3.4+ switches between 24-byte offset vertices (normal GL) and 16-byte vertices
            // (Iris shaderpacks / older DH). Update our active VAO selection and uniform per pass.
            hasOffsetData = DhCompatImpl.isOffsetVertexContract() && detectOffsetVertexFormat(param);
            if (uClHasOffsetData >= 0) uniform1i(uClHasOffsetData, hasOffsetData ? 1 : 0);

            // DH 3.2+ textured LODs: only sample the atlas when DH's config wants it AND DH's
            // block atlas is active (DH 3.2/3.3 bind unit 1 before fillUniformData; DH 3.4 binds
            // GlBlockTextureAtlas right after setGLState/fillUniformData and unbinds in cleanup).
            boolean textured = DhCompatImpl.texturedLodsEnabled();
            if (textured) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + BLOCK_ATLAS_TEXTURE_UNIT);
                boolean boundNow = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) != 0;
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                textured = boundNow || DhCompatImpl.isBlockAtlasReady();
            }
            uniform1i(uClTexturedLods, textured ? 1 : 0);
            uniform1i(uClBlockAtlas, BLOCK_ATLAS_TEXTURE_UNIT);
        } catch (Throwable t) {
            fail("fillUniformData", t);
        }
    }

    private static boolean detectOffsetVertexFormat(DhApiRenderParam param) {
        try {
            if (param != null && param.renderDefinition != null) {
                return param.renderDefinition.getTerrainVertexFormat()
                        == com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET;
            }
        } catch (LinkageError ignored) {
            // Older DH 3.x API without renderDefinition / EDhApiTerrainVertexFormat
        }
        return false;
    }

    /** The level the cached value is for, by identity (no reference kept to a level that was left). */
    private static int vibrancyLevel;
    private static long vibrancyTick = Long.MIN_VALUE;
    private static float vibrancyValue;

    /**
     * The in-world shaders' night vibrancy (SodiumShaderCompat), so LODs wash colours the same way. Worked out once a game
     * tick (2.14.6): the moon's phase goes through the sky mods (VS Genesis, Space Events), 0.1% of the render thread when
     * asked for every pass, and the stars' brightness moves too slowly to show a tick's difference.
     */
    private static float nightVibrancy() {
        var level = Minecraft.getInstance().level;
        if (level == null) return 0.0f;
        long tick = level.getGameTime();
        int id = System.identityHashCode(level);
        if (id == vibrancyLevel && tick == vibrancyTick) return vibrancyValue;
        float night = level.getStarBrightness(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        float vibrancy = night * net.camacraft.colorfullighting.common.Config.getMoonVibrancy(level.getMoonPhase());
        vibrancyValue = Math.max(0.0f, Math.min(1.0f, vibrancy));
        vibrancyLevel = id;
        vibrancyTick = tick;
        return vibrancyValue;
    }

    @Override
    public void free() {
        boundThisPass = false;
        try {
            if (program != 0) GL20.glDeleteProgram(program);
            if (vao != 0) GL30.glDeleteVertexArrays(vao);
            if (offsetVao != 0) GL30.glDeleteVertexArrays(offsetVao);
        } catch (Throwable ignored) {
        }
        program = 0;
        vao = 0;
        offsetVao = 0;
        initialized = false;
    }

    /**
     * Lazy GL setup: DH invokes the callbacks on its render thread with a current context, and which
     * callback comes first differs between DH builds (3.1.2 starts with bind()).
     */
    private boolean ensureInitialized() {
        if (initialized) return !failed;
        if (failed) return false;
        try {
            init();
            initialized = true;
            ColorfulLighting.LOGGER.info("[DH override] shader program initialised (program id {})", program);
            return true;
        } catch (Throwable t) {
            fail("init", t);
            return false;
        }
    }

    private void init() throws IOException {
        dsaUniforms = GL.getCapabilities().OpenGL41;
        if (!dsaUniforms) {
            ColorfulLighting.LOGGER.info("[DH override] GL 4.1 not available, using bound-program uniform updates");
        }
        boolean offsetContract = DhCompatImpl.isOffsetVertexContract();
        String vertSource = readResource(VERT_PATH);
        String fragSource = readResource(FRAG_PATH);
        if (offsetContract) {
            vertSource = patchVertForOffsetData(vertSource);
            fragSource = patchFragForModelUv(fragSource);
        }
        int vert = compileShader(GL20.GL_VERTEX_SHADER, vertSource, VERT_PATH);
        int frag;
        try {
            frag = compileShader(GL20.GL_FRAGMENT_SHADER, fragSource, FRAG_PATH);
        } catch (RuntimeException e) {
            GL20.glDeleteShader(vert);
            throw e;
        }

        program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vert);
        GL20.glAttachShader(program, frag);
        // Same attribute locations DH assigns to its own program; the vertex buffers expect them.
        GL20.glBindAttribLocation(program, 0, "vPosition");
        GL20.glBindAttribLocation(program, 1, "color");
        GL20.glBindAttribLocation(program, 2, "irisData");
        if (offsetContract) {
            GL20.glBindAttribLocation(program, 3, "offsetData");
            GL20.glBindAttribLocation(program, 4, "uvNormal");
        }
        GL20.glLinkProgram(program);
        GL20.glDetachShader(program, vert);
        GL20.glDetachShader(program, frag);
        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(program);
            GL20.glDeleteProgram(program);
            program = 0;
            throw new RuntimeException("program link failed: " + log);
        }

        uCombinedMatrix = GL20.glGetUniformLocation(program, "uCombinedMatrix");
        uModelOffset = GL20.glGetUniformLocation(program, "uModelOffset");
        uWorldYOffset = GL20.glGetUniformLocation(program, "uWorldYOffset");
        uMircoOffset = GL20.glGetUniformLocation(program, "uMircoOffset");
        uLightMap = GL20.glGetUniformLocation(program, "uLightMap");
        uClipDistance = GL20.glGetUniformLocation(program, "uClipDistance");
        uClHardClip = GL20.glGetUniformLocation(program, "uClHardClip");
        uClWaterClip = GL20.glGetUniformLocation(program, "uClWaterClip");
        uClVolumeNear = GL20.glGetUniformLocation(program, "uClVolumeNear");
        uClVolumeFar = GL20.glGetUniformLocation(program, "uClVolumeFar");
        uClCameraPos = GL20.glGetUniformLocation(program, "uClCameraPos");
        uClNearMin = GL20.glGetUniformLocation(program, "uClNearMin");
        uClNearInvSize = GL20.glGetUniformLocation(program, "uClNearInvSize");
        uClFarMin = GL20.glGetUniformLocation(program, "uClFarMin");
        uClFarInvSize = GL20.glGetUniformLocation(program, "uClFarInvSize");
        uClVolumeUltra = GL20.glGetUniformLocation(program, "uClVolumeUltra");
        uClUltraMin = GL20.glGetUniformLocation(program, "uClUltraMin");
        uClUltraInvSize = GL20.glGetUniformLocation(program, "uClUltraInvSize");
        uClDebugMode = GL20.glGetUniformLocation(program, "uClDebugMode");
        uClHasNormals = GL20.glGetUniformLocation(program, "uClHasNormals");
        uClHalfTexel = GL20.glGetUniformLocation(program, "uClHalfTexel");
        uClNightVibrancy = GL20.glGetUniformLocation(program, "uClNightVibrancy");
        uClBlockAtlas = GL20.glGetUniformLocation(program, "uClBlockAtlas");
        uClTexturedLods = GL20.glGetUniformLocation(program, "uClTexturedLods");
        uClHasOffsetData = GL20.glGetUniformLocation(program, "uClHasOffsetData");

        attribBinding = ATTRIB_BINDING && GL.getCapabilities().OpenGL43;
        vao = createTerrainVao(DhCompatImpl.isTexturedLodContract(), false);
        if (offsetContract) {
            offsetVao = createTerrainVao(true, true);
            hasOffsetData = true;
        }
    }

    private int createTerrainVao(boolean withIrisData, boolean withOffsetData) {
        int id = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(id);
        GL20.glEnableVertexAttribArray(0);
        GL20.glEnableVertexAttribArray(1);
        // Under 3.1.2 the third array stays disabled: bytes 12-15 are unused padding, and
        // the shader's tile path is gated off by uClTexturedLods anyway.
        if (withIrisData) {
            GL20.glEnableVertexAttribArray(2);
        }
        if (withOffsetData) {
            GL20.glEnableVertexAttribArray(3);
            GL20.glEnableVertexAttribArray(4);
        }
        if (attribBinding) {
            // the same layout as bindVertexBuffer's pointers, read from binding point 0
            GL43.glVertexAttribIFormat(0, 4, GL11.GL_UNSIGNED_SHORT, 0);
            GL43.glVertexAttribBinding(0, 0);
            GL43.glVertexAttribFormat(1, 4, GL11.GL_UNSIGNED_BYTE, true, 8);
            GL43.glVertexAttribBinding(1, 0);
            if (withIrisData) {
                GL43.glVertexAttribIFormat(2, 4, GL11.GL_UNSIGNED_BYTE, 12);
                GL43.glVertexAttribBinding(2, 0);
            }
            if (withOffsetData) {
                GL43.glVertexAttribIFormat(3, 4, GL11.GL_UNSIGNED_BYTE, 16);
                GL43.glVertexAttribBinding(3, 0);
                GL43.glVertexAttribIFormat(4, 4, GL11.GL_UNSIGNED_BYTE, 20);
                GL43.glVertexAttribBinding(4, 0);
            }
        }
        GL30.glBindVertexArray(0);
        return id;
    }

    /**
     * Adapts our DH 3.1/3.2 terrain vertex shader for DH 3.4+'s optional 24-byte vertex format
     * ({@code POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET}): decodes {@code offsetData} sub-block
     * offsets, signed model coordinates, flat-model pull, and {@code uvNormal} model UVs when
     * {@code uClHasOffsetData != 0}.
     */
    private static String patchVertForOffsetData(String src) {
        String s = src.replace("\r\n", "\n");
        s = s.replace(
                "in uvec4 irisData;",
                "in uvec4 irisData;\nin uvec4 offsetData;\nin uvec4 uvNormal;");
        s = s.replace(
                "flat out uint vTextureTileId;",
                "flat out uint vTextureTileId;\nout vec2 vModelUv;\nflat out uint vUsesModelUv;");
        s = s.replace(
                "uniform float uMircoOffset;",
                "uniform float uMircoOffset;\nuniform int uClHasOffsetData;");
        s = s.replace(
                "    vertexWorldPos = vec3(vPosition.xyz) + uModelOffset;\n"
                        + "    vertexYPos = float(vPosition.y) + uWorldYOffset;",
                "    vec3 position = vec3(vPosition.xyz);\n"
                        + "    vModelUv = vec2(0.0);\n"
                        + "    vUsesModelUv = 0u;\n"
                        + "    if (uClHasOffsetData != 0)\n"
                        + "    {\n"
                        + "        position += vec3(offsetData.xyz) / 256.0;\n"
                        + "        if ((offsetData.w & 1u) != 0u)\n"
                        + "        {\n"
                        + "            position -= vec3(greaterThan(vPosition.xyz, uvec3(32767u))) * 65536.0;\n"
                        + "        }\n"
                        + "        vModelUv = vec2(uvNormal.xy) / 255.0;\n"
                        + "        vUsesModelUv = offsetData.w & 1u;\n"
                        + "    }\n"
                        + "    vertexWorldPos = position + uModelOffset;\n"
                        + "    vertexYPos = position.y + uWorldYOffset;");
        s = s.replace(
                "    vBlockPos = vec3(vPosition.xyz);",
                "    vBlockPos = position;");
        s = s.replace(
                "    gl_Position = uCombinedMatrix * vec4(vertexWorldPos, 1.0);",
                "    if (uClHasOffsetData != 0 && (offsetData.w & 2u) != 0u)\n"
                        + "    {\n"
                        + "        vertexWorldPos *= 1.0 - 0.001;\n"
                        + "    }\n"
                        + "    gl_Position = uCombinedMatrix * vec4(vertexWorldPos, 1.0);");
        return s;
    }

    /**
     * Adapts our DH 3.1/3.2 terrain fragment shader for DH 3.4+'s model texture UVs, alpha-cutout
     * discard on model quads, and continuous mip-mapped atlas sampling ({@code textureGrad}).
     */
    private static String patchFragForModelUv(String src) {
        String s = src.replace("\r\n", "\n");
        s = s.replace(
                "flat in uint vTextureTileId;",
                "flat in uint vTextureTileId;\nin vec2 vModelUv;\nflat in uint vUsesModelUv;");
        s = s.replace(
                "    vec3 pos = fract(vBlockPos);",
                "    vec3 pos = vBlockPos;");
        s = s.replace(
                "    if (uClTexturedLods != 0 && vTextureTileId != 0u)\n"
                        + "    {\n"
                        + "        ivec2 tileOrigin = ivec2(int(vTextureTileId % 256u), int(vTextureTileId / 256u)) * 16;\n"
                        + "        ivec2 texelPos = tileOrigin + ivec2(clamp(blockFaceUv() * 16.0, 0.0, 15.0));\n"
                        + "        vec4 tile = texelFetch(uClBlockAtlas, texelPos, 0);\n"
                        + "        vec3 clampedColor = clamp(fragColor.rgb * (tile.rgb * 2.0), 0.0, 1.0);\n"
                        + "        fragColor.rgb = mix(fragColor.rgb, clampedColor, tile.a);\n"
                        + "    }",
                "    if (uClTexturedLods != 0 && vTextureTileId != 0u)\n"
                        + "    {\n"
                        + "        ivec2 atlasSize = textureSize(uClBlockAtlas, 0);\n"
                        + "        if (atlasSize.x > 0 && atlasSize.y > 0)\n"
                        + "        {\n"
                        + "            vec2 tileOrigin = vec2(float(vTextureTileId % 256u), float(vTextureTileId / 256u)) * 16.0;\n"
                        + "            vec2 faceUv = (vUsesModelUv != 0u) ? min(vModelUv, vec2(0.999)) : blockFaceUv();\n"
                        + "            vec2 tileScale = 16.0 / vec2(atlasSize);\n"
                        + "            vec2 uv = tileOrigin / vec2(atlasSize) + fract(faceUv) * tileScale;\n"
                        + "            vec4 tile = textureGrad(uClBlockAtlas, uv, dFdx(faceUv) * tileScale, dFdy(faceUv) * tileScale);\n"
                        + "            if (vUsesModelUv != 0u\n"
                        + "                && texelFetch(uClBlockAtlas, ivec2(tileOrigin + clamp(fract(faceUv) * 16.0, 0.0, 15.0)), 0).a == 0.0)\n"
                        + "            {\n"
                        + "                discard;\n"
                        + "            }\n"
                        + "            vec3 clampedColor = clamp(fragColor.rgb * (tile.rgb * 2.0), 0.0, 1.0);\n"
                        + "            fragColor.rgb = mix(fragColor.rgb, clampedColor, tile.a);\n"
                        + "        }\n"
                        + "    }");
        return s;
    }

    private static int compileShader(int type, String source, String name) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new RuntimeException(name + " compile failed: " + log);
        }
        return shader;
    }

    private static String readResource(String path) throws IOException {
        try (InputStream in = DhTerrainColorShaderProgram.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("missing classpath resource " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Sticky for the session; a failed program must never be re-bound (bind() would no-op and DH would draw nothing). */
    boolean hasFailed() {
        return failed;
    }

    private void fail(String where, Throwable t) {
        if (!failed) {
            failed = true;
            ColorfulLighting.LOGGER.error(
                    "[DH override] {} failed; disabling colored LOD lighting for this session (DH falls back to its own shader)",
                    where, t);
            // DH 3.1.2 does NOT consult our overrideThisFrame() when picking the frame's program
            // (GlDhMetaRenderer_forge checks the default program's, a DH quirk), so returning false
            // is not enough — a bound-but-broken override would keep glitching LODs forever.
            // Actually unbinding is the only real fallback. (DH 3.2.0 fixed the quirk and does
            // consult the override, but unbinding covers both versions.)
            DhCompat.requestEmergencyUnbind();
        }
    }
}
