package dev.combatprototype.gametest;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.crossbow.CrossbowLockEvent;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.NetworkValidationPlanPayload;
import dev.combatprototype.network.NetworkValidationReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Opt-in local dedicated-server acceptance. All skill inputs originate in two real game clients. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class RealtimeNetworkValidation {
    private static final Gson JSON=new Gson();
    private static final List<JsonObject> RESULTS=new ArrayList<>();
    private static Trial active;
    private static boolean prepared,stopping;
    private static long tickStarted,stopAt;
    private static int latestRequest;
    private static volatile double cpuSink;
    public static boolean enabled(){return Boolean.getBoolean("combatprototype.networkValidation");}
    public static Path root(){
        if(!enabled())return null;
        String configured=System.getProperty("combatprototype.networkRoot","");
        if(configured.isBlank())return null;
        Path path=Path.of(configured).toAbsolutePath().normalize();
        return path.getFileName().toString().equals("run-network")?path:null;
    }
    private static boolean allowed(MinecraftServer server){
        Path root=root();return root!=null&&server.isDedicatedServer()
            &&server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(root.resolve("server/CombatPrototype-Network-Validation"));
    }
    private static final class Trial {
        final long run,started,wallStarted=System.nanoTime();final int id;final String scenario,profile;
        final ServerPlayer a,b;final Map<UUID,NetworkValidationReplyPayload> replies=new HashMap<>();
        int stage,starts,releases,arrowCount,hitTick=-1,parryAge=-1;long pressed=-1,mapped=-1,launched,damageAt=-1;
        float historicalAfter=100;
        double damage=10,totalMs;int samples;boolean blackFlash,followup,wallStunObserved;String outcome="";
        Trial(int id,String scenario,String profile,ServerPlayer a,ServerPlayer b,long now){this.id=id;run=System.nanoTime()&Long.MAX_VALUE;this.scenario=scenario;this.profile=profile;this.a=a;this.b=b;started=now;}
    }
    private static ServerPlayer player(MinecraftServer server,String name){return server.getPlayerList().getPlayerByName(name);}
    private static boolean ready(MinecraftServer server){
        var a=player(server,"CombatNetA");var b=player(server,"CombatNetB");
        return a!=null&&b!=null&&a.isAlive()&&b.isAlive()&&ParryClockSync.ready(a)&&ParryClockSync.ready(b);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void before(ServerTickEvent.Pre event){
        if(!allowed(event.getServer()))return;
        tickStarted=System.nanoTime();
        if(active!=null&&active.profile.equals("cpu80")){
            // Genuine bounded CPU work on this test server thread, at unchanged requested 20 TPS.
            long until=tickStarted+80_000_000L;double value=cpuSink;
            while(System.nanoTime()<until){for(int i=1;i<=64;i++)value=Math.sqrt(Math.abs(value)+i);cpuSink=value;}
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void tick(ServerTickEvent.Post event){
        var server=event.getServer();if(!allowed(server))return;
        long now=server.overworld().getGameTime();
        if(stopping){if(now>=stopAt){server.tickRateManager().setTickRate(20);server.saveEverything(true,true,true);LogUtils.getLogger().info("[NetworkValidation] saved_shutdown restoredTPS=20");server.halt(false);}return;}
        if(!prepared&&ready(server)){
            prepared=true;
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"gamerule doMobSpawning false");
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"gamerule doDaylightCycle false");
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"gamerule naturalRegeneration false");
            for(int x=-4;x<=4;x++)for(int z=-4;z<=72;z++){
                server.overworld().setBlockAndUpdate(new BlockPos(x,63,z),Blocks.STONE.defaultBlockState());
                for(int y=64;y<=70;y++)server.overworld().setBlockAndUpdate(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState());
            }
        }
        if(active==null){
            JsonObject control=readControl();
            if(control!=null&&control.has("stop")&&control.get("stop").getAsBoolean()){stop(server,now);return;}
            if(ready(server)&&control!=null&&control.has("id")&&control.get("id").getAsInt()>latestRequest){
                int id=control.get("id").getAsInt();String scenario=control.get("scenario").getAsString(),profile=control.get("profile").getAsString();
                if(!List.of("PUNCH","SLASH","CROSSBOW64","PARRY","LATE_PARRY","LATE_MOVE","LATE_ADD","LATE_JUMP","LATE_FOREIGN","LATE_REPLACEMENT","LATE_LATER_HIT","LATE_WALL","TIME_STOP_SYNC").contains(scenario)||!List.of("baseline","symmetric","upstream","downstream","cpu80","recovery").contains(profile))return;
                latestRequest=id;active=new Trial(id,scenario,profile,player(server,"CombatNetA"),player(server,"CombatNetB"),now);
                prepare(active);LogUtils.getLogger().info("[NetworkValidation] start id={} profile={} case={}",id,profile,scenario);
            }
            if(now%10==0)status(server);return;
        }
        Trial t=active;t.totalMs+=(System.nanoTime()-tickStarted)/1_000_000.0;t.samples++;
        try{
            if(!ready(server))throw new IllegalStateException("client_connection_or_clock_lost");
            if(now-t.started>1000)throw new IllegalStateException("trial_timeout stage="+t.stage+" replies="+t.replies+" starts="+t.starts+" releases="+t.releases+" health="+t.b.getHealth());
            if(t.stage==0&&now-t.started>=80){
                t.stage=1;t.launched=now;
                int action=switch(t.scenario){
                    case "PUNCH"->NetworkValidationPlanPayload.PUNCH;case "SLASH"->NetworkValidationPlanPayload.SLASH;case "CROSSBOW64"->NetworkValidationPlanPayload.CROSSBOW;
                    case "LATE_MOVE"->NetworkValidationPlanPayload.LATE_MOVE;case "LATE_ADD"->NetworkValidationPlanPayload.LATE_ADD;
                    case "LATE_JUMP"->NetworkValidationPlanPayload.LATE_JUMP;case "LATE_FOREIGN"->NetworkValidationPlanPayload.LATE_FOREIGN;
                    default->NetworkValidationPlanPayload.USE;};
                send(t,isDefense(t)?t.b:t.a,0,action,isDefense(t)?t.a:t.b,0);
            }
            if(t.stage==1){
                if(isDefense(t)){
                    if(isLate(t)){
                        // Upstream 300ms/downstream30ms profile: schedule the actual ordinary hit
                        // after the client's eight-tick preparation but before its delayed use input arrives.
                        if(t.damageAt<0&&now>=t.launched+(t.profile.equals("recovery")?17:11)){
                            t.damageAt=now;
                            if(t.scenario.equals("LATE_WALL")){
                                // Real punch + actual block-side collision before the delayed use arrives.
                                // Offense is a server fixture, not a claim of a physical charge input.
                                check(PunchHandler.punch(t.a),"wall fixture did not land its real punch");
                                t.b.move(MoverType.SELF,t.b.getDeltaMovement());
                                t.wallStunObserved=StunManager.isStunned(t.b);
                                check(t.b.getHealth()==85&&t.wallStunObserved,"real wall damage/control missing health="+t.b.getHealth());
                            }else{
                                // Exercise vanilla Player.attack's immediate native velocity packet too.
                                // A naked hurt fixture can have its deferred marker replaced by normal
                                // movement before the tracker flushes; that is deliberately not proof.
                                t.a.attack(t.b);
                            }
                            t.historicalAfter=t.b.getHealth();
                        }
                        if(t.damageAt>=0&&now>t.damageAt&&!t.followup){
                            t.followup=true;
                            if(t.scenario.equals("LATE_REPLACEMENT")){
                                t.b.setDeltaMovement(.25,.32,.11);t.b.connection.send(new ClientboundSetEntityMotionPacket(t.b));
                            }
                            if(t.scenario.equals("LATE_LATER_HIT")){t.b.invulnerableTime=0;t.a.attack(t.b);}
                        }
                        if(t.damageAt<0||t.pressed<0)return;
                        check(t.pressed>t.damageAt&&t.historicalAfter==(t.scenario.equals("LATE_WALL")?85:96),"fixture did not produce an actual historical loss before input receipt damageAt="+t.damageAt+" received="+t.pressed+" health="+t.historicalAfter);
                    }else{
                        if(t.pressed<0||now<t.pressed+(t.scenario.equals("TIME_STOP_SYNC")?0:4))return;
                        t.damageAt=now;t.b.hurt(t.b.damageSources().playerAttack(t.a),4);
                    }
                    t.parryAge=(int)(t.damageAt-t.mapped);
                    t.outcome=String.valueOf(ParryManager.timeline(t.b).activeOutcome());
                    String expected=t.parryAge<0?"FAILURE":t.parryAge<=2?"TIME_STOP":t.parryAge<=13?"PHASE":t.parryAge<=30?"DODGE":"FAILURE";
                    check(t.b.getHealth()==(t.scenario.equals("LATE_LATER_HIT")?96:100)&&expected.equals(t.outcome),"parry age="+t.parryAge+" expected="+expected+" outcome="+t.outcome+" health="+t.b.getHealth());
                    if(t.scenario.equals("LATE_WALL"))check(!StunManager.isStunned(t.b),"committed recovery left its own wall stun active");
                    if(t.scenario.equals("TIME_STOP_SYNC"))check(t.outcome.equals("TIME_STOP")&&EntityFreezeManager.isFrozen(t.a),"real use input did not activate/freeze expected time stop");
                }else{
                    if(t.b.getHealth()>=100)return;
                    double expected=switch(t.scenario){case "PUNCH"->t.blackFlash?15:10;case "SLASH"->60;default->21;};
                    check(Math.abs(t.b.getHealth()-(100-expected))<.01,"ordinary/forced damage mismatch actual="+t.b.getHealth()+" expected="+(100-expected));
                    check(t.starts==1&&t.releases==1,"duplicate/missing actual charge inputs "+t.starts+"/"+t.releases);
                    if(t.scenario.equals("CROSSBOW64"))check(t.arrowCount==1&&t.a.getMainHandItem().getDamageValue()==1,"64-block arrow count/durability");
                    if(t.scenario.equals("SLASH"))check(StunManager.isStunned(t.b),"slash server stun missing");
                }
                t.hitTick=(int)now;t.stage=2;t.replies.clear();
                send(t,t.a,2,t.scenario.equals("TIME_STOP_SYNC")?NetworkValidationPlanPayload.MOVE:NetworkValidationPlanPayload.SNAPSHOT,t.b,t.scenario.equals("TIME_STOP_SYNC")?8:4);
                send(t,t.b,2,NetworkValidationPlanPayload.SNAPSHOT,t.a,4);
            }
            if(t.stage==2&&t.replies.size()==2){
                var ar=t.replies.get(t.a.getUUID());var br=t.replies.get(t.b.getUUID());
                check(ar.passed()&&br.passed(),"client driver failure "+t.replies);
                check(Math.abs(br.health()-t.b.getHealth())<.01,"own-player health sync mismatch "+br.health()+"/"+t.b.getHealth());
                if(t.scenario.equals("SLASH"))check((ar.flags()&8)!=0&&(br.flags()&4)!=0,"stun not observed by victim and tracking client");
                if(t.scenario.equals("PUNCH"))check(br.z()>2.55,"real victim client did not receive/apply knockback "+br);
                if(isDefense(t)&&t.outcome.equals("PHASE"))check((br.flags()&64)!=0,"phase acknowledgement missing");
                if(isLate(t)&&!t.scenario.equals("LATE_WALL")){
                    var motion=br.motion();
                    check(motion.tagged()>0,"Actual native motion source was not tagged: "+br);
                    if(List.of("LATE_FOREIGN","LATE_REPLACEMENT","LATE_LATER_HIT").contains(t.scenario)){
                        check(motion.applied()==0&&motion.rejected()>0&&motion.rejectedDelta()==0,"old cancellation overwrote later/unknown motion: "+br);
                        if(t.scenario.equals("LATE_LATER_HIT"))check(motion.tagged()>=2,"later real attack did not send its own native source");
                    }else{
                        check(motion.applied()==1&&motion.correctionError()==0&&motion.positionDelta()==0,"owned correction missing or changed position: "+br);
                        if(t.profile.equals("recovery"))check(motion.cancelledFrames()>=2,"no proven multiple actual physics frames: "+br);
                        if(List.of("LATE_MOVE","LATE_ADD").contains(t.scenario))check(motion.interventions()==1&&motion.retainedHorizontal()>.001,"later independent horizontal motion was lost: "+br);
                        if(t.scenario.equals("LATE_JUMP"))check(motion.interventions()==1&&motion.retainedY()!=0,"native jump/gravity was erased: "+br);
                    }
                    if(t.scenario.equals("LATE_FOREIGN"))check(motion.interventions()==1,"unknown equal setter fixture did not run");
                }
                if(t.scenario.equals("LATE_WALL"))check(t.wallStunObserved&&(br.flags()&1024)!=0&&(br.flags()&4)==0,"actual wall control was not mirrored then removed: "+br);
                if(t.scenario.equals("TIME_STOP_SYNC"))check((ar.flags()&1)!=0&&(br.flags()&2)!=0&&(br.flags()&128)!=0&&Math.abs(ar.z()-.5)<.01,"frozen client moved or either peer missed freeze mirror "+t.replies);
                if(t.profile.equals("cpu80"))check(t.totalMs/t.samples>=75,"CPU load was not actually observed");
                complete(server,true,"complete",now);
            }
        }catch(RuntimeException failure){complete(server,false,failure.toString(),now);}
    }
    private static void prepare(Trial t){
        for(int x=-4;x<=4;x++)for(int y=64;y<=68;y++)t.a.serverLevel().setBlockAndUpdate(new BlockPos(x,y,4),t.scenario.equals("LATE_WALL")?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState());
        for(var p:List.of(t.a,t.b)){
            ParryManager.cancel(p);ChargeManager.cancel(p);StunManager.cancel(p);EntityFreezeManager.clear(p);
            p.setGameMode(GameType.SURVIVAL);p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            p.getAttribute(Attributes.ARMOR).setBaseValue(0);p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
            for(var slot:List.of(EquipmentSlot.MAINHAND,EquipmentSlot.OFFHAND,EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET))p.setItemSlot(slot,ItemStack.EMPTY);
            p.setHealth(100);p.setAbsorptionAmount(0);p.invulnerableTime=0;p.fallDistance=0;p.setDeltaMovement(Vec3.ZERO);p.getFoodData().setFoodLevel(20);
        }
        t.a.connection.teleport(.5,64,.5,0,0);t.b.connection.teleport(.5,64,t.scenario.equals("CROSSBOW64")?64.0:2.5,180,0);
        // Only fixture attributes; all production combat configuration stays unchanged.
        t.a.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(4);t.a.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(1024);t.a.setSprinting(false);
        if(t.scenario.equals("SLASH"))t.a.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
        if(t.scenario.equals("CROSSBOW64")){
            var bow=new ItemStack(Items.CROSSBOW);bow.enchant(t.a.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT),3);
            bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(java.util.Collections.nCopies(7,new ItemStack(Items.ARROW))));t.a.setItemInHand(InteractionHand.MAIN_HAND,bow);
        }
    }
    private static boolean isLate(Trial t){return t.scenario.startsWith("LATE_");}
    private static boolean isDefense(Trial t){return isLate(t)||List.of("PARRY","TIME_STOP_SYNC").contains(t.scenario);}
    public static void observeCharge(ServerPlayer player,ChargeInputPayload input){
        Trial t=active;if(!enabled()||t==null||player!=t.a)return;
        if(input.action()==ChargeInputPayload.START)t.starts++;
        if(input.action()==ChargeInputPayload.RELEASE)t.releases++;
    }
    public static void observeParry(ServerPlayer player,ParryInputPayload input){
        Trial t=active;if(!enabled()||t==null||player!=t.b||!isDefense(t)||input.action()!=ParryInputPayload.PRESS)return;
        t.pressed=ParryManager.clock(player);
        t.mapped=ParryClockSync.map(player,input.clockEpoch(),input.clientGameTick(),t.pressed,CombatConfig.PARRY_MAX_LATE_TICKS.get(),CombatConfig.PARRY_FUTURE_TOLERANCE.get()).orElse(-1);
    }
    @SubscribeEvent public static void released(ChargedAttackReleasedEvent event){if(enabled()&&active!=null&&event.player()==active.a)active.blackFlash=event.blackFlash();}
    @SubscribeEvent public static void crossbow(CrossbowLockEvent event){if(enabled()&&active!=null&&event.player()==active.a&&event.stage()==CrossbowLockEvent.Stage.RELEASE)active.arrowCount=event.arrows();}
    public static void reply(ServerPlayer player,NetworkValidationReplyPayload reply){
        Trial t=active;if(!enabled()||t==null||reply.run()!=t.run||(player!=t.a&&player!=t.b)||reply.step()!=2)return;
        t.replies.putIfAbsent(player.getUUID(),reply);
    }
    private static void send(Trial t,ServerPlayer to,int step,int action,ServerPlayer target,int hold){
        PacketDistributor.sendToPlayer(to,new NetworkValidationPlanPayload(t.run,step,action,target.getId(),hold,to==t.a?0:180,0));
    }
    private static void check(boolean condition,String reason){if(!condition)throw new IllegalStateException(reason);}
    private static void complete(MinecraftServer server,boolean passed,String reason,long now){
        Trial t=active;var row=new JsonObject();row.addProperty("id",t.id);row.addProperty("profile",t.profile);row.addProperty("scenario",t.scenario);row.addProperty("passed",passed);row.addProperty("reason",reason);
        row.addProperty("serverTicks",now-t.started);row.addProperty("wallSeconds",(System.nanoTime()-t.wallStarted)/1e9);row.addProperty("meanMspt",t.samples==0?0:t.totalMs/t.samples);
        row.addProperty("starts",t.starts);row.addProperty("releases",t.releases);row.addProperty("targetHealth",t.b.getHealth());row.addProperty("arrows",t.arrowCount);row.addProperty("parryAge",t.parryAge);row.addProperty("outcome",t.outcome);row.add("clientReplies",JSON.toJsonTree(t.replies));
        row.addProperty("damageAt",t.damageAt);row.addProperty("inputReceivedAt",t.pressed);row.addProperty("mappedInputTick",t.mapped);row.addProperty("historicalHealthAfter",t.historicalAfter);
        row.addProperty("wallStunBeforeRecovery",t.wallStunObserved);
        RESULTS.add(row);LogUtils.getLogger().info("[NetworkValidation] {} {}",passed?"PASS":"FAIL",row);active=null;status(server);
    }
    private static JsonObject readControl(){try{Path file=root().resolve("control.json");return Files.exists(file)?JSON.fromJson(Files.readString(file),JsonObject.class):null;}catch(Exception ignored){return null;}}
    private static void status(MinecraftServer server){
        var result=new JsonObject();result.addProperty("ready",ready(server));result.addProperty("active",active==null?"":active.profile+"/"+active.scenario);result.add("results",JSON.toJsonTree(RESULTS));
        try{Files.writeString(root().resolve("status.json"),JSON.toJson(result));}catch(Exception e){LogUtils.getLogger().error("[NetworkValidation] status write failed",e);}
    }
    private static void stop(MinecraftServer server,long now){
        for(var p:server.getPlayerList().getPlayers()){
            ParryManager.cancel(p);ChargeManager.cancel(p);StunManager.cancel(p);EntityFreezeManager.clear(p);
            PacketDistributor.sendToPlayer(p,new NetworkValidationPlanPayload(1,0,NetworkValidationPlanPayload.QUIT,-1,0,0,0));
        }
        stopping=true;stopAt=now+80;
    }
    private RealtimeNetworkValidation(){}
}
