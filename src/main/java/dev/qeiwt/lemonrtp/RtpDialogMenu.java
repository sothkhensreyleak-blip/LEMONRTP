package dev.qeiwt.lemonrtp;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;

public final class RtpDialogMenu {

    private final LemonRtpPlugin plugin;
    private final RtpTeleportManager rtpManager;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public RtpDialogMenu(LemonRtpPlugin plugin, RtpTeleportManager rtpManager) {
        this.plugin = plugin;
        this.rtpManager = rtpManager;
    }

    public void open(Player player) {
        ClickCallback.Options options = ClickCallback.Options.builder()
                .uses(1)
                .build();

        ActionButton overworldBtn = ActionButton.create(
                mm.deserialize("<gradient:#66BB6A:#00E676>OVERWORLD</gradient>"),
                mm.deserialize("<gradient:#A5D6A7:#66BB6A>RANDOM TELEPORT TO OVERWORLD</gradient>"),
                140,
                DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player p) {
                        rtpManager.startRtp(p, World.Environment.NORMAL);
                    }
                }, options)
        );

        ActionButton netherBtn = ActionButton.create(
                mm.deserialize("<gradient:#FF7043:#FF1744>NETHER</gradient>"),
                mm.deserialize("<gradient:#FFAB91:#FF5252>RANDOM TELEPORT TO NETHER</gradient>"),
                140,
                DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player p) {
                        rtpManager.startRtp(p, World.Environment.NETHER);
                    }
                }, options)
        );

        ActionButton endBtn = ActionButton.create(
                mm.deserialize("<gradient:#BA68C8:#7C4DFF>THE END</gradient>"),
                mm.deserialize("<gradient:#E1BEE7:#B388FF>RANDOM TELEPORT TO THE END</gradient>"),
                140,
                DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player p) {
                        rtpManager.startRtp(p, World.Environment.THE_END);
                    }
                }, options)
        );

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(mm.deserialize("<gradient:#FFD54F:#FF9800>RTP MENU</gradient>"))
                        .body(List.of(
                                DialogBody.plainMessage(mm.deserialize("<gradient:#FFE082:#FFFFFF>SELECT A DIMENSION TO START RTP</gradient>"))
                        ))
                        .build())
                .type(DialogType.multiAction(List.of(overworldBtn, netherBtn, endBtn))
                        .columns(1)
                        .build())
        );

        player.showDialog(dialog);
    }
}
