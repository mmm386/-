package com.aicompanion;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Locale;

/** События игровой шины: команды /companion и перехват чата. */
@Mod.EventBusSubscriber(modid = AICompanionMod.MODID)
public class ModEvents {

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("companion")
                .then(Commands.literal("summon").executes(ctx -> summon(ctx.getSource())))
                .then(Commands.literal("dismiss").executes(ctx -> dismiss(ctx.getSource()))));
    }

    private static List<CompanionEntity> ownedNearby(ServerPlayer p) {
        return p.serverLevel().getEntitiesOfClass(CompanionEntity.class,
                p.getBoundingBox().inflate(256), c -> c.isOwnedBy(p));
    }

    private static int summon(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        ServerLevel lvl = p.serverLevel();
        if (!ownedNearby(p).isEmpty()) {
            src.sendFailure(Component.literal("Компаньон уже рядом с вами."));
            return 0;
        }
        CompanionEntity c = AICompanionMod.COMPANION.get().create(lvl);
        if (c == null) return 0;
        c.moveTo(p.getX() + 1.5, p.getY(), p.getZ() + 1.5, p.getYRot(), 0);
        c.setOwner(p.getUUID());
        c.setCustomName(Component.literal(Config.NAME.get()));
        c.setCustomNameVisible(true);
        c.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        c.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
        lvl.addFreshEntity(c);
        String name = Config.NAME.get();
        src.sendSuccess(() -> Component.literal(
                "Компаньон «" + name + "» призван. Пишите в чат, начиная сообщение с его имени."), false);
        return 1;
    }

    private static int dismiss(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        List<CompanionEntity> list = ownedNearby(p);
        if (list.isEmpty()) {
            src.sendFailure(Component.literal("Рядом нет вашего компаньона."));
            return 0;
        }
        for (CompanionEntity c : list) {
            c.dropInventory();
            c.discard();
        }
        src.sendSuccess(() -> Component.literal("Компаньон отпущен, вещи выпали на землю."), false);
        return 1;
    }

    @SubscribeEvent
    public static void onChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        String msg = event.getRawText().trim();
        String name = Config.NAME.get().toLowerCase(Locale.ROOT);
        if (name.isBlank()) return;

        String lower = msg.toLowerCase(Locale.ROOT);
        String body;
        if (lower.startsWith("@" + name)) {
            body = msg.substring(name.length() + 1);
        } else if (lower.startsWith(name)) {
            body = msg.substring(name.length());
        } else {
            return;
        }
        if (!body.isEmpty() && Character.isLetterOrDigit(body.charAt(0))) return; // другое слово, а не имя
        body = body.replaceFirst("^[\\s,:.!\\-]+", "").trim();
        if (body.isEmpty()) body = "привет";

        List<CompanionEntity> list = ownedNearby(player);
        if (list.isEmpty()) {
            player.sendSystemMessage(Component.literal("Рядом нет компаньона. Вызовите его командой /companion summon"));
            return;
        }
        list.get(0).onPlayerMessage(player, body);
    }
}
