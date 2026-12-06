package net.camacraft.colorfullighting.compat.oculus;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.camacraft.colorfullighting.compat.dynamiclights.BlacklightField;
import net.camacraft.colorfullighting.compat.dynamiclights.ShaderDynamicLights;
import net.camacraft.colorfullighting.compat.dynamiclights.ShipBlacklight;
import net.camacraft.colorfullighting.compat.vanilla.EntityFluorescence;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBClearTexture;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GLCapabilities;

import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

/**
 * Per-frame coordinator for UV Blacklight Fluorescence inside Iris shaderpacks.
 *
 * <p>Intentionally free of direct Iris class imports so non-Iris code (such as
 * {@link EntityFluorescence}) can safely query {@link #isActive()} even when Iris is absent.
 */
public final class IrisBlacklight {
    private static final int MAX_LIGHTS = ShaderDynamicLights.MAX_LIGHTS;

    private static final class ProgramLocations {
        final int uvShipFromRel;
        final int dynUvBits;
        final int dynPos;
        final int dynColor;
        final int dynDir;
        long uploadedGen = -1L;

        ProgramLocations(int uvShipFromRel, int dynUvBits, int dynPos, int dynColor, int dynDir) {
            this.uvShipFromRel = uvShipFromRel;
            this.dynUvBits = dynUvBits;
            this.dynPos = dynPos;
            this.dynColor = dynColor;
            this.dynDir = dynDir;
        }

        boolean usable() {
            return uvShipFromRel >= 0 || dynUvBits >= 0 || dynPos >= 0 || dynColor >= 0 || dynDir >= 0;
        }
    }

    private static final ProgramLocations NONE = new ProgramLocations(-1, -1, -1, -1, -1);
    private static final Map<Integer, ProgramLocations> LOCATIONS = new ConcurrentHashMap<>();

    // Per-frame UV data (render thread)
    private static volatile boolean active;
    private static volatile float uvStrength;
    private static volatile float uvEntityScale;
    private static volatile int uvField;
    private static final Vector3f uvFieldOrigin = new Vector3f();
    private static volatile int uvShips;
    private static volatile int dynCount;
    private static long uploadGeneration;

    // Reusable arrays & direct buffers for array uniforms (render thread only)
    private static final float[] uvShipMatrices = new float[ShipBlacklight.SLOTS * 16];
    private static final float[] dynPos = new float[MAX_LIGHTS * 4];
    private static final float[] dynColor = new float[MAX_LIGHTS * 4];
    private static final float[] dynDir = new float[MAX_LIGHTS * 4];
    private static final int[] dynUvBits = new int[2];

    private static final FloatBuffer UV_SHIP_BUF = BufferUtils.createFloatBuffer(ShipBlacklight.SLOTS * 16);
    private static final FloatBuffer POS_BUF = BufferUtils.createFloatBuffer(MAX_LIGHTS * 4);
    private static final FloatBuffer COLOR_BUF = BufferUtils.createFloatBuffer(MAX_LIGHTS * 4);
    private static final FloatBuffer DIR_BUF = BufferUtils.createFloatBuffer(MAX_LIGHTS * 4);
    private static final FloatBuffer ZERO_CLEAR_BUF = BufferUtils.createFloatBuffer(4);

    // Current Iris pipeline configuration (set during IrisRenderingPipeline.<init>)
    private static volatile boolean deferredPack;
    private static volatile boolean deferredSideChannelEnabled;
    @Nullable
    private static volatile String deferredMergePassName;
    private static volatile int deferredMergeSlot;
    @Nullable
    private static volatile IntSupplier sideChannelTextureSupplier;
    private static volatile Set<String> passesWithExtraStages = Collections.emptySet();

    // Fallback clear FBO for OpenGL 4.2/4.3 drivers without ARB_clear_texture
    private static int clearFboId;

    static {
        ZERO_CLEAR_BUF.put(0f).put(0f).put(0f).put(0f).flip();
    }

    private IrisBlacklight() {}

    /** Configures pipeline-level deferred UV side-channel state before shaders compile. */
    public static void configurePipeline(
            boolean isDeferredPack,
            boolean sideChannelEnabled,
            @Nullable String mergePassName,
            int mergeSlot,
            @Nullable IntSupplier sideChannelTex,
            @Nullable Set<String> extraStages
    ) {
        LOCATIONS.clear();
        EntityFluorescence.forgetAll();
        deferredPack = isDeferredPack;
        deferredSideChannelEnabled = isDeferredPack && sideChannelEnabled && mergePassName != null && sideChannelTex != null;
        deferredMergePassName = deferredSideChannelEnabled ? mergePassName.toLowerCase(Locale.ROOT) : null;
        deferredMergeSlot = deferredSideChannelEnabled ? Math.max(0, mergeSlot) : 0;
        sideChannelTextureSupplier = deferredSideChannelEnabled ? sideChannelTex : null;
        passesWithExtraStages = extraStages == null || extraStages.isEmpty() ? Collections.emptySet() : Set.copyOf(extraStages);
    }

    /** Clears cached GL program locations and pipeline state when an Iris pipeline is destroyed. */
    public static void onPipelineDestroy() {
        LOCATIONS.clear();
        EntityFluorescence.forgetAll();
        active = false;
        uvStrength = 0f;
        uvEntityScale = 0f;
        uvField = 0;
        uvShips = 0;
        dynCount = 0;
        dynUvBits[0] = 0;
        dynUvBits[1] = 0;
        deferredPack = false;
        deferredSideChannelEnabled = false;
        deferredMergePassName = null;
        deferredMergeSlot = 0;
        sideChannelTextureSupplier = null;
        passesWithExtraStages = Collections.emptySet();
        if (clearFboId > 0) {
            GL30C.glDeleteFramebuffers(clearFboId);
            clearFboId = 0;
        }
    }

    /**
     * Called at HEAD of {@code IrisRenderingPipeline#beginLevelRendering()} (before Iris updates
     * per-frame uniforms): uploads pending 3D UV textures, builds ship UV matrices, gathers dynamic
     * UV lights, and refreshes all per-frame uniform values. Render thread.
     */
    public static void beginFrame() {
        uploadGeneration++;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !ColoredLightEngine.isEnabled() || !ColorfulLightingConfig.blacklight()) {
            resetFrameState();
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        boolean field = BlacklightField.uploadIfReady();
        int ships = ShipBlacklight.uploadAndPrepareForIris(level, cam, uvShipMatrices);
        int dyn = ShaderDynamicLights.prepareUvForIris(dynPos, dynColor, dynDir, dynUvBits);
        ShaderDynamicLights.recordIrisUvField(field || ships > 0);

        boolean any = field || ships > 0 || dyn > 0;
        float strength = any ? ColorfulLightingConfig.blacklightStrength() : 0f;
        if (!any || strength <= 0f) {
            resetFrameState();
            return;
        }
        active = true;
        uvStrength = strength;
        uvEntityScale = ColorfulLightingConfig.blacklightEntities() ? 1.0f : 0.0f;
        uvField = field ? 1 : 0;
        if (field) {
            uvFieldOrigin.set(
                    (float) (BlacklightField.originX() - cam.x),
                    (float) (BlacklightField.originY() - cam.y),
                    (float) (BlacklightField.originZ() - cam.z)
            );
        } else {
            uvFieldOrigin.set(0f, 0f, 0f);
        }
        uvShips = ships;
        dynCount = dyn;
    }

    private static void resetFrameState() {
        active = false;
        uvStrength = 0f;
        uvEntityScale = 0f;
        uvField = 0;
        uvFieldOrigin.set(0f, 0f, 0f);
        uvShips = 0;
        dynCount = 0;
        dynUvBits[0] = 0;
        dynUvBits[1] = 0;
    }

    /**
     * Called at TAIL of {@code IrisRenderingPipeline#beginLevelRendering()} (after Iris has resized
     * {@code customImages} if needed): clears the deferred RGBA16F side-channel texture when UV is active.
     */
    public static void clearSideChannel() {
        if (!deferredSideChannelEnabled || !active) return;
        IntSupplier sup = sideChannelTextureSupplier;
        if (sup == null) return;
        int texId = sup.getAsInt();
        if (texId <= 0) return;

        GLCapabilities caps = GL.getCapabilities();
        if (caps.OpenGL44) {
            GL44C.glClearTexImage(texId, 0, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, (int[]) null);
            return;
        }
        if (caps.GL_ARB_clear_texture) {
            ARBClearTexture.glClearTexImage(texId, 0, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, (int[]) null);
            return;
        }

        // OpenGL 4.2/4.3 fallback when GL_ARB_clear_texture is unavailable
        int prevFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        if (clearFboId <= 0) {
            clearFboId = GL30C.glGenFramebuffers();
        }
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, clearFboId);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, texId, 0);
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, ZERO_CLEAR_BUF);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, prevFbo);
    }

    /**
     * Called at HEAD of {@code IrisRenderingPipeline#beginTranslucents()} (immediately before
     * {@code deferredRenderer.renderAll()}): ensures opaque gbuffers {@code imageStore} writes to
     * {@code cl_uvGlowImg} are visible to texture fetches from {@code cl_uvGlowTex}.
     */
    public static void memoryBarrierForDeferred() {
        if (!deferredSideChannelEnabled || !active) return;
        GL42C.glMemoryBarrier(GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
    }

    /**
     * Uploads array/bitmask UV uniforms to the currently bound GL program (at most once per frame per
     * program). Skipped completely when {@link #isActive()} is false.
     */
    public static void uploadDynamicUniforms(int programId) {
        if (!active || programId <= 0) return;
        ProgramLocations loc = LOCATIONS.get(programId);
        if (loc == null) {
            loc = new ProgramLocations(
                    GL20C.glGetUniformLocation(programId, "cl_uvShipFromRel"),
                    GL20C.glGetUniformLocation(programId, "cl_dynUvBits"),
                    GL20C.glGetUniformLocation(programId, "cl_dynPos"),
                    GL20C.glGetUniformLocation(programId, "cl_dynColor"),
                    GL20C.glGetUniformLocation(programId, "cl_dynDir")
            );
            if (!loc.usable()) loc = NONE;
            LOCATIONS.put(programId, loc);
        }
        if (loc == NONE || loc.uploadedGen == uploadGeneration) return;
        loc.uploadedGen = uploadGeneration;

        if (loc.uvShipFromRel >= 0 && uvShips > 0) {
            UV_SHIP_BUF.clear();
            UV_SHIP_BUF.put(uvShipMatrices, 0, uvShips * 16).flip();
            GL20C.glUniformMatrix4fv(loc.uvShipFromRel, false, UV_SHIP_BUF);
        }
        if (loc.dynUvBits >= 0) {
            GL20C.glUniform2i(loc.dynUvBits, dynCount > 0 ? dynUvBits[0] : 0, dynCount > 0 ? dynUvBits[1] : 0);
        }
        if (dynCount > 0) {
            if (loc.dynPos >= 0) {
                POS_BUF.clear();
                POS_BUF.put(dynPos, 0, dynCount * 4).flip();
                GL20C.glUniform4fv(loc.dynPos, POS_BUF);
            }
            if (loc.dynColor >= 0) {
                COLOR_BUF.clear();
                COLOR_BUF.put(dynColor, 0, dynCount * 4).flip();
                GL20C.glUniform4fv(loc.dynColor, COLOR_BUF);
            }
            if (loc.dynDir >= 0) {
                DIR_BUF.clear();
                DIR_BUF.put(dynDir, 0, dynCount * 4).flip();
                GL20C.glUniform4fv(loc.dynDir, DIR_BUF);
            }
        }
    }

    public static boolean isActive() {
        return active;
    }

    public static float uvStrength() {
        return uvStrength;
    }

    public static float uvEntityScale() {
        return uvEntityScale;
    }

    public static int uvField() {
        return uvField;
    }

    public static Vector3f uvFieldOrigin() {
        return uvFieldOrigin;
    }

    public static float uvFieldSize() {
        return BlacklightField.SIZE;
    }

    public static int uvShips() {
        return uvShips;
    }

    public static int dynCount() {
        return dynCount;
    }

    public static boolean isDeferredPack() {
        return deferredPack;
    }

    public static boolean isDeferredSideChannelEnabled() {
        return deferredSideChannelEnabled;
    }

    public static boolean isDeferredMergePass(@Nullable String passName) {
        if (!deferredSideChannelEnabled || deferredMergePassName == null || passName == null) return false;
        return deferredMergePassName.equals(passName.toLowerCase(Locale.ROOT));
    }

    public static int deferredMergeSlot() {
        return deferredMergeSlot;
    }

    public static boolean hasExtraStages(@Nullable String passName) {
        if (passName == null || passesWithExtraStages.isEmpty()) return false;
        return passesWithExtraStages.contains(passName.toLowerCase(Locale.ROOT));
    }
}
