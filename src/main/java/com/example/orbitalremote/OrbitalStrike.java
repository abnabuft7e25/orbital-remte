package com.example.orbitalremote;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Right click with the remote:
 *  1) a white + yellow light beam stands on the target for 5 seconds
 *  2) the beam disappears, everything nearby dies, and a giant crater is dug
 */
public class OrbitalStrike {
    // ---------------- Settings (change these) ----------------
    public static final double MAX_DISTANCE = 300.0;   // how far you can aim
    public static final int BEAM_TICKS = 100;          // 100 ticks = 5 seconds
    public static final int COOLDOWN_TICKS = 260;      // wait time between strikes
    public static final boolean SPARE_SHOOTER = true;  // false = the strike can kill you too

    public static final int BOWL_RADIUS = 24;          // wide crater radius
    public static final int BOWL_DEPTH = 26;           // wide crater depth
    public static final int SHAFT_RADIUS = 9;          // deep hole radius
    public static final int SHAFT_DEPTH = 55;          // deep hole depth
    public static final int CLEAR_ABOVE = 20;          // blocks removed above the target (trees, roofs)
    public static final int KILL_RADIUS = 28;          // kill area
    public static final int DEBRIS_COUNT = 50;         // flying blocks
    // ----------------------------------------------------------

    private static class Strike {
        ServerWorld world;
        int cx, cy, cz;
        UUID shooter;
        int phase = 0;       // 0 = beam, 1 = crater
        int age = 0;
        int ring = 0;
        List<BlockPos> beamBlocks = new ArrayList<>();
        List<FallingBlockEntity> debris = new ArrayList<>();
    }

    private static final List<Strike> STRIKES = new ArrayList<>();
    private static final Map<UUID, Integer> COOLDOWN_UNTIL = new HashMap<>();

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Strike> it = STRIKES.iterator();
            while (it.hasNext()) {
                if (tickStrike(it.next())) it.remove();
            }
        });

        // never leave beam blocks behind if the world closes during the beam
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (Strike s : STRIKES) removeBeam(s);
            STRIKES.clear();
        });
    }

    public static void tryStart(ServerPlayerEntity player, ServerWorld world) {
        int now = world.getServer().getTicks();
        Integer until = COOLDOWN_UNTIL.get(player.getUuid());
        if (until != null && now < until) {
            player.sendMessage(Text.literal("Recharging..."), true);
            return;
        }

        HitResult hit = player.raycast(MAX_DISTANCE, 1.0f, false);
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            player.sendMessage(Text.literal("Aim at the ground"), true);
            return;
        }

        BlockPos target = blockHit.getBlockPos();
        Strike s = new Strike();
        s.world = world;
        s.cx = target.getX();
        s.cy = target.getY();
        s.cz = target.getZ();
        s.shooter = player.getUuid();
        STRIKES.add(s);
        COOLDOWN_UNTIL.put(player.getUuid(), now + COOLDOWN_TICKS);
    }

    // ---------------------------------------------------------------

    /** returns true when the strike is completely finished */
    private static boolean tickStrike(Strike s) {
        if (s.phase == 0) {
            if (s.age == 0) startBeam(s);
            beamEffects(s);
            s.age++;
            if (s.age >= BEAM_TICKS) {
                removeBeam(s);
                startImpact(s);
                s.phase = 1;
                s.age = 0;
            }
            return false;
        }

        if (s.ring <= BOWL_RADIUS) {
            craterRing(s, s.ring);
            s.ring++;
        }
        s.age++;
        if (s.age == 60) {
            for (FallingBlockEntity fb : s.debris) {
                if (!fb.isRemoved()) fb.discard();
            }
            s.debris.clear();
        }
        return s.ring > BOWL_RADIUS && s.age >= 60;
    }

    // ---------------- phase 1: the beam ----------------

    private static void startBeam(Strike s) {
        ServerWorld w = s.world;
        int top = Math.min(w.getBottomY() + w.getHeight() - 1, s.cy + 320);
        BlockState core = Blocks.SEA_LANTERN.getDefaultState();   // white
        BlockState outer = Blocks.GLOWSTONE.getDefaultState();    // yellow

        for (int y = s.cy + 1; y <= top; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos p = new BlockPos(s.cx + dx, y, s.cz + dz);
                    if (!w.getBlockState(p).isAir()) continue;
                    w.setBlockState(p, (dx == 0 && dz == 0) ? core : outer, Block.NOTIFY_LISTENERS);
                    s.beamBlocks.add(p);
                }
            }
        }
        w.playSound(null, s.cx + 0.5, s.cy + 1, s.cz + 0.5,
                SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.WEATHER, 10.0f, 0.5f);
    }

    private static void beamEffects(Strike s) {
        ServerWorld w = s.world;
        double x = s.cx + 0.5, y = s.cy + 1.0, z = s.cz + 0.5;

        w.spawnParticles(ParticleTypes.END_ROD, x, y + 1, z, 8, 1.5, 1.0, 1.5, 0.05);
        w.spawnParticles(ParticleTypes.FLAME, x, y + 0.5, z, 4, 1.2, 0.3, 1.2, 0.02);

        if (s.age % 20 == 0) {
            w.playSound(null, x, y, z, SoundEvents.BLOCK_BEACON_AMBIENT, SoundCategory.WEATHER, 10.0f, 0.5f);
        }
        if (s.age >= BEAM_TICKS - 20 && s.age % 4 == 0) {
            float pitch = 0.5f + (s.age - (BEAM_TICKS - 20)) * 0.04f;
            w.playSound(null, x, y, z, SoundEvents.BLOCK_BEACON_POWER_SELECT, SoundCategory.WEATHER, 10.0f, pitch);
        }
    }

    private static void removeBeam(Strike s) {
        BlockState air = Blocks.AIR.getDefaultState();
        for (BlockPos p : s.beamBlocks) {
            BlockState st = s.world.getBlockState(p);
            if (st.isOf(Blocks.SEA_LANTERN) || st.isOf(Blocks.GLOWSTONE)) {
                s.world.setBlockState(p, air, Block.NOTIFY_LISTENERS);
            }
        }
        s.beamBlocks.clear();
    }

    // ---------------- phase 2: impact + crater ----------------

    private static void startImpact(Strike s) {
        ServerWorld w = s.world;
        double x = s.cx + 0.5, y = s.cy + 1.0, z = s.cz + 0.5;

        // kill everything alive in the area
        Box box = new Box(x - KILL_RADIUS, y - SHAFT_DEPTH, z - KILL_RADIUS,
                x + KILL_RADIUS, y + 30, z + KILL_RADIUS);
        List<LivingEntity> victims = w.getEntitiesByClass(LivingEntity.class, box,
                e -> e.isAlive() && !(SPARE_SHOOTER && e.getUuid().equals(s.shooter)));
        for (LivingEntity victim : victims) {
            victim.damage(w, w.getDamageSources().outOfWorld(), 1.0E9F);
        }

        // flying debris (real blocks thrown into the air)
        Random rng = w.getRandom();
        for (int i = 0; i < DEBRIS_COUNT; i++) {
            double angle = rng.nextDouble() * Math.PI * 2;
            double dist = 2 + rng.nextDouble() * 16;
            int bx = s.cx + (int) Math.round(Math.cos(angle) * dist);
            int bz = s.cz + (int) Math.round(Math.sin(angle) * dist);
            int by = w.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, bx, bz) - 1;
            BlockPos p = new BlockPos(bx, by, bz);
            BlockState st = w.getBlockState(p);
            if (st.isAir() || st.hasBlockEntity() || st.getHardness(w, p) < 0) continue;

            FallingBlockEntity fb = FallingBlockEntity.spawnFromBlock(w, p, st);
            double len = Math.max(0.1, Math.sqrt((bx - s.cx) * (double) (bx - s.cx) + (bz - s.cz) * (double) (bz - s.cz)));
            fb.setVelocity(((bx - s.cx) / len) * (0.4 + rng.nextDouble() * 0.5),
                    0.9 + rng.nextDouble() * 0.9,
                    ((bz - s.cz) / len) * (0.4 + rng.nextDouble() * 0.5));
            s.debris.add(fb);
        }

        // explosion, lightning, sounds
        w.createExplosion(null, x, y + 1, z, 10.0f, World.ExplosionSourceType.NONE);
        for (int i = 0; i < 3; i++) {
            LightningEntity bolt = EntityType.LIGHTNING_BOLT.create(w, SpawnReason.TRIGGERED);
            if (bolt != null) {
                bolt.refreshPositionAfterTeleport(x, y, z);
                bolt.setCosmetic(true);
                w.spawnEntity(bolt);
            }
        }
        for (int i = 0; i < 8; i++) {
            w.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, x, y + 1 + i * 2, z, 1, 4.0, 1.0, 4.0, 0.0);
        }
        w.spawnParticles(ParticleTypes.FLAME, x, y + 1, z, 300, 6.0, 4.0, 6.0, 0.2);
        w.playSound(null, x, y, z, SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, 14.0f, 0.5f);
        w.playSound(null, x, y, z, SoundEvents.ENTITY_LIGHTNING_BOLT_IMPACT, SoundCategory.WEATHER, 14.0f, 0.6f);
        w.playSound(null, x, y, z, SoundEvents.BLOCK_BEACON_DEACTIVATE, SoundCategory.WEATHER, 8.0f, 0.4f);
    }

    /** Digs all columns whose distance from the center is between k and k+1, so the crater grows like a shockwave. */
    private static void craterRing(Strike s, int k) {
        ServerWorld w = s.world;
        Random rng = w.getRandom();
        BlockState air = Blocks.AIR.getDefaultState();
        BlockState magma = Blocks.MAGMA_BLOCK.getDefaultState();
        int bottomLimit = w.getBottomY() + 1;

        for (int dx = -BOWL_RADIUS; dx <= BOWL_RADIUS; dx++) {
            for (int dz = -BOWL_RADIUS; dz <= BOWL_RADIUS; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if ((int) Math.floor(d) != k) continue;

                int depth = 0;
                if (d <= BOWL_RADIUS) {
                    double f = d / BOWL_RADIUS;
                    depth = (int) Math.round(BOWL_DEPTH * (1.0 - f * f));
                }
                if (d <= SHAFT_RADIUS) depth = Math.max(depth, SHAFT_DEPTH);

                int lowest = Math.max(bottomLimit, s.cy - depth);
                int x = s.cx + dx, z = s.cz + dz;

                for (int by = s.cy + CLEAR_ABOVE; by >= lowest; by--) {
                    BlockPos p = new BlockPos(x, by, z);
                    BlockState st = w.getBlockState(p);
                    if (st.isAir()) continue;
                    if (st.getHardness(w, p) < 0) continue; // bedrock etc.
                    w.setBlockState(p, air, Block.NOTIFY_LISTENERS);
                }

                // glowing magma floor
                int floorY = lowest - 1;
                if (floorY >= bottomLimit && (d <= SHAFT_RADIUS || rng.nextDouble() < 0.15)) {
                    BlockPos fp = new BlockPos(x, floorY, z);
                    BlockState fs = w.getBlockState(fp);
                    if (!fs.isAir() && fs.getHardness(w, fp) >= 0) {
                        w.setBlockState(fp, magma, Block.NOTIFY_LISTENERS);
                    }
                }
            }
        }

        // dust wave
        double ringR = k + 0.5;
        int points = Math.max(8, (int) (ringR * 3));
        for (int i = 0; i < points; i++) {
            double a = i * (Math.PI * 2 / points);
            w.spawnParticles(ParticleTypes.LARGE_SMOKE,
                    s.cx + 0.5 + Math.cos(a) * ringR, s.cy + 1.5, s.cz + 0.5 + Math.sin(a) * ringR,
                    1, 0.3, 0.6, 0.3, 0.02);
        }
        w.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, s.cx + 0.5, s.cy + 2, s.cz + 0.5, 3, 2.0, 1.0, 2.0, 0.05);
        if (k % 4 == 0) {
            w.playSound(null, s.cx + 0.5, s.cy, s.cz + 0.5,
                    SoundEvents.ENTITY_LIGHTNING_BOLT_IMPACT, SoundCategory.WEATHER, 6.0f, 0.5f + k * 0.01f);
        }
    }
}
