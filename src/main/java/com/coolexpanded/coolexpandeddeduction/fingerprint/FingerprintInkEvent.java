package com.coolexpanded.coolexpandeddeduction.fingerprint;

import com.coolexpanded.coolexpandeddeduction.CEDeduction;
import com.coolexpanded.coolexpandeddeduction.fingerprint.FingerprintLeaveData.Trace;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

@EventBusSubscriber(modid = CEDeduction.MODID)
public class FingerprintInkEvent {

    private static final int INTEGRITY_PERCENT = 20;

    private static final long PROCESSED_LIFETIME_TICKS = 20L * 60L * 5L;

    private record ProcessedBlock(ResourceKey<Level> dimension, BlockPos pos, long expiresAt) {}
    private static final Map<UUID, ProcessedBlock> PROCESSED = new HashMap<>();

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        ItemStack stack = event.getItemStack();

        if (stack.is(Items.COAL)) {
            handleCoal(event, player, stack);
        } else if (stack.is(Items.PAPER)) {
            handlePaper(event, player, stack);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        PROCESSED.remove(event.getEntity().getUUID());
    }

    private static Optional<Trace> getLatestTrace(ServerLevel level, BlockPos pos) {
        List<Trace> traces = FingerprintLeaveData.get(level.getServer()).getBlockTraces(level, pos);
        return traces.isEmpty() ? Optional.empty() : Optional.of(traces.get(0)); // index 0 = newest
    }

    private static void handleCoal(PlayerInteractEvent.RightClickBlock event,
                                   ServerPlayer player, ItemStack coal) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = event.getPos();

        if (getLatestTrace(level, pos).isEmpty()) {
            PROCESSED.remove(player.getUUID());
            return;
        }

        spawnInkParticles(level, pos);
        level.playSound(null, pos, SoundEvents.INK_SAC_USE, SoundSource.BLOCKS, 1.0F, 1.0F);

        if (!player.getAbilities().instabuild) {
            coal.shrink(1);
        }

        PROCESSED.put(player.getUUID(),
                new ProcessedBlock(level.dimension(), pos.immutable(),
                        level.getGameTime() + PROCESSED_LIFETIME_TICKS));

        cancel(event);
    }

    private static void spawnInkParticles(ServerLevel level, BlockPos pos) {
        RandomSource random = level.getRandom();
        for (Direction dir : Direction.values()) {
            for (int i = 0; i < 4; i++) {
                double x = pos.getX() + 0.5 + dir.getStepX() * 0.55
                        + (dir.getAxis() == Direction.Axis.X ? 0 : (random.nextDouble() - 0.5) * 0.9);
                double y = pos.getY() + 0.5 + dir.getStepY() * 0.55
                        + (dir.getAxis() == Direction.Axis.Y ? 0 : (random.nextDouble() - 0.5) * 0.9);
                double z = pos.getZ() + 0.5 + dir.getStepZ() * 0.55
                        + (dir.getAxis() == Direction.Axis.Z ? 0 : (random.nextDouble() - 0.5) * 0.9);

                level.sendParticles(ParticleTypes.SQUID_INK, x, y, z, 1, 0.02, 0.02, 0.02, 0.01);
            }
        }
    }

    private static void handlePaper(PlayerInteractEvent.RightClickBlock event,
                                    ServerPlayer player, ItemStack paper) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = event.getPos();

        ProcessedBlock processed = PROCESSED.get(player.getUUID());
        if (processed == null) {
            return;
        }
        if (level.getGameTime() > processed.expiresAt()) {
            PROCESSED.remove(player.getUUID());
            return;
        }
        if (!processed.dimension().equals(level.dimension()) || !processed.pos().equals(pos)) {
            return;
        }

        Optional<Trace> latest = getLatestTrace(level, pos);
        if (latest.isEmpty()) {
            PROCESSED.remove(player.getUUID());
            return;
        }

        ItemStack result = createFingerprintPaper(level, latest.get());


        FingerprintLeaveData.get(level.getServer()).removeBlockTrace(level, pos, latest.get());

        if (!player.getAbilities().instabuild) {
            paper.shrink(1);
        }

        if (!player.getAbilities().instabuild) {
            paper.shrink(1);
        }
        if (!player.getInventory().add(result)) {
            player.drop(result, false);
        }

        PROCESSED.remove(player.getUUID());
        level.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.8F, 1.0F);

        cancel(event);
    }

    private static ItemStack createFingerprintPaper(ServerLevel level, Trace trace) {
        String otpechatok = maskFingerprint(trace.fingerprintId(), INTEGRITY_PERCENT, level.getRandom());

        ItemStack result = new ItemStack(CEDeduction.FINGERPRINT_PAPER.get());

        result.set(DataComponents.LORE, new ItemLore(List.of(
                        Component.literal("Найденный отпечаток:  ")
                                .withStyle(ChatFormatting.GRAY)
                                .withStyle(style -> style.withItalic(false)),
                        Component.literal(otpechatok)
                                .withStyle(style -> style
                                        .withFont(net.minecraft.resources.ResourceLocation.parse("minecraft:alt"))
                                        .withColor(ChatFormatting.AQUA)
                                        .withItalic(false)
                                )
                ))
        );

        CompoundTag tag = new CompoundTag();
        tag.putString("FingerprintMasked", otpechatok);
        tag.putInt("FingerprintIntegrity", INTEGRITY_PERCENT);
        result.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        return result;
    }

    public static String maskFingerprint(String id, int percent, RandomSource random) {
        int length = id.length();
        int visible = Math.max(1, Math.round(length * percent / 100.0F));

        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            indices.add(i);
        }
        Collections.shuffle(indices, new Random(random.nextLong()));
        List<Integer> keep = indices.subList(0, Math.min(visible, length));

        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(keep.contains(i) ? id.charAt(i) : '#');
        }
        return sb.toString();
    }


    private static void cancel(PlayerInteractEvent.RightClickBlock event) {
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}