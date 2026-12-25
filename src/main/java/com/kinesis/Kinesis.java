package com.kinesis;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;

public class Kinesis implements ModInitializer {
    private static final Map<UUID, String[]> CHOSEN = new HashMap<>();
    private static final List<Zone> ZONES = new ArrayList<>();
    private static final Random RANDOM = new Random();

    private static final List<Anim> ANIMS = new ArrayList<>();

    private interface Frame { void draw(int tick); }

    private static class Anim {
        final Frame frame; final int life; int age;
        Anim(int life, Frame frame) { this.life = life; this.frame = frame; }
    }

    private static SimpleParticleType particle(String name) {
        var type = BuiltInRegistries.PARTICLE_TYPE.getValue(Identifier.withDefaultNamespace(element(name)[1]));
        return type instanceof SimpleParticleType s ? s : ParticleTypes.CRIT;
    }

    private static void dot(ServerLevel level, SimpleParticleType type, Vec3 at, int count) {
        level.sendParticles(type, at.x, at.y, at.z, count, 0.05, 0.05, 0.05, 0.01);
    }

    private static void ring(ServerLevel level, SimpleParticleType type, Vec3 center, double radius, double turn) {
        for (int i = 0; i < 32; i++) {
            double a = turn + i * Math.PI / 16;
            dot(level, type, center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius), 1);
        }
    }

    // Draws the moving part of each attack
    private static void animate(ServerLevel level, ServerPlayer p, String el, String move) {
        SimpleParticleType type = particle(el);
        Vec3 look = p.getLookAngle();
        Vec3 eye = p.getEyePosition().add(0, -0.3, 0);
        Vec3 ahead = p.position().add(look.x * 6, 0.2, look.z * 6);
        ANIMS.add(new Anim(10, t -> ring(level, type, p.position().add(0, t * 0.2, 0), 1, t * 0.4)));
        if (move.equals("beam")) {
            Vec3 side = look.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 up = side.cross(look).normalize();
            ANIMS.add(new Anim(10, t -> {
                double end = Math.min(20, (t + 1) * 4);
                for (double d = 1; d <= end; d += 0.35) {
                    Vec3 core = eye.add(look.scale(d));
                    double a = d * 2 + t;
                    dot(level, type, core, 2);
                    dot(level, type, core.add(side.scale(Math.cos(a) * 0.5)).add(up.scale(Math.sin(a) * 0.5)), 1);
                }
            }));
        } else if (move.equals("blast")) {
            Vec3 path = ahead.subtract(eye);
            ANIMS.add(new Anim(16, t -> {
                if (t < 6) dot(level, type, eye.add(path.scale((t + 1) / 6.0)), 25);
                else ring(level, type, ahead, (t - 5) * 0.5, 0);
            }));
        } else if (move.equals("dash")) {
            ANIMS.add(new Anim(12, t -> dot(level, type, p.position().add(0, 1, 0), 20)));
        }
    }

    private static class Zone {
        ServerLevel level; ServerPlayer owner; Vec3 pos; String element; boolean follow; double radius; int ticks;
        Zone(ServerPlayer o, ServerLevel l, Vec3 p, String e, boolean f, double r, int t) {
            owner = o; level = l; pos = p; element = e; follow = f; radius = r; ticks = t;
        }
    }

    private static class Gauntlet extends Item {
        Gauntlet(Properties p) { super(p); }
        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            if (level instanceof ServerLevel server && player instanceof ServerPlayer sp) {
                cast(server, sp);
                sp.getCooldowns().addCooldown(sp.getItemInHand(hand), 20);
            }
            return InteractionResult.SUCCESS;
        }
    }

    @Override
    public void onInitialize() {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("kinesis", "gauntlet"));
        Registry.register(BuiltInRegistries.ITEM, key, new Gauntlet(new Item.Properties().setId(key).stacksTo(1)));

        CommandRegistrationCallback.EVENT.register((d, access, env) -> d.register(Commands.literal("kinesis")
            .then(Commands.argument("element", StringArgumentType.word())
                .then(Commands.argument("move", StringArgumentType.word()).executes(c -> {
                    String element = StringArgumentType.getString(c, "element");
                    String move = StringArgumentType.getString(c, "move");
                    boolean known = element.equals("omni") || Arrays.stream(Powers.ELEMENTS).anyMatch(x -> x[0].equals(element));
                    if (!known || !Arrays.asList(Powers.MOVES).contains(move)) {
                        c.getSource().sendFailure(Component.literal("Unknown power"));
                        return 0;
                    }
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    CHOSEN.put(p.getUUID(), new String[]{element, move});
                    p.sendSystemMessage(Component.literal("Ready: " + element + " " + move));
                    return 1;
                })))));

        ServerTickEvents.END_SERVER_TICK.register(server -> ANIMS.removeIf(a -> {
            a.frame.draw(a.age);
            return ++a.age >= a.life;
        }));

        ServerTickEvents.END_SERVER_TICK.register(server -> ZONES.removeIf(z -> {
            if (z.follow) z.pos = z.owner.position();
            if (z.ticks % 2 == 0) {
                SimpleParticleType type = particle(z.element);
                for (int h = 0; h < 3; h++)
                    ring(z.level, type, z.pos.add(0, 0.2 + h * 0.8, 0), z.radius, (h % 2 == 0 ? 1 : -1) * z.ticks * 0.15);
                for (int i = 0; i < 6; i++)
                    dot(z.level, type, z.pos.add((RANDOM.nextDouble() - 0.5) * z.radius * 2, RANDOM.nextDouble() * 4,
                        (RANDOM.nextDouble() - 0.5) * z.radius * 2), 1);
            }
            if (z.ticks % 10 == 0) hit(z.level, z.owner, z.pos, z.radius, z.element, 2, z.follow);
            return --z.ticks <= 0;
        }));
    }

    private static String[] element(String name) {
        for (String[] e : Powers.ELEMENTS) if (e[0].equals(name)) return e;
        return Powers.ELEMENTS[RANDOM.nextInt(Powers.ELEMENTS.length)]; // omni
    }

    private static void hit(ServerLevel level, ServerPlayer owner, Vec3 pos, double radius, String name, float damage, boolean repel) {
        String[] el = element(name);
        var type = BuiltInRegistries.PARTICLE_TYPE.getValue(Identifier.withDefaultNamespace(el[1]));
        SimpleParticleType particle = type instanceof SimpleParticleType s ? s : ParticleTypes.CRIT;
        level.sendParticles(particle, pos.x, pos.y + 1, pos.z, 30, radius / 2, 0.6, radius / 2, 0.02);
        AABB box = new AABB(pos, pos).inflate(radius);
        for (LivingEntity t : level.getEntitiesOfClass(LivingEntity.class, box, t -> t != owner && !(t instanceof Player))) {
            if (t.getType() == owner.getType()) continue;
            t.hurtServer(level, level.damageSources().magic(), damage);
            switch (el[2]) {
                case "burn" -> t.igniteForSeconds(4);
                case "slow" -> t.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 80, 3));
                case "poison" -> t.addEffect(new MobEffectInstance(MobEffects.POISON, 100, 1));
                case "wither" -> t.addEffect(new MobEffectInstance(MobEffects.WITHER, 100, 1));
                case "weak" -> t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 1));
                case "blind" -> t.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 100, 0));
                case "glow" -> t.addEffect(new MobEffectInstance(MobEffects.GLOWING, 100, 0));
                case "lift" -> t.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 40, 2));
                case "zap" -> t.hurtServer(level, level.damageSources().lightningBolt(), damage + 2);
                default -> { }
            }
            if (repel || el[2].equals("push")) {
                Vec3 away = t.position().subtract(owner.position()).normalize();
                t.setDeltaMovement(away.x, 0.4, away.z);
            }
        }
    }

    private static void cast(ServerLevel level, ServerPlayer p) {
        String[] c = CHOSEN.getOrDefault(p.getUUID(), new String[]{"fire", "blast"});
        String el = c[0];
        Vec3 look = p.getLookAngle();
        Vec3 ahead = p.position().add(look.x * 6, 0, look.z * 6);
        animate(level, p, el, c[1]);
        switch (c[1]) {
            case "blast" -> hit(level, p, ahead, 4, el, 8, true);
            case "beam" -> { for (int i = 2; i <= 20; i += 2) hit(level, p, p.position().add(look.scale(i)), 1.2, el, 6, false); }
            case "wall" -> {
                for (int i = -3; i <= 3; i += 2)
                    ZONES.add(new Zone(p, level, p.position().add(look.x * 4 - look.z * i, 0, look.z * 4 + look.x * i), el, false, 1.2, 100));
            }
            case "shield" -> ZONES.add(new Zone(p, level, p.position(), el, true, 3, 120));
            case "storm" -> ZONES.add(new Zone(p, level, ahead, el, false, 7, 100));
            case "trap" -> ZONES.add(new Zone(p, level, p.position(), el, false, 2, 400));
            case "dash" -> {
                p.setDeltaMovement(look.x * 2, 0.5, look.z * 2);
                p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
                hit(level, p, p.position(), 3, el, 4, true);
            }
            case "summon" -> {
                Entity golem = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("iron_golem"))
                    .spawn(level, p.blockPosition().relative(p.getDirection(), 3), EntitySpawnReason.COMMAND);
                if (golem != null) golem.setCustomName(Component.literal(el + " guardian"));
            }
        }
    }
}
