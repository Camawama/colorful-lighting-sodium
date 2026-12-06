package net.camacraft.colorfullighting.mixin.compat.iris;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.CustomShaderProperties;
import net.irisshaders.iris.shaderpack.properties.ShaderProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.OptionalInt;
import java.util.Properties;
import java.util.function.BiConsumer;

@Mixin(value = ShaderProperties.class, remap = false)
public abstract class ShaderPropertiesMixin implements CustomShaderProperties {
	// 0: incompatible (shader developer has tested, it does not work)
	// 1: attempt patch (default)
	// 2: standardized patch will work (disables pack-specific patches)
	// 3: natively compatible (enables specialized helpers for pack devs)
	// 4: custom compat (disables all runtime helpers; pack handles decoding on its own)
	@Unique
	private OptionalInt colorfullighting$compatStatus = OptionalInt.empty();
	@Unique
	private String colorfullighting$patcherFamily = null;

	@WrapOperation(
			method = "<init>(Ljava/lang/String;Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;Ljava/lang/Iterable;)V",
			at = @At(value = "INVOKE", target = "Ljava/util/Properties;forEach(Ljava/util/function/BiConsumer;)V")
	)
	private void colorfullighting$readDirectives(Properties properties, BiConsumer<Object, Object> action, Operation<Void> original) {
		original.call(properties, action);
		String statusStr = properties.getProperty("colorful_lighting.compat_status");
		if (statusStr != null) {
			try {
				colorfullighting$compatStatus = OptionalInt.of(Integer.parseInt(statusStr.trim()));
			} catch (NumberFormatException ignored) {
			}
		}
		String family = properties.getProperty("colorful_lighting.patcher_family");
		if (family != null && !family.isBlank()) {
			colorfullighting$patcherFamily = family.trim();
		}
	}

	@Override
	public OptionalInt colorfullighting$getCompatStatus() {
		return colorfullighting$compatStatus;
	}

	@Override
	public String colorfullighting$getPatcherFamily() {
		return colorfullighting$patcherFamily;
	}
}
