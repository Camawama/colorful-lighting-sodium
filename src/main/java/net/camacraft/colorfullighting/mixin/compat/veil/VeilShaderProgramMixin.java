package net.camacraft.colorfullighting.mixin.compat.veil;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.camacraft.colorfullighting.compat.veil.VeilShaderPatcher;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Uploads {@code colorfullighting_mod_injected_u_NightVibrancy} whenever a patched Veil
 * {@code ShaderProgramImpl} (including {@code DynamicShaderProgramImpl} and {@code Wrapper}
 * {@code ShaderInstance} bridges) is bound.
 *
 * <p>Uniform locations are cached per OpenGL program handle and invalidated on recompile/free,
 * avoiding repeated {@code glGetUniformLocation} queries even when dynamic buffer masks switch.
 */
@Pseudo
@Mixin(targets = "foundry.veil.impl.client.render.shader.program.ShaderProgramImpl", remap = false)
public abstract class VeilShaderProgramMixin {
    @Shadow
    public abstract int getProgram();

    @Unique
    private Int2IntOpenHashMap colorfullighting$nightVibrancyLocs;

    @Unique
    private int colorfullighting$lastProgramId = 0;

    @Unique
    private int colorfullighting$lastNightVibrancyLoc = -2;

    @Inject(
            method = "recompile(ILfoundry/veil/api/client/render/shader/ShaderSourceSet;Lfoundry/veil/api/client/render/shader/compiler/ShaderCompiler;)V",
            at = @At("HEAD")
    )
    private void colorfullighting$invalidateOnRecompile(CallbackInfo ci) {
        colorfullighting$clearUniformCache();
    }

    @Inject(method = "freeInternal()V", at = @At("TAIL"))
    private void colorfullighting$invalidateOnFree(CallbackInfo ci) {
        colorfullighting$clearUniformCache();
    }

    @Inject(method = "bind()V", at = @At("TAIL"))
    private void colorfullighting$uploadNightVibrancy(CallbackInfo ci) {
        int programId = this.getProgram();
        if (programId <= 0) {
            return;
        }
        int loc;
        if (programId == this.colorfullighting$lastProgramId) {
            loc = this.colorfullighting$lastNightVibrancyLoc;
        } else {
            if (this.colorfullighting$nightVibrancyLocs == null) {
                this.colorfullighting$nightVibrancyLocs = new Int2IntOpenHashMap(2);
                this.colorfullighting$nightVibrancyLocs.defaultReturnValue(-2);
            }
            loc = this.colorfullighting$nightVibrancyLocs.get(programId);
            if (loc == -2) {
                loc = GL20C.glGetUniformLocation(programId, VeilShaderPatcher.NIGHT_VIBRANCY_UNIFORM);
                this.colorfullighting$nightVibrancyLocs.put(programId, loc);
            }
            this.colorfullighting$lastProgramId = programId;
            this.colorfullighting$lastNightVibrancyLoc = loc;
        }
        if (loc >= 0) {
            GL20C.glUniform1f(loc, VeilShaderPatcher.computeNightVibrancy());
        }
    }

    @Unique
    private void colorfullighting$clearUniformCache() {
        this.colorfullighting$lastProgramId = 0;
        this.colorfullighting$lastNightVibrancyLoc = -2;
        if (this.colorfullighting$nightVibrancyLocs != null) {
            this.colorfullighting$nightVibrancyLocs.clear();
        }
    }
}
