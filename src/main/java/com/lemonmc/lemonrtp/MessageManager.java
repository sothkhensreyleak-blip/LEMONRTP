package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MessageManager {

    private static final Pattern HEX_AMPERSAND_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private final LemonRTPPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final LegacyComponentSerializer legacySection = LegacyComponentSerializer.legacySection();
    private File messagesFile;
    private FileConfiguration messagesConfig;

    public MessageManager(LemonRTPPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        if (messagesFile == null) {
            messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        }
        if (!messagesFile.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
    }

    public String getRaw(String path) {
        return messagesConfig.getString(path, path);
    }

    public List<String> getRawList(String path) {
        List<String> list = messagesConfig.getStringList(path);
        return list.isEmpty() ? Collections.emptyList() : list;
    }

    public Component parse(String path, Map<String, String> placeholders) {
        String raw = getRaw(path);
        String prefix = messagesConfig.getString("prefix", "");
        String combined = raw.contains("{prefix}") ? raw : prefix + raw;
        return parseLiteral(combined, placeholders);
    }

    public Component parseWithoutPrefix(String path, Map<String, String> placeholders) {
        return parseLiteral(getRaw(path), placeholders);
    }

    public Component parseLiteral(String text, Map<String, String> placeholders) {
        String out = text;
        if (placeholders != null) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                out = out.replace("{" + entry.getKey() + "}", entry.getValue());
            }
        }
        Matcher hexMatcher = HEX_AMPERSAND_PATTERN.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (hexMatcher.find()) {
            hexMatcher.appendReplacement(sb, "<#" + hexMatcher.group(1) + ">");
        }
        hexMatcher.appendTail(sb);
        out = sb.toString();

        if (out.contains("<") || out.contains(">")) {
            return miniMessage.deserialize(out);
        }
        return legacySection.deserialize(out.replace('&', '§'));
    }
}
