package dev.combatprototype.client;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.gametest.ClientInputValidation;
import dev.combatprototype.gametest.InputValidationCase;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.GlobalTestReporter;
import net.minecraft.gametest.framework.LogTestReporter;
import net.minecraft.gametest.framework.TestReporter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Explicit development-only lifecycle for an isolated real client; no OS input, renderer or production-world automation. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class IntegratedValidationAutorun {
    private static volatile boolean clientReady;
    private static int stage, expected, failed;
    private static long started, deadline;
    private static final Set<String> COMPLETED=new HashSet<>();
    private static boolean enabled(){return ClientInputValidation.enabled()&&Boolean.getBoolean("combatprototype.validationAutorun");}

    @SubscribeEvent public static void clientTick(ClientTickEvent.Post event){
        if(!enabled())return;
        Minecraft mc=Minecraft.getInstance();
        clientReady=mc.player!=null&&mc.level!=null&&mc.screen==null&&mc.isWindowActive();
    }
    @SubscribeEvent public static void serverTick(ServerTickEvent.Post event){
        if(!enabled()||stage==3)return;
        MinecraftServer server=event.getServer();
        if(!server.isSingleplayer()||!server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                .getFileName().toString().equals(ClientInputValidation.TEST_WORLD))return;
        long now=server.overworld().getGameTime();
        if(started==0)started=now;
        if(stage==0){
            if(now-started>600){finish(server,false,"client_focus_or_start_timeout");return;}
            var players=server.getPlayerList().getPlayers();
            if(!clientReady||players.size()!=1||!ParryClockSync.ready(players.getFirst()))return;
            if(ClientInputValidation.startProgrammatic(players.getFirst())){
                stage=1;deadline=now+12000;LogUtils.getLogger().info("[AutoValidation] real local-player input suite started");
            }
            return;
        }
        if(now>deadline){finish(server,false,"suite_timeout");return;}
        if(stage==1){
            var result=ClientInputValidation.latestResult();if(result==null)return;
            if(result.failed()!=0||result.passed()!=InputValidationCase.values().length-1||!result.reason().equals("complete")){
                finish(server,false,"input_suite_failed:"+result);return;
            }
            expected=GameTestRegistry.getAllTestFunctions().size();
            if(expected<=0){finish(server,false,"no_registered_tests");return;}
            GlobalTestReporter.replaceWith(new TestReporter(){
                final LogTestReporter log=new LogTestReporter();
                @Override public void onTestSuccess(GameTestInfo test){log.onTestSuccess(test);COMPLETED.add(test.getTestName());}
                @Override public void onTestFailed(GameTestInfo test){log.onTestFailed(test);if(COMPLETED.add(test.getTestName()))failed++;}
            });
            // The integrated client runs the batches at ordinary 20 TPS, unlike GameTestServer.
            stage=2;deadline=now+12000;
            server.getCommands().performPrefixedCommand(server.getPlayerList().getPlayers().getFirst().createCommandSourceStack(),"test runall");
            LogUtils.getLogger().info("[AutoValidation] actual-JAR client GameTests started expected={}",expected);
        }else if(stage==2&&COMPLETED.size()>=expected){
            finish(server,failed==0,"client_game_tests_complete");
        }
    }
    private static void finish(MinecraftServer server,boolean passed,String reason){
        stage=3;GlobalTestReporter.replaceWith(new LogTestReporter());
        server.tickRateManager().setTickRate(20);server.saveEverything(true,true,true);
        LogUtils.getLogger().info("[AutoValidation] {} completed={} failed={} expected={} reason={} restoredTPS=20 worldsSaved=true",
                passed?"PASS":"FAIL",COMPLETED.size(),failed,expected,reason);
        Minecraft.getInstance().execute(()->{Minecraft.getInstance().options.save();Minecraft.getInstance().stop();});
    }
    private IntegratedValidationAutorun(){}
}
