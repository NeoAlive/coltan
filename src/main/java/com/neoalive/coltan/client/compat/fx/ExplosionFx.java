package com.neoalive.coltan.client.compat.fx;

import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Entry point the SBW explosion particle mixin calls. References no soft dependency: the GemRender
 * side installs the hook from the reflective boot.
 */
public final class ExplosionFx {
    /** True when the explosion was drawn and SBW's particles must be skipped. Main thread. */
    public interface Hook {
        boolean replace(String tier, Level level, Vec3 pos);
    }

    private static volatile Hook hook;

    private ExplosionFx() {}

    public static void install(Hook installed) {
        hook = installed;
    }

    public static boolean replace(String tier, Level level, Vec3 pos) {
        Hook current = hook;
        return current != null && current.replace(tier, level, pos);
    }
}
