package net.camacraft.colorfullighting.event;

import com.mojang.brigadier.CommandDispatcher;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.common.*;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelRendererAccessor;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.flywheel.FlywheelCompat;
import net.camacraft.colorfullighting.compat.oculus.ShaderpackAutoPatcher;
import net.camacraft.colorfullighting.compat.oculus.cmd.PackArgumentType;
import net.camacraft.colorfullighting.compat.oculus.cmd.ShaderPackName;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.camacraft.colorfullighting.compat.distanthorizons.DhCompat;
import net.camacraft.colorfullighting.compat.immersiveportals.ImmersivePortalsCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;

public class ClientEventListener {
    private boolean wasShaderPackInUse = false;
    private String lastShaderPackName = null;

    @SubscribeEvent
    public void onTick(TickEvent.LevelTickEvent event) {
	    if (event.side != LogicalSide.CLIENT) return;
	    // LevelTickEvent fires at START and END; without this gate the whole body ran twice
	    // per tick (a solid ~5% of render-thread time in profiling, mostly the NBT cache scan)
	    if (event.phase != TickEvent.Phase.END) return;

	    if (ColorfulLighting.clientAccessor == null) return;
	    var player = ColorfulLighting.clientAccessor.getPlayer();
	    if (player == null) return;
	    
	    // Snapshot this level's dynamic light sources (SodiumDynamicLights, luminous entities)
	    if (event.level instanceof ClientLevel clientLevel) {
		    DynamicLightsCompat dynamicLights = ((LevelAttachments) clientLevel).colorfullighting$getDynamicLights();
		    if (dynamicLights != null) dynamicLights.clientTick(clientLevel);
	    }
		
	    ChunkPos pos = player.getChunkPos();
	    int renderDistance = ColorfulLighting.clientAccessor.getRenderDistance();
	    ViewArea viewArea = new ViewArea(
			    pos.x - renderDistance,
			    pos.z - renderDistance,
			    pos.x + renderDistance,
			    pos.z + renderDistance
	    );
	    
	    LevelAttachments attachments = (LevelAttachments) event.level;
		ColoredLightEngine engine = attachments.colorfullighting$getEngine();
		// a client-side level without an engine (another mod's virtual level) has nothing more to do here (2.14.15)
		if (engine == null) return;
		engine.updateViewArea(viewArea);

	    // If this level was remote until now (Immersive Portals), hand its coverage over from the
	    // portal cells to the view area just established above. Must stay after updateViewArea.
	    ImmersivePortalsCompat.onCurrentLevelTick(event.level);

	    // Keep a light region alive for every loaded Valkyrien Skies ship (no-op without VS).
	    VsCompat compat = attachments.colorfullighting$getVSCompat();
		if (compat != null) compat.clientTick(event.level);
	    
	    // Re-reads tracked block entities' NBT and relights the ones whose resolved light changed.
	    BlockEntityNbtCache nbtCache = attachments.colorfullighting$getNbtCache();
	    if (nbtCache != null) nbtCache.clientTick();
    }
	
    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) return;

        // Check for Oculus shader state changes
//        if (OculusCompat.isOculusLoaded()) {
//            boolean isShaderPackInUse = OculusCompat.isShaderPackInUse();
//            String packName = isShaderPackInUse ? OculusCompat.getCurrentShaderPackName() : null;
//            if (isShaderPackInUse != wasShaderPackInUse || !java.util.Objects.equals(packName, lastShaderPackName)) {
//                wasShaderPackInUse = isShaderPackInUse;
//                lastShaderPackName = packName;
//                if (isShaderPackInUse) {
//                    // Packs carrying the Colorful Lighting patch marker decode the packed
//                    // lightmap format themselves, so the engine can stay on.
//                    boolean patched = OculusCompat.isShaderPackPatched(packName);
//                    ColoredLightEngine.setEnabled(true);
//                    if (patched) {
//                        ColorfulLighting.LOGGER.info("Oculus shader '{}' is Colorful Lighting patched, keeping colored lighting enabled", packName);
//                    } else {
//                        ColorfulLighting.LOGGER.info("Oculus shader '{}' enabled, disabling colored lighting (no Colorful Lighting patch found)", packName);
//                    }
//                } else {
//                    ColoredLightEngine.setEnabled(true);
//                    ColorfulLighting.LOGGER.info("Oculus shader disabled, enabling colored lighting");
//                }
//                if (Minecraft.getInstance().levelRenderer != null) {
//                    Minecraft.getInstance().levelRenderer.allChanged();
//                }
//            }
//        }

        // Keeps the DH color cache's active-level pointer fresh and autosaves it (no-op without DH)
        DhCompat.clientTick();

        // Mirrors loaded chunks of non-current levels (Immersive Portals remote dimensions) into
        // their engines as light regions; no-op when only the player's own level exists. Runs from
        // the client tick because it must visit every level, and only the current level gets
        // LevelTickEvent; the current level itself is handled in the LevelTickEvent handler above.
        ImmersivePortalsCompat.clientTick(Minecraft.getInstance());

        // where the blacklight blocks' light reaches (2.11.0); nothing while no block is one
        net.camacraft.colorfullighting.compat.dynamiclights.BlacklightField.tick(Minecraft.getInstance().level);
        // the darkness round absorbing blocks, for the dynamic lights (2.13.0); nothing while there is none near
        net.camacraft.colorfullighting.compat.dynamiclights.DarknessField.tick(Minecraft.getInstance().level);
        // which blocks in view emit light, for the bloom; nothing while the bloom is off
        net.camacraft.colorfullighting.bloom.EmitterVolume.tick(Minecraft.getInstance().level, net.camacraft.colorfullighting.bloom.Bloom.active());
        net.camacraft.colorfullighting.bloom.ShipEmitters.tick(Minecraft.getInstance().level, net.camacraft.colorfullighting.bloom.Bloom.active());

        if (ColorfulLighting.clientAccessor == null) return;
        var player = ColorfulLighting.clientAccessor.getPlayer();
        if (player == null) return;

    }

    /**
     * Fired after the chunk is registered with the chunk cache, so block states resolve here — unlike
     * inside LevelChunk#replaceWithPacketData, where the block entities are actually created.
     */
    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (!event.getLevel().isClientSide()) return;
        if (event.getChunk() instanceof LevelChunk chunk) {
	        BlockEntityNbtCache nbtCache = ((LevelAttachments) event.getLevel()).colorfullighting$getNbtCache();
	        if (nbtCache != null) nbtCache.onChunkLoaded(chunk);
            if (chunk.getLevel() instanceof ClientLevel clientLevel) {
                ColoredLightEngine loadedInto = ((LevelAttachments) clientLevel).colorfullighting$getEngine();
                if (loadedInto != null) loadedInto.onChunkLoaded(chunk.getPos().x, chunk.getPos().z);
                ImmersivePortalsCompat.onChunkLoad(clientLevel, chunk.getPos());
            }
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        if (event.getChunk() instanceof LevelChunk chunk && chunk.getLevel() instanceof ClientLevel clientLevel) {
            ImmersivePortalsCompat.onChunkUnload(clientLevel, chunk.getPos());
        }
    }

    @SubscribeEvent
    public void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY || event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES
                || event.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            // the level's own camera rotation: the last stage is handed the projection in its place, and the stages of the
            // chunk layers may come with a ship's pose
            net.camacraft.colorfullighting.bloom.Bloom.view(event.getPoseStack().last().pose(), event.getProjectionMatrix());
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            LevelRenderer levelRenderer = Minecraft.getInstance().levelRenderer;
            if (levelRenderer != null) {
                ColoredLightEngine engine = ColoredLightEngine.of(((LevelRendererAccessor) levelRenderer).colorfullighting$getClientLevel());
                if (engine != null) engine.updateFrustum(levelRenderer.getFrustum());
            }
            // the bloom (2.11.0, off by default): over the finished world, under the hand
            net.camacraft.colorfullighting.bloom.Bloom.render(event.getProjectionMatrix(), event.getCamera());
        }
    }

    @SubscribeEvent
    public void onLevelUnload(LevelEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        if (event.getLevel() instanceof net.minecraft.world.level.Level level) {
            DhCompat.onLevelUnload(level);
            ImmersivePortalsCompat.onLevelUnload(level);
        }
        net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.forgetFrameSources();
        net.camacraft.colorfullighting.compat.dynamiclights.BlacklightField.onLevelUnload();
        net.camacraft.colorfullighting.compat.dynamiclights.DarknessField.onLevelUnload();
        net.camacraft.colorfullighting.bloom.EmitterVolume.onLevelUnload();
        net.camacraft.colorfullighting.bloom.ShipEmitters.onLevelUnload();
	    BlockEntityNbtCache nbtCache = ((LevelAttachments) event.getLevel()).colorfullighting$getNbtCache();
	    if (nbtCache != null) nbtCache.clear();
        BeaconEffectSync.clear();
		// I think this is redundant
        ColoredLightEngine engine = ((LevelAttachments) event.getLevel()).colorfullighting$getEngine();
        if (engine == null) return;
        engine.reset();
		// TODO: attach this to a Cleaner as well for redundancy/safety reasons
	    engine.unload();
    }

    @SubscribeEvent
    public void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(
                Commands.literal("cl")
                        .then(Commands.literal("purge")
                                .then(Commands.literal("chunk")
                                        .executes(context -> {
                                            var player = Minecraft.getInstance().player;
                                            if (player != null && ColoredLightEngine.of(player.level()) != null) {
                                                ColoredLightEngine.of(player.level()).rebuildChunk(player.chunkPosition());
                                                context.getSource().sendSuccess(() -> Component.literal("Reloading colored light in 3x3 chunk radius..."), false);
                                            }
                                            return 1;
                                        })
                                )
                                .then(Commands.literal("all")
                                        .executes(context -> {
                                            ColoredLightEngine.resetAll();
                                            if (Minecraft.getInstance().levelRenderer != null) {
                                                Minecraft.getInstance().levelRenderer.allChanged();
                                            }
                                            context.getSource().sendSuccess(() -> Component.literal("Reloading all colored lights..."), false);
                                            return 1;
                                        })
                                )
                                .executes(context -> {
                                    // Default behavior (same as 'all') for backward compatibility
                                    ColoredLightEngine.resetAll();
                                    if (Minecraft.getInstance().levelRenderer != null) {
                                        Minecraft.getInstance().levelRenderer.allChanged();
                                    }
                                    context.getSource().sendSuccess(() -> Component.literal("Reloading all colored lights..."), false);
                                    return 1;
                                })
                        )
                        .then(Commands.literal("patchshader")
		                        .then(
				                        Commands.argument("shader_pack", new PackArgumentType())
				                        .executes(context -> {
					                        ShaderPackName pck = context.getArgument("shader_pack", ShaderPackName.class);
											
					                        context.getSource().sendSuccess(() -> Component.literal("Patching shaderpacks for Colorful Lighting..."), false);
					                        ShaderpackAutoPatcher.runAsync(pck.getName(), message -> {
						                        var minecraft = Minecraft.getInstance();
						                        minecraft.execute(() -> {
							                        if (minecraft.player != null) {
								                        minecraft.player.displayClientMessage(Component.literal(message), false);
							                        }
						                        });
					                        });
					                        return 1;
				                        })
		                        )
                        )
                        .then(Commands.literal("on")
                                .executes(context -> {
                                    ColoredLightEngine.setEnabled(true);
                                    if (Minecraft.getInstance().levelRenderer != null) {
                                        Minecraft.getInstance().levelRenderer.allChanged();
                                    }
                                    context.getSource().sendSuccess(() -> Component.literal("Colored lighting enabled"), false);
                                    return 1;
                                })
                        )
                        .then(Commands.literal("off")
                                .executes(context -> {
                                    ColoredLightEngine.setEnabled(false);
                                    if (Minecraft.getInstance().levelRenderer != null) {
                                        Minecraft.getInstance().levelRenderer.allChanged();
                                    }
                                    context.getSource().sendSuccess(() -> Component.literal("Colored lighting disabled"), false);
                                    return 1;
                                })
                        )
                        .then(Commands.literal("blacklight")
                                .executes(context -> {
                                    context.getSource().sendSuccess(() -> Component.literal("Blacklight is " + (ColorfulLightingConfig.blacklight() ? "on" : "off")), false);
                                    return 1;
                                })
                                .then(Commands.literal("on").executes(context -> setBlacklight(context.getSource(), true)))
                                .then(Commands.literal("off").executes(context -> setBlacklight(context.getSource(), false)))
                        )
                        .then(Commands.literal("bloom")
                                .executes(context -> {
                                    context.getSource().sendSuccess(() -> Component.literal("Bloom is " + (ColorfulLightingConfig.bloom() ? "on" : "off")), false);
                                    return 1;
                                })
                                .then(Commands.literal("on").executes(context -> setBloom(context.getSource(), true)))
                                .then(Commands.literal("off").executes(context -> setBloom(context.getSource(), false)))
                        )
                        .then(Commands.literal("dh")
                                .executes(context -> {
                                    for (String line : DhCompat.describeStatus().split("\n")) {
                                        context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    }
                                    return 1;
                                })
                                .then(Commands.literal("on")
                                        .executes(context -> setDhLodColor(context.getSource(), ColorfulLightingConfig.DhLodColorMode.ON))
                                )
                                .then(Commands.literal("off")
                                        .executes(context -> setDhLodColor(context.getSource(), ColorfulLightingConfig.DhLodColorMode.OFF))
                                )
                                .then(Commands.literal("auto")
                                        .executes(context -> setDhLodColor(context.getSource(), ColorfulLightingConfig.DhLodColorMode.AUTO))
                                )
                                .then(Commands.literal("debug")
                                        .executes(context -> {
                                            int mode = DhCompat.getDebugMode() == 0 ? 1 : 0;
                                            return setDhDebugMode(context.getSource(), mode);
                                        })
                                        .then(Commands.argument("mode", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 5))
                                                .executes(context -> setDhDebugMode(
                                                        context.getSource(),
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "mode")))
                                        )
                                )
                        )
                        // Diagnostic and power-user commands live under one literal so the
                        // top-level autocomplete stays a short list: on, off, purge, debug.
                        .then(Commands.literal("debug")
                                // Live queue/thread state for the "light stops until /cl purge" bug:
                                // run it WHILE the light is broken, before purging.
                                .then(Commands.literal("queue")
                                        .executes(context -> {
                                            var player = Minecraft.getInstance().player;
                                            if (player != null && ColoredLightEngine.of(player.level()) != null) {
                                                String report = ColoredLightEngine.of(player.level())
                                                        .describeQueues(player.chunkPosition());
                                                ColorfulLighting.LOGGER.info("[CL queue] {}", report);
                                                context.getSource().sendSuccess(() -> Component.literal(report), false);
                                            }
                                            return 1;
                                        })
                                )
                                // Automatic emitter colors of one mod's light sources (liquids included),
                                // the whole list in the log, a summary in chat.
                                .then(Commands.literal("autocolor")
                                        .then(Commands.argument("namespace", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(context -> {
                                                    String ns = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "namespace");
                                                    String report = net.camacraft.colorfullighting.common.AutoEmitterColors.describe(ns);
                                                    ColorfulLighting.LOGGER.info("[CL autocolor] {}", report);
                                                    String first = report.lines().findFirst().orElse(report);
                                                    context.getSource().sendSuccess(() -> Component.literal(first + " (details in the log)"), false);
                                                    return 1;
                                                })
                                        )
                                )
                                .then(Commands.literal("patchshaders")
                                        .executes(context -> {
                                            context.getSource().sendSuccess(() -> Component.literal("Patching shaderpacks for Colorful Lighting..."), false);
                                            ShaderpackAutoPatcher.runAsync(message -> {
                                                var minecraft = Minecraft.getInstance();
                                                minecraft.execute(() -> {
                                                    if (minecraft.player != null) {
                                                        minecraft.player.displayClientMessage(Component.literal(message), false);
                                                    }
                                                });
                                            });
                                            return 1;
                                        })
                                )
                                .then(Commands.literal("flywheel")
                                        .executes(context -> {
                                            context.getSource().sendSuccess(() -> Component.literal(
                                                    FlywheelCompat.describeMode()), false);
                                            boolean forced = ColorfulLightingConfig.flywheelForceTextureMode();
                                            context.getSource().sendSuccess(() -> Component.literal(
                                                    "Configured: " + (forced ? "texture (forced for testing)" : "auto (SSBO when the GPU supports GLSL 430)")
                                                            + " — change with /cl debug flywheel texture|auto"), false);
                                            if (forced
                                                    && FlywheelCompat.isAvailable()
                                                    && !FlywheelCompat.isTextureFallback()) {
                                                context.getSource().sendSuccess(() -> Component.literal(
                                                        "WARNING: texture mode is configured but SSBO mode is active — the setting was read after flywheel initialized. Add -Dcolorfullighting.flywheelForceTextureMode=true to your JVM arguments instead."), false);
                                            }
                                            return 1;
                                        })
                                        .then(Commands.literal("report")
                                                .executes(context -> {
                                                    String report = !FlywheelCompat.isAvailable()
                                                            ? "Flywheel colored light is inactive"
                                                            : FlywheelCompat.debugReportAll();
                                                    ColorfulLighting.LOGGER.info("[CL flywheel] {}", report);
                                                    context.getSource().sendSuccess(() -> Component.literal(report), false);
                                                    return 1;
                                                })
                                        )
                                        .then(Commands.literal("texture")
                                                .executes(context -> setFlywheelTextureMode(context.getSource(), true))
                                        )
                                        .then(Commands.literal("ssbo")
                                                .executes(context -> setFlywheelTextureMode(context.getSource(), false))
                                        )
                                        .then(Commands.literal("auto")
                                                .executes(context -> setFlywheelTextureMode(context.getSource(), false))
                                        )
                                )
                        )
        );
    }

    private static int setDhDebugMode(CommandSourceStack source, int mode) {
        DhCompat.setDebugMode(mode);
        String description = switch (mode) {
            case 1 -> "1: color memory coverage (red = beyond range, blue = nothing remembered, else remembered light)";
            case 2 -> "2: geometry check (world-position stripes; should look like a 16-block 3D checker on the terrain)";
            case 3 -> "3: albedo only";
            case 4 -> "4: vanilla lightmap only";
            case 5 -> "5: light coords (red = block light, green = sky light)";
            default -> "off";
        };
        source.sendSuccess(() -> Component.literal("DH LOD debug view " + description), false);
        return 1;
    }

    /**
     * Enables or disables colored lighting on Distant Horizons LODs, persisting the choice to the
     * config ({@code auto}: on whenever DH is installed, the default). Enabling also relights the
     * current area so the color memory has data to start from.
     */
    /** Bloom on or off (2.11.0): saved; a pass over the finished picture, so nothing is rebuilt. */
    private static int setBloom(CommandSourceStack source, boolean on) {
        ColorfulLightingConfig.BLOOM.set(on);
        ColorfulLightingConfig.save();
        source.sendSuccess(() -> Component.literal(on ? "Bloom on" : "Bloom off"), false);
        return 1;
    }

    /** Blacklight on or off (2.11.0): saved, and the terrain shaders are rebuilt with or without it. */
    private static int setBlacklight(CommandSourceStack source, boolean on) {
        ColorfulLightingConfig.BLACKLIGHT.set(on);
        ColorfulLightingConfig.save();
        if (Minecraft.getInstance().levelRenderer != null) {
            Minecraft.getInstance().levelRenderer.allChanged();
        }
        source.sendSuccess(() -> Component.literal(on ? "Blacklight on" : "Blacklight off"), false);
        return 1;
    }

    private static int setDhLodColor(CommandSourceStack source, ColorfulLightingConfig.DhLodColorMode mode) {
        boolean enable = mode != ColorfulLightingConfig.DhLodColorMode.OFF;
        String message;
        if (enable && !ColoredLightEngine.isEnabled()) {
            // The clientTick reconcile will bind the override once '/cl on' turns the engine on.
            message = "Colored LOD lighting saved; it will turn on together with colored lighting (/cl on)";
        } else {
            message = DhCompat.setOverrideEnabled(enable);
        }
        if (DhCompat.isLoaded()) {
            ColorfulLightingConfig.DH_LOD_COLOR_MODE.set(mode);
            ColorfulLightingConfig.save();
        }
        if (enable && DhCompat.isOverrideEnabled()) {
            // Repropagate the loaded area so its colours get captured into the LOD color memory
            ColoredLightEngine.resetAll();
            if (Minecraft.getInstance().levelRenderer != null) {
                Minecraft.getInstance().levelRenderer.allChanged();
            }
        }
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /**
     * The flywheel colored-light transport can't switch live: GlCompat.MAX_GLSL_VERSION is read
     * once at class init and baked into every compiled flywheel shader as its #version, and the
     * Java side must match the shaders exactly. So the command writes the config and asks for a
     * restart instead.
     */
    private static int setFlywheelTextureMode(CommandSourceStack source, boolean forceTexture) {
        ColorfulLightingConfig.FLYWHEEL_FORCE_TEXTURE_MODE.set(forceTexture);
        ColorfulLightingConfig.save();
        if (forceTexture) {
            source.sendSuccess(() -> Component.literal("Flywheel colored light set to buffer-texture mode (GLSL capped at 410). Restart the game to apply, then use '/flywheel backend instancing' — the indirect backend needs GLSL 460 and cannot run while capped."), false);
        } else {
            source.sendSuccess(() -> Component.literal("Flywheel colored light set to auto (SSBO when the GPU supports GLSL 430). Restart the game to apply."), false);
        }
        return 1;
    }
}
