package net.camacraft.colorfullighting.mixin.compat.iris;

import com.google.common.collect.ImmutableList;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.ResolvedShaderPack;
import net.camacraft.colorfullighting.compat.oculus.specific.ShaderSpecificPatcher;
import net.irisshaders.iris.shaderpack.ShaderPack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import java.util.Map;

@Mixin(value = ShaderPack.class, remap = false)
public class ShaderPackMixin implements ResolvedShaderPack {
	@org.spongepowered.asm.mixin.Unique
	private String colorfullighting$name = null;
	@org.spongepowered.asm.mixin.Unique
	private Path colorfullighting$root;
	
	@Inject(at = @At("RETURN"), method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V")
	public void postInit(Path root, Map<?, ?> changedConfigs, ImmutableList<?> environmentDefines, boolean isZip, CallbackInfo ci) {
		this.colorfullighting$root = root;
	}
	
	@Override
	public String colorfullighting$getResolvedName() {
		if (colorfullighting$name == null) colorfullighting$name = ShaderSpecificPatcher.resolveShader((ShaderPack) (Object) this);
		return colorfullighting$name;
	}
	
	@Override
	public Path colorfullighting$path() {
		return colorfullighting$root;
	}
}
