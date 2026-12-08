package com.neoalive.coltan.mixin;

import com.atsuishio.superbwarfare.tools.ParticleTool;
import com.neoalive.coltan.client.compat.fx.ExplosionFx;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets a GemRender volumetric effect stand in for SBW's client explosion particles. */
@Mixin(value = ParticleTool.class, remap = false)
public class SbwExplosionParticlesMixin {
    @Inject(method = "spawnExplosionParticlesClient", at = @At("HEAD"), cancellable = true)
    private static void coltan$replaceExplosion(
            ParticleTool.ParticleType type, Level level, Vec3 pos, CallbackInfo ci) {
        if (type != null && ExplosionFx.replace(type.name(), level, pos)) {
            ci.cancel();
        }
    }
}
