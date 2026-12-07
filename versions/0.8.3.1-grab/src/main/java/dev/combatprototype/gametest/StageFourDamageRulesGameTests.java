package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.ParryDamageRules;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual registered damage sources and potion damage, not synthetic nearby-hostile scans. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFourDamageRulesGameTests {
    private static Cow target(GameTestHelper helper) {
        Cow cow = new Cow(EntityType.COW, helper.getLevel());
        cow.setNoAi(true); cow.setNoGravity(true);
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        cow.setHealth(100);
        Vec3 at = helper.absoluteVec(new Vec3(2.5, 2, 2.5));
        cow.moveTo(at.x, at.y, at.z);
        helper.getLevel().addFreshEntity(cow);
        return cow;
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void confirmedEnvironmentalAndOngoingDamageTypesAreExcluded(GameTestHelper helper) {
        Cow cow = target(helper);
        var ds = cow.damageSources();
        try {
            for (DamageSource source : List.of(ds.fellOutOfWorld(), ds.cactus(), ds.lava(), ds.onFire(), ds.wither(),
                    ds.starve(), ds.inWall(), ds.cramming())) {
                helper.assertTrue(ParryDamageRules.classify(cow, source) == ParryDamageRules.Kind.EXCLUDED,
                        "Confirmed excluded damage type was eligible: " + source.getMsgId());
            }
            helper.succeed();
        } finally { cow.discard(); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void realPoisonIsExcludedButRealInstantHarmMagicIsDirect(GameTestHelper helper) {
        Cow cow = target(helper);
        List<DamageSource> observed = new ArrayList<>();
        Consumer<LivingDamageEvent.Pre> observer = event -> { if (event.getEntity() == cow) observed.add(event.getSource()); };
        NeoForge.EVENT_BUS.addListener(observer);
        try {
            MobEffects.POISON.value().applyEffectTick(cow, 0);
            cow.invulnerableTime = 0;
            MobEffects.HARM.value().applyInstantenousEffect(null, null, cow, 0, 1.0);
            helper.assertTrue(observed.size() == 2, "Actual potion damage did not reach Pre twice: " + observed.size());
            helper.assertTrue(observed.getFirst().is(NeoForgeMod.POISON_DAMAGE), "NeoForge poison did not use its real dedicated damage type");
            helper.assertTrue(ParryDamageRules.classify(cow, observed.getFirst()) == ParryDamageRules.Kind.EXCLUDED, "Poison could trigger parry");
            helper.assertTrue(observed.getLast().is(DamageTypes.MAGIC), "Source-free instant harm fixture did not use vanilla magic");
            helper.assertTrue(ParryDamageRules.classify(cow, observed.getLast()) == ParryDamageRules.Kind.DIRECT, "Instant harm was confused with poison");
            helper.succeed();
        } finally { NeoForge.EVENT_BUS.unregister(observer); cow.discard(); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void airborneEnemyDamageRemainsDirectAndFallCannotBeIncludedAsDirect(GameTestHelper helper) {
        Cow cow = target(helper), attacker = target(helper);
        var oldIncluded = CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.get();
        try {
            cow.setOnGround(false);
            helper.assertTrue(ParryDamageRules.classify(cow, cow.damageSources().mobAttack(attacker)) == ParryDamageRules.Kind.DIRECT,
                    "Being airborne incorrectly forced enemy damage to dodge");
            CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.set(List.of("minecraft:fall"));
            helper.assertTrue(ParryDamageRules.classify(cow, cow.damageSources().fall()) == ParryDamageRules.Kind.FALL,
                    "Include mapping overrode the fall-only-dodge rule");
            helper.succeed();
        } finally { CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.set(oldIncluded); cow.discard(); attacker.discard(); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void projectileExplosionAndOwnerlessMagicAreEligible(GameTestHelper helper) {
        Cow cow = target(helper);
        try {
            for (var key : List.of(DamageTypes.ARROW, DamageTypes.MOB_PROJECTILE, DamageTypes.EXPLOSION,
                    DamageTypes.PLAYER_EXPLOSION, DamageTypes.MAGIC, DamageTypes.INDIRECT_MAGIC, DamageTypes.SONIC_BOOM)) {
                DamageSource source = new DamageSource(helper.getLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(key));
                helper.assertTrue(ParryDamageRules.classify(cow, source) == ParryDamageRules.Kind.DIRECT,
                        "Direct damage was restricted to owned vanilla melee: " + key.location());
            }
            helper.succeed();
        } finally { cow.discard(); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void explicitIncludeOverridesAdapterButNeverExplicitExclusion(GameTestHelper helper) {
        Cow cow = target(helper);
        var oldIncluded = CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.get();
        var oldExcluded = CombatConfig.PARRY_EXCLUDED_DAMAGE_TYPES.get();
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest_custom_dot");
        ParryDamageRules.registerAdapter(id, (target, source) -> target == cow && source.is(DamageTypes.MAGIC) ? ParryDamageRules.Kind.EXCLUDED : null);
        try {
            helper.assertTrue(ParryDamageRules.classify(cow, cow.damageSources().magic()) == ParryDamageRules.Kind.EXCLUDED, "Context adapter was ignored");
            CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.set(List.of("minecraft:magic"));
            helper.assertTrue(ParryDamageRules.classify(cow, cow.damageSources().magic()) == ParryDamageRules.Kind.DIRECT, "Explicit include could not map an adapter-rejected source");
            List<String> excluded = new ArrayList<>(oldExcluded); excluded.add("minecraft:magic");
            CombatConfig.PARRY_EXCLUDED_DAMAGE_TYPES.set(excluded);
            helper.assertTrue(ParryDamageRules.classify(cow, cow.damageSources().magic()) == ParryDamageRules.Kind.EXCLUDED, "Include overrode server exclusion");
            helper.succeed();
        } finally {
            ParryDamageRules.unregisterAdapter(id);
            CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.set(oldIncluded); CombatConfig.PARRY_EXCLUDED_DAMAGE_TYPES.set(oldExcluded);
            cow.discard();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualDamageTagsRespectExclusionPriority(GameTestHelper helper) {
        Cow cow = target(helper);
        var oldIncluded = CombatConfig.PARRY_INCLUDED_DAMAGE_TAGS.get();
        var oldExcluded = CombatConfig.PARRY_EXCLUDED_DAMAGE_TAGS.get();
        DamageSource arrow = new DamageSource(helper.getLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DamageTypes.ARROW));
        try {
            CombatConfig.PARRY_INCLUDED_DAMAGE_TAGS.set(List.of("minecraft:is_projectile"));
            helper.assertTrue(ParryDamageRules.classify(cow, arrow) == ParryDamageRules.Kind.DIRECT, "Real projectile tag failed include matching");
            CombatConfig.PARRY_EXCLUDED_DAMAGE_TAGS.set(List.of("minecraft:is_projectile"));
            helper.assertTrue(ParryDamageRules.classify(cow, arrow) == ParryDamageRules.Kind.EXCLUDED, "Tag exclusion did not take priority");
            helper.succeed();
        } finally {
            CombatConfig.PARRY_INCLUDED_DAMAGE_TAGS.set(oldIncluded); CombatConfig.PARRY_EXCLUDED_DAMAGE_TAGS.set(oldExcluded); cow.discard();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void incomingCanFireForCooldownRejectedDamageWhilePreDoesNot(GameTestHelper helper) {
        Cow cow = target(helper);
        cow.hurt(cow.damageSources().generic(), 4);
        int[] calls = {0, 0};
        Consumer<LivingIncomingDamageEvent> incoming = event -> { if (event.getEntity() == cow) calls[0]++; };
        Consumer<LivingDamageEvent.Pre> pre = event -> { if (event.getEntity() == cow) calls[1]++; };
        NeoForge.EVENT_BUS.addListener(incoming); NeoForge.EVENT_BUS.addListener(pre);
        try {
            boolean accepted = cow.hurt(cow.damageSources().generic(), 1);
            helper.assertTrue(!accepted && calls[0] == 1 && calls[1] == 0,
                    "Damage event timing differs: accepted=" + accepted + " incoming=" + calls[0] + " pre=" + calls[1]);
            helper.succeed();
        } finally { NeoForge.EVENT_BUS.unregister(incoming); NeoForge.EVENT_BUS.unregister(pre); cow.discard(); }
    }
    private StageFourDamageRulesGameTests() {}
}
