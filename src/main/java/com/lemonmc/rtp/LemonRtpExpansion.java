package com.lemonmc.rtp;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class LemonRtpExpansion extends PlaceholderExpansion {

    private final LemonRTPPlugin plugin;
    private final RtpAnimationManager animationManager;

    public LemonRtpExpansion(LemonRTPPlugin plugin, RtpAnimationManager animationManager) {
        this.plugin = plugin;
        this.animationManager = animationManager;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "lemonrtp";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Kim Long (qeiwt)";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onPlaceholderRequest(@Nullable Player player, @NotNull String params) {
        if (player == null) {
            return "";
        }

        return switch (params.toLowerCase()) {
            case "cooldown" -> String.valueOf(animationManager.getRemainingCooldownSeconds(player));
            case "status" -> animationManager.getStatusLabel(player);
            case "phase" -> animationManager.getPhaseName(player);
            case "target_world" -> animationManager.getTargetWorldName(player);
            case "target_biome" -> animationManager.getTargetBiomeName(player);
            case "shield_remaining" -> String.valueOf(animationManager.getRemainingProtectionSeconds(player));
            case "is_active" -> animationManager.isInSession(player) ? "true" : "false";
            default -> null;
        };
    }
}
