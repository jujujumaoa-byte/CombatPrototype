package dev.combatprototype.mixin;

import dev.combatprototype.threat.IgnisThreats;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class IgnisMixinPlugin implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!mixinClassName.equals("dev.combatprototype.mixin.IgnisThreatMixin")) return true;
        var mods = FMLLoader.getLoadingModList();
        if (mods == null || Boolean.getBoolean(IgnisThreats.DISABLE_PROPERTY)) return false;
        var file = mods.getModFileById("cataclysm");
        return file != null && file.getMods().stream().anyMatch(mod -> mod.getModId().equals("cataclysm")
                && mod.getVersion().toString().equals(IgnisThreats.CATACLYSM_VERSION))
                && matchesVerifiedJar(file.getFile().getFilePath());
    }

    private static boolean matchesVerifiedJar(Path jar) {
        if (!Files.isRegularFile(jar)) return false;
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (var input = new DigestInputStream(Files.newInputStream(jar), hash)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest()).equals(IgnisThreats.CATACLYSM_SHA256);
        } catch (IOException | NoSuchAlgorithmException exception) {
            return false;
        }
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
