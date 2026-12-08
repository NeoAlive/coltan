package com.neoalive.coltan.client.compat.sbw;

import com.neoalive.coltan.ColtanConfig;
import com.neoalive.coltan.client.compat.fx.ExplosionFx;
import com.neoalive.coltan.client.compat.fx.OculusParticles;
import com.neoalive.coltan.debug.ColtanDebug;
import com.wf.gemrender.effect.Effects;
import com.wf.gemrender.effect.SceneEffects;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;

/**
 * Opt-in: one GemRender effect per SBW explosion instead of its particle burst. GemRender 1.20.1
 * Forge never drives the effect service itself (its events are NeoForge only), so the frame start
 * and the scene overlay are called from here.
 */
final class SbwExplosionEffects {
    /**
     * Scale and lifetime in ticks per SBW size tier. IMPACT's dome is 150 blocks per unit scale, so
     * scale is about 1.2 times the tier's blast radius over 150.
     */
    private static final java.util.Map<String, float[]> IMPACT =
            java.util.Map.of(
                    "MINI", new float[] {0.016f, 40f},
                    "SMALL", new float[] {0.03f, 50f},
                    "MEDIUM", new float[] {0.055f, 60f},
                    "LARGE", new float[] {0.08f, 80f},
                    "HUGE", new float[] {0.15f, 100f},
                    "GIANT", new float[] {0.25f, 120f});

    private static volatile boolean broken;

    /**
     * SceneEffects grades the whole screen and only fades over hundreds of blocks, so it is drawn
     * for nuclear blasts only. Game time until which one may be live.
     */
    private static long sceneUntil = Long.MIN_VALUE;

    private SbwExplosionEffects() {}

    static void init() {
        ExplosionFx.install(SbwExplosionEffects::replace);
        MinecraftForge.EVENT_BUS.addListener(SbwExplosionEffects::onRenderTick);
        MinecraftForge.EVENT_BUS.addListener(
                EventPriority.LOWEST, SbwExplosionEffects::onRenderLevelStage);
    }

    private static boolean enabled() {
        return ColtanConfig.sbwVolumetricExplosions && !broken;
    }

    private static boolean replace(String tier, Level level, Vec3 pos) {
        // Under a pack Colorwheel drops the volume's fragment stage, so the effect is invisible.
        if (!enabled() || OculusParticles.shaderPackInUse()) {
            return false;
        }
        try {
            boolean epic = tier.equals("EPIC");
            float[] fx = epic ? null : IMPACT.get(tier);
            boolean replaced =
                    epic
                            ? Effects.spawn(level, "NUCLEAR", pos.x, pos.y, pos.z, 1.0f, 600f, 0)
                            : Effects.spawn(
                                    level,
                                    "IMPACT",
                                    pos.x,
                                    pos.y,
                                    pos.z,
                                    fx == null ? 0.25f : fx[0],
                                    fx == null ? 120f : fx[1],
                                    Effects.NO_FLASH);
            if (replaced && epic) {
                sceneUntil = level.getGameTime() + 600;
            }
            ColtanDebug.whenChanged(
                    ColtanDebug.Cat.FX,
                    "explosion-" + tier,
                    replaced,
                    "explosion %s -> %s",
                    tier,
                    replaced ? "GemRender effect" : "SBW particles (effects unavailable)");
            return replaced;
        } catch (RuntimeException | LinkageError e) {
            broken = true;
            ColtanDebug.failOnce(
                    "explosion-effects", "GemRender explosion effects disabled: %s", e);
            return false;
        }
    }

    private static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START || broken) {
            return;
        }
        try {
            // Keep ticking after the option is turned off so live effects still expire.
            if (!ColtanConfig.sbwVolumetricExplosions && Effects.activeCount() == 0) {
                return;
            }
            Effects.beginFrame(event.renderTickTime);
        } catch (RuntimeException | LinkageError e) {
            broken = true;
            ColtanDebug.failOnce("explosion-frame", "GemRender effect frame failed: %s", e);
        }
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || broken) {
            return;
        }
        try {
            if (Effects.activeCount() == 0) {
                return;
            }
            Level level = Minecraft.getInstance().level;
            if (level == null || level.getGameTime() > sceneUntil) {
                SceneEffects.clear();
                return;
            }
            SceneEffects.draw(
                    event.getProjectionMatrix(),
                    event.getPoseStack().last().pose(),
                    event.getCamera().getPosition());
        } catch (RuntimeException | LinkageError e) {
            broken = true;
            ColtanDebug.failOnce("explosion-scene", "GemRender scene effects failed: %s", e);
        }
    }
}
