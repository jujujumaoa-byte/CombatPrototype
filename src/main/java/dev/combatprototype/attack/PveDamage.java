package dev.combatprototype.attack;

/** Shared PvE balance formulas. Inputs are server-side attack snapshots. */
public final class PveDamage {
    public enum Move {
        CHARGED_PUNCH, BLACK_FLASH, PUNCH_WALL, HEAVY_SLASH,
        THRUST, TRIPLE_GRAB, PHASE_SWORD_DANCE, TIMESTOP_SWORD_DANCE,
        SUSANOO_GRAB, SUSANOO_WALL, SUSANOO_FIREBALL, SUSANOO_AMATERASU,
        DIMENSION_CUT, PERFECT_DIMENSION_CUT,
        BODYSLAM_MAIN, SUPER_BODYSLAM_MAIN, BODYSLAM_SPLASH, SUPER_BODYSLAM_SPLASH,
        DOMAIN_WARDEN_MELEE, DOMAIN_WARDEN_SONIC, DOMAIN_OPEN, GARDEN_EXAMPLE, WALLS_AMATERASU
    }
    public record Snapshot(double unarmed, double armor, double sword) {
        public float punch(){return (float)(8+2*unarmed);}
        public float wall(){return (float)(4+unarmed);}
        public float thrust(){return (float)(12+2*fist());}
        public float grab(){return (float)(5+fist());}
        public float lastGrab(){return (float)(9+3*fist());}
        public float grip(){return (float)(6+sword);}
        public float crash(){return (float)(3+.5*sword);}
        public float sword(double factor){return (float)(factor*sword);}
        public float direct(double factor){return (float)(factor*dimensionBase());}
        public float landing(boolean enhanced){return (float)((enhanced?30:24)+6*fist());}
        public float landingDirect(){return (float)(30+8*fist());}
        public float splash(boolean enhanced){return (float)(enhanced?20+6*fist():12+3*fist());}
        public float warden(float base,boolean sonic){return (float)(base+(sonic?1:2)*Math.max(fist()-1,0));}
        public double fist() { return unarmed + 0.1 * Math.min(Math.max(armor, 0), 20); }
        public double dimensionBase() { return 7.5 * Math.min(Math.max(sword, 0), 8) + Math.max(sword - 8, 0); }
    }
    public static Snapshot snapshot(net.minecraft.world.entity.player.Player player) {
        var armor = new net.minecraft.world.entity.ai.attributes.AttributeInstance(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR, ignored -> {});
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) if (slot.getType()==net.minecraft.world.entity.EquipmentSlot.Type.HUMANOID_ARMOR) {
            player.getItemBySlot(slot).forEachModifier(slot,(attr,modifier)->{if(attr.equals(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR)) armor.addOrUpdateTransientModifier(modifier);});
        }
        var attack=net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;
        var current=player.getAttribute(attack);
        var effective=new net.minecraft.world.entity.ai.attributes.AttributeInstance(attack,ignored->{});
        effective.setBaseValue(current.getBaseValue());
        for(var modifier:current.getModifiers()) if(!modifier.id().equals(net.minecraft.world.item.Item.BASE_ATTACK_DAMAGE_ID)) effective.addOrUpdateTransientModifier(modifier);
        var main=player.getMainHandItem();
        var heldIds=new java.util.HashSet<net.minecraft.resources.ResourceLocation>();
        main.forEachModifier(net.minecraft.world.entity.EquipmentSlot.MAINHAND,(type,modifier)->{if(type.equals(attack))heldIds.add(modifier.id());});
        for(var id:heldIds) effective.removeModifier(id);
        double unarmed=effective.getValue();
        main.forEachModifier(net.minecraft.world.entity.EquipmentSlot.MAINHAND,(type,modifier)->{if(type.equals(attack))effective.addOrUpdateTransientModifier(modifier);});
        return new Snapshot(unarmed,armor.getValue(),effective.getValue());
    }
    public static double against(Move move,Snapshot s,double armor,double toughness) {
        return against(move, s, armor, toughness, 1.5);
    }
    public static double against(Move move, Snapshot s, double armor, double toughness, double blackFlashMultiplier) {
        java.util.function.DoubleUnaryOperator physical=raw->raw*(1-Math.min(20,Math.max(armor/5,armor-4*raw/(toughness+8)))/25);
        var p=physical;
        return switch(move){
            case CHARGED_PUNCH -> p.applyAsDouble(s.punch()); case BLACK_FLASH -> p.applyAsDouble(blackFlashMultiplier*s.punch()); case PUNCH_WALL -> p.applyAsDouble(s.wall());
            case HEAVY_SLASH -> p.applyAsDouble(s.sword(2.5)+s.direct(1)); case THRUST -> p.applyAsDouble(s.thrust());
            case TRIPLE_GRAB -> 2*p.applyAsDouble(s.grab())+p.applyAsDouble(s.lastGrab());
            case PHASE_SWORD_DANCE,TIMESTOP_SWORD_DANCE -> p.applyAsDouble(s.sword(move==Move.PHASE_SWORD_DANCE?4:8));
            case SUSANOO_GRAB -> p.applyAsDouble(s.grip()); case SUSANOO_WALL -> p.applyAsDouble(s.crash());
            case SUSANOO_FIREBALL -> p.applyAsDouble(s.grip())+p.applyAsDouble(s.sword(1.5));
            case SUSANOO_AMATERASU,WALLS_AMATERASU -> p.applyAsDouble(s.grip())+p.applyAsDouble(s.sword(4)+s.sword(2))+(move==Move.WALLS_AMATERASU?2*p.applyAsDouble(s.crash()):0);
            case DIMENSION_CUT -> p.applyAsDouble(s.sword(4)+s.direct(1));
            case PERFECT_DIMENSION_CUT -> p.applyAsDouble(s.sword(8))+s.direct(1.5);
            case BODYSLAM_MAIN,SUPER_BODYSLAM_MAIN -> 2*p.applyAsDouble(s.grab())+p.applyAsDouble(s.landing(move==Move.SUPER_BODYSLAM_MAIN))+(move==Move.SUPER_BODYSLAM_MAIN?s.landingDirect():0);
            case BODYSLAM_SPLASH,SUPER_BODYSLAM_SPLASH -> p.applyAsDouble(s.splash(move==Move.SUPER_BODYSLAM_SPLASH));
            case DOMAIN_OPEN -> 0; case DOMAIN_WARDEN_MELEE -> p.applyAsDouble(s.warden(30,false));
            case DOMAIN_WARDEN_SONIC -> s.warden(10,true); case GARDEN_EXAMPLE -> 2*p.applyAsDouble(s.warden(30,false))+s.warden(10,true);
        };
    }
    public static double damage(Move move, Snapshot s) {
        return against(move,s,0,0);
    }
    private PveDamage() {}
}
