package com.aicompanion;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Рендер компаньона: модель игрока со стандартным скином Стива. */
@Mod.EventBusSubscriber(modid = AICompanionMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientSetup {
    private static final ResourceLocation TEXTURE = new ResourceLocation("textures/entity/steve.png");

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AICompanionMod.COMPANION.get(),
                ctx -> new HumanoidMobRenderer<CompanionEntity, HumanoidModel<CompanionEntity>>(
                        ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5F) {
                    @Override
                    public ResourceLocation getTextureLocation(CompanionEntity entity) {
                        return TEXTURE;
                    }
                });
    }
}
