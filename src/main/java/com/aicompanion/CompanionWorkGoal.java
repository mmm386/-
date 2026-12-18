package com.aicompanion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Рабочие задачи компаньона: рубка, добыча руды, постройка домика, передача вещей. */
public class CompanionWorkGoal extends Goal {
    private static final int CHOP_LIMIT = 16;
    private static final int MINE_LIMIT = 12;

    private final CompanionEntity mob;
    private int seenVersion = -1;

    private BlockPos target;
    private int progress, repath, stuck, done;
    private final Set<BlockPos> unreachable = new HashSet<>();
    private List<BlockPos> buildQueue;

    public CompanionWorkGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean working() {
        return switch (mob.getTask()) {
            case CHOP, MINE, BUILD, GIVE -> true;
            default -> false;
        };
    }

    @Override
    public boolean canUse() {
        return working() && mob.getTarget() == null;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void start() {
        reset();
        seenVersion = mob.taskVersion();
    }

    @Override
    public void stop() {
        mob.getNavigation().stop();
    }

    private void reset() {
        target = null;
        progress = 0;
        stuck = 0;
        done = 0;
        repath = 0;
        buildQueue = null;
        unreachable.clear();
    }

    private void finish(String message) {
        mob.say(message);
        mob.setTask(CompanionEntity.Task.FOLLOW, "");
    }

    @Override
    public void tick() {
        if (seenVersion != mob.taskVersion()) {
            reset();
            seenVersion = mob.taskVersion();
        }
        switch (mob.getTask()) {
            case CHOP -> gather(false);
            case MINE -> gather(true);
            case BUILD -> build();
            case GIVE -> give();
            default -> { }
        }
    }

    // ---------- добыча ----------

    private boolean isTarget(BlockPos p, boolean ore) {
        Level level = mob.level();
        BlockState s = level.getBlockState(p);
        String id = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        String f = mob.getTaskTarget().toLowerCase(Locale.ROOT);
        if (ore) {
            if (!s.is(Tags.Blocks.ORES)) return false;
            if (!f.isEmpty() && !id.contains(f)) return false;
            for (Direction d : Direction.values()) {
                if (level.getBlockState(p.relative(d)).isAir()) return true;
            }
            return false;
        }
        if (!s.is(BlockTags.LOGS)) return false;
        return f.isEmpty() || id.contains(f);
    }

    private BlockPos findTarget(boolean ore) {
        BlockPos base = mob.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    m.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz);
                    if (unreachable.contains(m)) continue;
                    double d = m.distSqr(base);
                    if (d >= bestDist) continue;
                    if (isTarget(m, ore)) {
                        best = m.immutable();
                        bestDist = d;
                    }
                }
            }
        }
        return best;
    }

    private void gather(boolean ore) {
        Level level = mob.level();
        if (target == null || !isTarget(target, ore)) {
            target = findTarget(ore);
            progress = 0;
            stuck = 0;
            if (target == null) {
                finish(done > 0
                        ? "Готово, добыл " + done + " шт. Больше рядом ничего не вижу."
                        : (ore ? "Подходящей руды рядом не вижу." : "Подходящих деревьев рядом не вижу."));
                return;
            }
        }
        Vec3 center = Vec3.atCenterOf(target);
        if (mob.distanceToSqr(center) > 16.0D) {
            if (--repath <= 0) {
                repath = 10;
                boolean ok = mob.getNavigation().moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
                if (!ok) {
                    unreachable.add(target);
                    target = null;
                    return;
                }
            }
            if (++stuck > 160) {
                unreachable.add(target);
                target = null;
            }
            return;
        }
        stuck = 0;
        mob.getNavigation().stop();
        mob.getLookControl().setLookAt(center.x, center.y, center.z);
        if (progress % 8 == 0) mob.swing(InteractionHand.MAIN_HAND);
        int need = ore ? 40 : 25;
        if (++progress >= need) {
            breakBlock(target, ore);
            target = null;
            progress = 0;
            done++;
            if (done >= (ore ? MINE_LIMIT : CHOP_LIMIT)) {
                finish("Готово, добыл " + done + " шт.");
            }
        }
    }

    private void breakBlock(BlockPos pos, boolean ore) {
        Level level = mob.level();
        BlockState s = level.getBlockState(pos);
        if (level instanceof ServerLevel sl) {
            ItemStack tool = new ItemStack(ore ? Items.IRON_PICKAXE : Items.IRON_AXE);
            Block.dropResources(s, sl, pos, null, mob, tool);
        }
        level.destroyBlock(pos, false, mob);
    }

    // ---------- постройка ----------

    private void build() {
        Level level = mob.level();
        if (buildQueue == null) {
            BlockPos o = mob.blockPosition().offset(3, 0, -2);
            buildQueue = new ArrayList<>();
            for (int dy = 0; dy <= 3; dy++) {
                for (int dx = 0; dx <= 4; dx++) {
                    for (int dz = 0; dz <= 4; dz++) {
                        boolean wall = dx == 0 || dx == 4 || dz == 0 || dz == 4;
                        boolean roof = dy == 3;
                        boolean door = dx == 2 && dz == 0 && dy <= 1;
                        if (door) continue;
                        if (roof || (wall && dy <= 2)) buildQueue.add(o.offset(dx, dy, dz));
                    }
                }
            }
        }
        if (buildQueue.isEmpty()) {
            finish("Домик готов!");
            return;
        }
        BlockPos pos = buildQueue.get(0);
        if (!level.getBlockState(pos).canBeReplaced()) {
            buildQueue.remove(0);
            return;
        }
        if (mob.getBoundingBox().intersects(new AABB(pos))) {
            mob.getNavigation().moveTo(mob.getX() - 3.0D, mob.getY(), mob.getZ() + 3.0D, 1.0D);
            return;
        }
        if (mob.distanceToSqr(Vec3.atCenterOf(pos)) > 25.0D) {
            if (--repath <= 0) {
                repath = 10;
                mob.getNavigation().moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 1.0D);
            }
            return;
        }
        if (mob.tickCount % 5 != 0) return;
        int slot = findBuildSlot(pos);
        if (slot < 0) {
            finish("У меня нет подходящих блоков. Дай мне досок или булыжника.");
            return;
        }
        SimpleContainer inv = mob.getInventory();
        ItemStack st = inv.getItem(slot);
        BlockItem bi = (BlockItem) st.getItem();
        level.setBlock(pos, bi.getBlock().defaultBlockState(), 3);
        level.playSound(null, pos, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 1.0F, 1.0F);
        st.shrink(1);
        inv.setChanged();
        mob.swing(InteractionHand.MAIN_HAND);
        buildQueue.remove(0);
    }

    private int findBuildSlot(BlockPos pos) {
        SimpleContainer inv = mob.getInventory();
        Level level = mob.level();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) continue;
            Block b = bi.getBlock();
            BlockState st = b.defaultBlockState();
            if (st.hasBlockEntity() || b instanceof FallingBlock || b instanceof TntBlock) continue;
            if (!Block.isShapeFullBlock(st.getCollisionShape(level, pos))) continue;
            return i;
        }
        return -1;
    }

    // ---------- передача вещей ----------

    private void give() {
        Player owner = mob.getOwner();
        if (owner == null) {
            finish("Не вижу, кому отдавать.");
            return;
        }
        if (mob.distanceToSqr(owner) > 9.0D) {
            if (--repath <= 0) {
                repath = 10;
                mob.getNavigation().moveTo(owner, 1.1D);
            }
            return;
        }
        String f = mob.getTaskTarget().toLowerCase(Locale.ROOT);
        SimpleContainer inv = mob.getInventory();
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
            if (f.isEmpty() || id.contains(f)) {
                mob.spawnAtLocation(s.copy());
                n += s.getCount();
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        mob.pickupBlockedUntil = mob.tickCount + 100;
        finish(n > 0 ? "Держи!" : "У меня нет такого.");
    }
}
