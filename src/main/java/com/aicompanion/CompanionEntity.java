package com.aicompanion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Компаньон с мозгом на нейросети: следует, защищает, добывает, строит, носит вещи. */
public class CompanionEntity extends PathfinderMob {

    public enum Task { FOLLOW, STAY, CHOP, MINE, BUILD, GIVE }

    private final SimpleContainer inventory = new SimpleContainer(27);
    private UUID ownerId;
    private Task task = Task.FOLLOW;
    private String taskTarget = "";
    private int taskVersion = 0;

    private final List<String[]> history = new ArrayList<>(); // {роль, текст}
    private boolean thinking = false;
    public int pickupBlockedUntil = 0;

    public CompanionEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 40.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.3D)
                .add(Attributes.ATTACK_DAMAGE, 5.0D)
                .add(Attributes.FOLLOW_RANGE, 32.0D);
    }

    // ---------- цели ----------

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new CompanionWorkGoal(this));
        this.goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.2D, true));
        this.goalSelector.addGoal(3, new FollowOwnerGoal());
        this.goalSelector.addGoal(4, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(5, new RandomLookAroundGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
        this.targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Monster.class, 10, true, false,
                e -> !(e instanceof Creeper) && (task == Task.FOLLOW || task == Task.STAY)));
    }

    private class FollowOwnerGoal extends Goal {
        private int repath = 0;

        FollowOwnerGoal() {
            setFlags(EnumSet.of(Flag.MOVE));
        }

        @Override
        public boolean canUse() {
            Player o = getOwner();
            return task == Task.FOLLOW && o != null && distanceToSqr(o) > 36.0D;
        }

        @Override
        public boolean canContinueToUse() {
            Player o = getOwner();
            return task == Task.FOLLOW && o != null && getTarget() == null && distanceToSqr(o) > 6.25D;
        }

        @Override
        public void tick() {
            Player o = getOwner();
            if (o == null) return;
            if (distanceToSqr(o) > 400.0D) {
                moveTo(o.getX() + 1.5D, o.getY(), o.getZ() + 1.5D, getYRot(), getXRot());
                getNavigation().stop();
                return;
            }
            if (--repath <= 0) {
                repath = 10;
                getNavigation().moveTo(o, 1.15D);
            }
        }

        @Override
        public void stop() {
            getNavigation().stop();
        }
    }

    // ---------- состояние ----------

    public Player getOwner() {
        return ownerId == null ? null : level().getPlayerByUUID(ownerId);
    }

    public boolean isOwnedBy(Player p) {
        return ownerId != null && ownerId.equals(p.getUUID());
    }

    public void setOwner(UUID id) {
        this.ownerId = id;
    }

    public SimpleContainer getInventory() {
        return inventory;
    }

    public Task getTask() {
        return task;
    }

    public String getTaskTarget() {
        return taskTarget;
    }

    public int taskVersion() {
        return taskVersion;
    }

    public void setTask(Task t, String target) {
        this.task = t;
        this.taskTarget = target == null ? "" : target.trim();
        this.taskVersion++;
        if (t != Task.FOLLOW) getNavigation().stop();
    }

    public void dropInventory() {
        for (ItemStack s : inventory.removeAllItems()) {
            if (!s.isEmpty()) spawnAtLocation(s);
        }
    }

    @Override
    public void die(DamageSource source) {
        if (!level().isClientSide) dropInventory();
        super.die(source);
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (ownerId != null) tag.putUUID("Owner", ownerId);
        tag.put("Inv", inventory.createTag());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("Owner")) ownerId = tag.getUUID("Owner");
        inventory.fromTag(tag.getList("Inv", Tag.TAG_COMPOUND));
    }

    /** Подбираем предметы поблизости (всё, что выпало при добыче). */
    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (tickCount % 4 == 0 && tickCount >= pickupBlockedUntil) {
            for (ItemEntity ie : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(2.5D, 1.0D, 2.5D))) {
                if (!ie.isAlive() || ie.hasPickUpDelay()) continue;
                ItemStack rest = inventory.addItem(ie.getItem().copy());
                if (rest.isEmpty()) ie.discard();
                else ie.setItem(rest);
            }
        }
    }

    // ---------- чат ----------

    public void say(String text) {
        MinecraftServer server = level().getServer();
        if (server == null || text == null || text.isBlank()) return;
        Component c = Component.literal("<" + getName().getString() + "> " + text.trim())
                .withStyle(ChatFormatting.AQUA);
        server.getPlayerList().broadcastSystemMessage(c, false);
    }

    public void onPlayerMessage(ServerPlayer player, String text) {
        if (thinking) {
            say("Секунду, я ещё думаю над прошлым сообщением…");
            return;
        }
        if (Config.API_KEY.get().isBlank()) {
            say("У меня нет API-ключа. Впишите его в config/aicompanion-common.toml и перезапустите игру.");
            return;
        }
        thinking = true;
        history.add(new String[]{"user", player.getGameProfile().getName() + ": " + text});
        int max = Config.MAX_HISTORY.get();
        while (history.size() > max) history.remove(0);
        while (!history.isEmpty() && !history.get(0)[0].equals("user")) history.remove(0);

        String system = buildSystemPrompt(player);
        List<String[]> snapshot = new ArrayList<>(history);
        MinecraftServer server = level().getServer();

        LlmClient.ask(system, snapshot).whenComplete((reply, err) -> server.execute(() -> {
            thinking = false;
            if (err != null || reply == null) {
                if (!history.isEmpty() && history.get(history.size() - 1)[0].equals("user")) {
                    history.remove(history.size() - 1);
                }
                Throwable root = err;
                while (root != null && root.getCause() != null) root = root.getCause();
                String m = root == null || root.getMessage() == null ? "неизвестная ошибка" : root.getMessage();
                if (m.length() > 140) m = m.substring(0, 140) + "…";
                say("Не получилось связаться с мозгом: " + m);
                return;
            }
            if (isAlive()) handleReply(reply);
        }));
    }

    private void handleReply(String raw) {
        String say = raw.trim();
        String action = "none";
        String target = "";
        try {
            int a = raw.indexOf('{');
            int b = raw.lastIndexOf('}');
            if (a >= 0 && b > a) {
                JsonObject o = JsonParser.parseString(raw.substring(a, b + 1)).getAsJsonObject();
                say = o.has("say") ? o.get("say").getAsString() : "";
                if (o.has("action")) action = o.get("action").getAsString();
                if (o.has("target") && !o.get("target").isJsonNull()) target = o.get("target").getAsString();
            }
        } catch (Exception ignored) {
        }
        history.add(new String[]{"assistant", raw});
        say(say);
        applyAction(action.toLowerCase(Locale.ROOT).trim(), target);
    }

    private void applyAction(String action, String target) {
        switch (action) {
            case "follow" -> setTask(Task.FOLLOW, "");
            case "stay" -> setTask(Task.STAY, "");
            case "chop_wood" -> setTask(Task.CHOP, target);
            case "mine" -> setTask(Task.MINE, target);
            case "build_shelter" -> setTask(Task.BUILD, "");
            case "give_items" -> setTask(Task.GIVE, target);
            default -> { /* none: остаёмся при текущей задаче */ }
        }
    }

    private String buildSystemPrompt(ServerPlayer player) {
        Map<String, Integer> inv = new LinkedHashMap<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (s.isEmpty()) continue;
            inv.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath(), s.getCount(), Integer::sum);
        }
        StringBuilder items = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Integer> e : inv.entrySet()) {
            if (n++ >= 15) { items.append(", ..."); break; }
            if (items.length() > 0) items.append(", ");
            items.append(e.getKey()).append(" x").append(e.getValue());
        }
        if (items.length() == 0) items.append("пусто");

        int hostile = level().getEntitiesOfClass(Monster.class, getBoundingBox().inflate(16.0D)).size();
        long dayTime = level().getDayTime() % 24000L;
        String biome = level().getBiome(blockPosition()).unwrapKey()
                .map(k -> k.location().getPath()).orElse("неизвестно");

        return "Ты " + Config.NAME.get() + ", дружелюбный компаньон игрока в Minecraft. "
                + "Ты живёшь в мире игры и помогаешь игроку: болтаешь, ходишь рядом, защищаешь, добываешь ресурсы и строишь.\n\n"
                + "ФОРМАТ ОТВЕТА: только один JSON-объект без пояснений и без markdown:\n"
                + "{\"say\": \"короткая реплика в чат\", \"action\": \"...\", \"target\": \"...\"}\n\n"
                + "Допустимые action:\n"
                + "- none: просто ответить, ничего не делать\n"
                + "- follow: идти за игроком и защищать его\n"
                + "- stay: стоять на месте\n"
                + "- chop_wood: рубить деревья рядом (target необязателен, например oak, birch, spruce)\n"
                + "- mine: добывать руду, которая видна рядом (target необязателен, например coal, iron, copper, gold, diamond)\n"
                + "- build_shelter: построить небольшой домик 5x5 из блоков, лежащих у тебя в инвентаре\n"
                + "- give_items: отдать игроку вещи (target необязателен: часть названия предмета, например log или iron; пусто означает всё)\n"
                + "Поле target пиши по-английски, как в названиях блоков и предметов Minecraft.\n\n"
                + "ПРАВИЛА:\n"
                + "- Реплика не длиннее двух коротких предложений, на языке, на котором пишет игрок.\n"
                + "- Выбирай action только если игрок попросил что-то сделать. На болтовню отвечай action none.\n"
                + "- Ты умеешь добывать только руду, у которой есть открытая сторона, и рубить деревья на уровне земли. Ты не копаешь туннели.\n"
                + "- Для постройки нужны блоки в инвентаре. Если их нет, скажи об этом и попроси игрока отдать тебе блоки (action none).\n"
                + "- Не выдумывай того, чего ты не умеешь. Не придумывай содержимое инвентаря.\n\n"
                + "СОСТОЯНИЕ МИРА:\n"
                + "- Игрок: " + player.getGameProfile().getName() + ", здоровье " + (int) player.getHealth()
                + "/20, еда " + player.getFoodData().getFoodLevel() + "/20\n"
                + "- Твоё здоровье: " + (int) getHealth() + "/" + (int) getMaxHealth() + "\n"
                + "- Твоя текущая задача: " + task.name().toLowerCase(Locale.ROOT) + "\n"
                + "- Твой инвентарь: " + items + "\n"
                + "- Время суток: " + (dayTime < 12000 ? "день" : "ночь") + ", биом: " + biome + "\n"
                + "- Враждебных мобов рядом: " + hostile;
    }
}
