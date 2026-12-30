package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Bridge for Forge extension interface methods used by Task 22 client conflict mixins.
 * Forge classes are not on the patches compile classpath, so calls go through MethodHandles.
 */
public final class ClientModConflictBridge {
    private static volatile MethodHandle onDataPacket;
    private static volatile MethodHandle getDefaultKeyModifier;
    private static volatile MethodHandle setKeyModifierAndCode;
    private static volatile MethodHandle renderBlockOverlay;
    private static volatile MethodHandle renderWaterOverlay;
    private static volatile MethodHandle renderFireOverlay;
    private static volatile Object blockOverlayType;
    private static volatile MethodHandle getBlockModelTexture;
    private static volatile MethodHandle getEyeInFluidType;
    private static volatile MethodHandle fluidTypeIsAir;
    private static volatile MethodHandle clientFluidExtensionsOf;
    private static volatile MethodHandle renderFluidOverlay;

    private ClientModConflictBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client mod conflict bridge invocation failed", t);
    }

    public static void onDataPacket(BlockEntity blockEntity, Connection connection, ClientboundBlockEntityDataPacket packet) {
        try {
            MethodHandle mh = onDataPacket;
            if (mh == null) {
                Class<?> ext = Class.forName("net.minecraftforge.common.extensions.IForgeBlockEntity");
                Method m = ext.getMethod("onDataPacket", Connection.class, ClientboundBlockEntityDataPacket.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Connection.class, ClientboundBlockEntityDataPacket.class));
                onDataPacket = mh;
            }
            mh.invokeExact((Object) blockEntity, connection, packet);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void resetKeyMappingToDefault(KeyMapping keyMapping) {
        try {
            MethodHandle getter = getDefaultKeyModifier;
            Class<?> ext = Class.forName("net.minecraftforge.client.extensions.IForgeKeyMapping");
            if (getter == null) {
                Method m = ext.getMethod("getDefaultKeyModifier");
                getter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                getDefaultKeyModifier = getter;
            }
            Object modifier = (Object) getter.invokeExact((Object) keyMapping);
            MethodHandle setter = setKeyModifierAndCode;
            if (setter == null) {
                Class<?> modifierCls = Class.forName("net.minecraftforge.client.settings.KeyModifier");
                Method m = ext.getMethod("setKeyModifierAndCode", modifierCls, InputConstants.Key.class);
                setter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Object.class, InputConstants.Key.class));
                setKeyModifierAndCode = setter;
            }
            setter.invokeExact((Object) keyMapping, modifier, keyMapping.getDefaultKey());
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderBlockOverlay(Player player, PoseStack poseStack, BlockState state, BlockPos pos) {
        try {
            MethodHandle mh = renderBlockOverlay;
            Object type = blockOverlayType;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> overlayCls = Class.forName("net.minecraftforge.client.event.RenderBlockScreenEffectEvent$OverlayType");
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object blockType = Enum.valueOf((Class<Enum>) overlayCls, "BLOCK");
                Method m = hooks.getMethod("renderBlockOverlay", Player.class, PoseStack.class, overlayCls, BlockState.class, BlockPos.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Player.class, PoseStack.class, Object.class, BlockState.class, BlockPos.class));
                blockOverlayType = blockType;
                renderBlockOverlay = mh;
                type = blockType;
            }
            return (boolean) mh.invokeExact(player, poseStack, type, state, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static TextureAtlasSprite getBlockModelTexture(Minecraft mc, BlockState state, BlockPos pos) {
        try {
            BlockModelShaper shaper = mc.getBlockRenderer().getBlockModelShaper();
            MethodHandle mh = getBlockModelTexture;
            if (mh == null) {
                Method m = BlockModelShaper.class.getMethod("getTexture", BlockState.class, Level.class, BlockPos.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(TextureAtlasSprite.class, Object.class, BlockState.class, Level.class, BlockPos.class));
                getBlockModelTexture = mh;
            }
            return (TextureAtlasSprite) mh.invokeExact((Object) shaper, state, (Level) mc.level, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderWaterOverlay(Player player, PoseStack poseStack) {
        try {
            MethodHandle mh = renderWaterOverlay;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("renderWaterOverlay", Player.class, PoseStack.class);
                mh = MethodHandles.publicLookup().unreflect(m);
                renderWaterOverlay = mh;
            }
            return (boolean) mh.invokeExact(player, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderFireOverlay(Player player, PoseStack poseStack) {
        try {
            MethodHandle mh = renderFireOverlay;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("renderFireOverlay", Player.class, PoseStack.class);
                mh = MethodHandles.publicLookup().unreflect(m);
                renderFireOverlay = mh;
            }
            return (boolean) mh.invokeExact(player, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderCustomFluidOverlay(Minecraft mc, Player player, PoseStack poseStack) {
        try {
            MethodHandle eyeGetter = getEyeInFluidType;
            if (eyeGetter == null) {
                Class<?> ext = Class.forName("net.minecraftforge.common.extensions.IForgeEntity");
                Method m = ext.getMethod("getEyeInFluidType");
                eyeGetter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                getEyeInFluidType = eyeGetter;
            }
            Object fluidType = (Object) eyeGetter.invokeExact((Object) player);
            MethodHandle isAir = fluidTypeIsAir;
            if (isAir == null) {
                Class<?> ftCls = Class.forName("net.minecraftforge.fluids.FluidType");
                Method m = ftCls.getMethod("isAir");
                isAir = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Object.class));
                fluidTypeIsAir = isAir;
            }
            if ((boolean) isAir.invokeExact(fluidType)) {
                return;
            }
            MethodHandle of = clientFluidExtensionsOf;
            if (of == null) {
                Class<?> ftCls = Class.forName("net.minecraftforge.fluids.FluidType");
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions");
                Method m = extCls.getMethod("of", ftCls);
                of = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                clientFluidExtensionsOf = of;
            }
            Object extensions = (Object) of.invokeExact(fluidType);
            MethodHandle render = renderFluidOverlay;
            if (render == null) {
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions");
                Method m = extCls.getMethod("renderOverlay", Minecraft.class, PoseStack.class);
                render = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Minecraft.class, PoseStack.class));
                renderFluidOverlay = render;
            }
            render.invokeExact(extensions, mc, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 group 3: keyboard, tooltip, container screen ----

    private static volatile MethodHandle onScreenKeyPressedPre;
    private static volatile MethodHandle onScreenKeyPressedPost;
    private static volatile MethodHandle onScreenKeyReleasedPre;
    private static volatile MethodHandle onScreenKeyReleasedPost;
    private static volatile MethodHandle onKeyInput;
    private static volatile MethodHandle keyMappingIsActiveAndMatches;

    private static MethodHandle forgeHooks(String name, Class<?> ret, Class<?>... params) throws Exception {
        Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
        Method m = hooks.getMethod(name, params);
        return MethodHandles.publicLookup().unreflect(m)
                .asType(MethodType.methodType(ret, params));
    }

    private static MethodHandle forgeScreenHooks(String name) throws Exception {
        Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
        Class<?> screen = net.minecraft.client.gui.screens.Screen.class;
        Method m = hooks.getMethod(name, screen, int.class, int.class, int.class);
        return MethodHandles.publicLookup().unreflect(m)
                .asType(MethodType.methodType(boolean.class, Object.class, int.class, int.class, int.class));
    }

    public static boolean onScreenKeyPressedPre(Object screen, int key, int scan, int mods) {
        try {
            MethodHandle mh = onScreenKeyPressedPre;
            if (mh == null) {
                mh = forgeScreenHooks("onScreenKeyPressedPre");
                onScreenKeyPressedPre = mh;
            }
            return (boolean) mh.invokeExact(screen, key, scan, mods);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onScreenKeyPressedPost(Object screen, int key, int scan, int mods) {
        try {
            MethodHandle mh = onScreenKeyPressedPost;
            if (mh == null) {
                mh = forgeScreenHooks("onScreenKeyPressedPost");
                onScreenKeyPressedPost = mh;
            }
            return (boolean) mh.invokeExact(screen, key, scan, mods);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onScreenKeyReleasedPre(Object screen, int key, int scan, int mods) {
        try {
            MethodHandle mh = onScreenKeyReleasedPre;
            if (mh == null) {
                mh = forgeScreenHooks("onScreenKeyReleasedPre");
                onScreenKeyReleasedPre = mh;
            }
            return (boolean) mh.invokeExact(screen, key, scan, mods);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onScreenKeyReleasedPost(Object screen, int key, int scan, int mods) {
        try {
            MethodHandle mh = onScreenKeyReleasedPost;
            if (mh == null) {
                mh = forgeScreenHooks("onScreenKeyReleasedPost");
                onScreenKeyReleasedPost = mh;
            }
            return (boolean) mh.invokeExact(screen, key, scan, mods);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onKeyInput(int key, int scan, int action, int mods) {
        try {
            MethodHandle mh = onKeyInput;
            if (mh == null) {
                mh = forgeHooks("onKeyInput", void.class, int.class, int.class, int.class, int.class);
                onKeyInput = mh;
            }
            mh.invokeExact(key, scan, action, mods);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean keyMappingIsActiveAndMatches(KeyMapping mapping, InputConstants.Key key) {
        try {
            MethodHandle mh = keyMappingIsActiveAndMatches;
            if (mh == null) {
                Class<?> ext = Class.forName("net.minecraftforge.client.extensions.IForgeKeyMapping");
                Method m = ext.getMethod("isActiveAndMatches", InputConstants.Key.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Object.class, InputConstants.Key.class));
                keyMappingIsActiveAndMatches = mh;
            }
            return (boolean) mh.invokeExact((Object) mapping, key);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static volatile java.lang.reflect.Field tooltipStackField;
    private static volatile MethodHandle onRenderTooltipPre;
    private static volatile MethodHandle preIsCanceled;
    private static volatile MethodHandle preGetFont;
    private static volatile MethodHandle preGetX;
    private static volatile MethodHandle preGetY;
    private static volatile MethodHandle onRenderTooltipColor;
    private static volatile MethodHandle colorGetBackgroundStart;
    private static volatile MethodHandle colorGetBackgroundEnd;
    private static volatile MethodHandle colorGetBorderStart;
    private static volatile MethodHandle colorGetBorderEnd;
    private static volatile MethodHandle renderTooltipBackground;

    private static java.lang.reflect.Field tooltipStackFieldRef() throws Exception {
        java.lang.reflect.Field f = tooltipStackField;
        if (f == null) {
            f = net.minecraft.client.gui.GuiGraphics.class.getDeclaredField("tooltipStack");
            f.setAccessible(true);
            tooltipStackField = f;
        }
        return f;
    }

    private static Object tooltipStack(Object graphics) {
        try {
            Object value = tooltipStackFieldRef().get(graphics);
            return value != null ? value : net.minecraft.world.item.ItemStack.EMPTY;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object swapTooltipStack(Object graphics, Object newStack) {
        try {
            java.lang.reflect.Field f = tooltipStackFieldRef();
            Object previous = f.get(graphics);
            if (previous == null) {
                previous = net.minecraft.world.item.ItemStack.EMPTY;
            }
            f.set(graphics, newStack);
            return previous;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object onRenderTooltipPre(Object graphics, int x, int y, int screenWidth, int screenHeight,
                                            java.util.List<?> components, Object fallbackFont, Object positioner) {
        try {
            MethodHandle mh = onRenderTooltipPre;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> gg = net.minecraft.client.gui.GuiGraphics.class;
                Class<?> font = net.minecraft.client.gui.Font.class;
                Class<?> pos = net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner.class;
                Method m = hooks.getMethod("onRenderTooltipPre",
                        net.minecraft.world.item.ItemStack.class, gg, int.class, int.class, int.class, int.class,
                        java.util.List.class, font, pos);
                mh = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(
                        Object.class, net.minecraft.world.item.ItemStack.class, Object.class,
                        int.class, int.class, int.class, int.class, java.util.List.class, Object.class, Object.class));
                onRenderTooltipPre = mh;
            }
            net.minecraft.world.item.ItemStack stack =
                    (net.minecraft.world.item.ItemStack) tooltipStack(graphics);
            return mh.invokeExact(stack, graphics, x, y, screenWidth, screenHeight, components, fallbackFont, positioner);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static Object eventCall(MethodHandle mh, Object event) {
        try {
            return mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean tooltipPreCanceled(Object event) {
        try {
            MethodHandle mh = preIsCanceled;
            if (mh == null) {
                Method m = event.getClass().getMethod("isCanceled");
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Object.class));
                preIsCanceled = mh;
            }
            return (boolean) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object tooltipPreFont(Object event) {
        try {
            MethodHandle mh = preGetFont;
            if (mh == null) {
                Method m = event.getClass().getMethod("getFont");
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                preGetFont = mh;
            }
            return (Object) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static int tooltipPreX(Object event) {
        try {
            MethodHandle mh = preGetX;
            if (mh == null) {
                Method m = event.getClass().getMethod("getX");
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(int.class, Object.class));
                preGetX = mh;
            }
            return (int) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static int tooltipPreY(Object event) {
        try {
            MethodHandle mh = preGetY;
            if (mh == null) {
                Method m = event.getClass().getMethod("getY");
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(int.class, Object.class));
                preGetY = mh;
            }
            return (int) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderTooltipColorBackground(Object graphics, int x, int y, int width, int height,
                                                    int blitOffset, Object preEvent, java.util.List<?> components) {
        try {
            net.minecraft.world.item.ItemStack stack =
                    (net.minecraft.world.item.ItemStack) tooltipStack(graphics);
            MethodHandle color = onRenderTooltipColor;
            if (color == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> gg = net.minecraft.client.gui.GuiGraphics.class;
                Class<?> font = net.minecraft.client.gui.Font.class;
                Method m = hooks.getMethod("onRenderTooltipColor",
                        net.minecraft.world.item.ItemStack.class, gg, int.class, int.class, font, java.util.List.class);
                color = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(
                        Object.class, net.minecraft.world.item.ItemStack.class, Object.class,
                        int.class, int.class, Object.class, java.util.List.class));
                onRenderTooltipColor = color;
            }
            Object colorEvent = color.invokeExact(stack, graphics, x, y, tooltipPreFont(preEvent), components);
            MethodHandle bg = colorGetBackgroundStart;
            if (bg == null) {
                Class<?> ev = colorEvent.getClass();
                bg = MethodHandles.publicLookup().unreflect(ev.getMethod("getBackgroundStart"))
                        .asType(MethodType.methodType(int.class, Object.class));
                colorGetBackgroundStart = bg;
                colorGetBackgroundEnd = MethodHandles.publicLookup().unreflect(ev.getMethod("getBackgroundEnd"))
                        .asType(MethodType.methodType(int.class, Object.class));
                colorGetBorderStart = MethodHandles.publicLookup().unreflect(ev.getMethod("getBorderStart"))
                        .asType(MethodType.methodType(int.class, Object.class));
                colorGetBorderEnd = MethodHandles.publicLookup().unreflect(ev.getMethod("getBorderEnd"))
                        .asType(MethodType.methodType(int.class, Object.class));
            }
            int bgStart = (int) bg.invokeExact(colorEvent);
            int bgEnd = (int) colorGetBackgroundEnd.invokeExact(colorEvent);
            int borderStart = (int) colorGetBorderStart.invokeExact(colorEvent);
            int borderEnd = (int) colorGetBorderEnd.invokeExact(colorEvent);
            MethodHandle render = renderTooltipBackground;
            if (render == null) {
                Class<?> util = net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil.class;
                Class<?> gg = net.minecraft.client.gui.GuiGraphics.class;
                Method m = util.getMethod("renderTooltipBackground",
                        gg, int.class, int.class, int.class, int.class, int.class,
                        int.class, int.class, int.class, int.class);
                render = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(
                        void.class, Object.class, int.class, int.class, int.class, int.class, int.class,
                        int.class, int.class, int.class, int.class));
                renderTooltipBackground = render;
            }
            render.invokeExact(graphics, x, y, width, height, blitOffset, bgStart, bgEnd, borderStart, borderEnd);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 group 5: HumanoidArmorLayer hooks ----

    private record ArmorMethodKey(Class<?> cls, String name) {}

    private static final java.util.Map<ArmorMethodKey, java.lang.reflect.Method> armorMethodCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static java.lang.reflect.Method findArmorMethod(Class<?> cls, String name, Class<?>... params) {
        Class<?> c = cls;
        while (c != null) {
            try {
                java.lang.reflect.Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                c = c.getSuperclass();
            } catch (Exception e) {
                throw unwrap(e);
            }
        }
        throw new IllegalStateException("HumanoidArmorLayer method not found: " + name);
    }

    private static Object invokeArmorMethod(Object layer, String name, Object... args) {
        try {
            ArmorMethodKey key = new ArmorMethodKey(layer.getClass(), name);
            java.lang.reflect.Method m = armorMethodCache.get(key);
            if (m == null) {
                try {
                    m = lookupArmorMethod(layer.getClass(), name);
                } catch (Exception e) {
                    throw unwrap(e);
                }
                armorMethodCache.put(key, m);
            }
            try {
                return m.invoke(layer, args);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw ite.getCause() != null ? ite.getCause() : ite;
            }
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static java.lang.reflect.Method lookupArmorMethod(Class<?> cls, String name) throws Exception {
        if ("getArmorModelHook".equals(name)) {
            return findArmorMethod(cls, name,
                    net.minecraft.world.entity.LivingEntity.class,
                    net.minecraft.world.item.ItemStack.class,
                    net.minecraft.world.entity.EquipmentSlot.class,
                    net.minecraft.client.model.HumanoidModel.class);
        }
        if ("getArmorResource".equals(name)) {
            return findArmorMethod(cls, name,
                    net.minecraft.world.entity.Entity.class,
                    net.minecraft.world.item.ItemStack.class,
                    net.minecraft.world.entity.EquipmentSlot.class,
                    String.class);
        }
        if ("renderModel".equals(name)) {
            return findArmorMethod(cls, name,
                    com.mojang.blaze3d.vertex.PoseStack.class,
                    net.minecraft.client.renderer.MultiBufferSource.class,
                    int.class,
                    net.minecraft.world.item.ArmorItem.class,
                    net.minecraft.client.model.Model.class,
                    boolean.class,
                    float.class, float.class, float.class,
                    net.minecraft.resources.ResourceLocation.class);
        }
        if ("renderTrim".equals(name)) {
            return findArmorMethod(cls, name,
                    net.minecraft.world.item.ArmorMaterial.class,
                    com.mojang.blaze3d.vertex.PoseStack.class,
                    net.minecraft.client.renderer.MultiBufferSource.class,
                    int.class,
                    net.minecraft.world.item.armortrim.ArmorTrim.class,
                    net.minecraft.client.model.Model.class,
                    boolean.class);
        }
        if ("renderGlint".equals(name)) {
            return findArmorMethod(cls, name,
                    com.mojang.blaze3d.vertex.PoseStack.class,
                    net.minecraft.client.renderer.MultiBufferSource.class,
                    int.class,
                    net.minecraft.client.model.Model.class);
        }
        throw new IllegalArgumentException("Unknown HumanoidArmorLayer hook: " + name);
    }

    public static Object getArmorModelHook(Object layer, Object entity, net.minecraft.world.item.ItemStack stack,
                                           Object slot, Object model) {
        try {
            return invokeArmorMethod(layer, "getArmorModelHook", entity, stack, slot, model);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static net.minecraft.resources.ResourceLocation getArmorResource(Object layer, Object entity,
                                                                           net.minecraft.world.item.ItemStack stack,
                                                                           Object slot, String type) {
        try {
            return (net.minecraft.resources.ResourceLocation)
                    invokeArmorMethod(layer, "getArmorResource", entity, stack, slot, type);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderArmorModel(Object layer, com.mojang.blaze3d.vertex.PoseStack ps,
                                        net.minecraft.client.renderer.MultiBufferSource buffer, int light,
                                        net.minecraft.world.item.ArmorItem item, Object model, boolean inner,
                                        float r, float g, float b,
                                        net.minecraft.resources.ResourceLocation texture) {
        try {
            invokeArmorMethod(layer, "renderModel", ps, buffer, light, item, model, inner, r, g, b, texture);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderArmorTrim(Object layer, net.minecraft.world.item.ArmorMaterial material,
                                       com.mojang.blaze3d.vertex.PoseStack ps,
                                       net.minecraft.client.renderer.MultiBufferSource buffer, int light,
                                       net.minecraft.world.item.armortrim.ArmorTrim trim, Object model, boolean inner) {
        try {
            invokeArmorMethod(layer, "renderTrim", material, ps, buffer, light, trim, model, inner);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderArmorGlint(Object layer, com.mojang.blaze3d.vertex.PoseStack ps,
                                        net.minecraft.client.renderer.MultiBufferSource buffer, int light,
                                        Object model) {
        try {
            invokeArmorMethod(layer, "renderGlint", ps, buffer, light, model);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 group 4: ItemRenderer hooks ----

    private static volatile MethodHandle handleCameraTransforms;

    private static volatile Method bakedGetRenderPasses;
    private static volatile Method bakedGetRenderTypes;

    public static java.util.List<?> bakedModelRenderPasses(Object model,
                                                          net.minecraft.world.item.ItemStack stack,
                                                          boolean fabulous) {
        try {
            Method m = bakedGetRenderPasses;
            if (m == null) {
                Class<?> iface = Class.forName("net.minecraftforge.client.extensions.IForgeBakedModel");
                m = iface.getMethod("getRenderPasses", net.minecraft.world.item.ItemStack.class, boolean.class);
                bakedGetRenderPasses = m;
            }
            return (java.util.List<?>) m.invoke(model, stack, fabulous);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static java.util.List<?> bakedModelRenderTypes(Object model,
                                                         net.minecraft.world.item.ItemStack stack,
                                                         boolean fabulous) {
        try {
            Method m = bakedGetRenderTypes;
            if (m == null) {
                Class<?> iface = Class.forName("net.minecraftforge.client.extensions.IForgeBakedModel");
                m = iface.getMethod("getRenderTypes", net.minecraft.world.item.ItemStack.class, boolean.class);
                bakedGetRenderTypes = m;
            }
            return (java.util.List<?>) m.invoke(model, stack, fabulous);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object handleCameraTransforms(com.mojang.blaze3d.vertex.PoseStack poseStack,
                                                Object model, Object displayContext, boolean leftHand) {
        try {
            MethodHandle mh = handleCameraTransforms;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> baked = net.minecraft.client.resources.model.BakedModel.class;
                Method m = hooks.getMethod("handleCameraTransforms",
                        com.mojang.blaze3d.vertex.PoseStack.class, baked,
                        net.minecraft.world.item.ItemDisplayContext.class, boolean.class);
                mh = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(
                        Object.class, com.mojang.blaze3d.vertex.PoseStack.class, Object.class,
                        net.minecraft.world.item.ItemDisplayContext.class, boolean.class));
                handleCameraTransforms = mh;
            }
            return (Object) mh.invokeExact(poseStack, model,
                    (net.minecraft.world.item.ItemDisplayContext) displayContext, leftHand);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderCustomItem(net.minecraft.world.item.ItemStack stack,
                                        net.minecraft.world.item.ItemDisplayContext displayContext,
                                        com.mojang.blaze3d.vertex.PoseStack poseStack,
                                        net.minecraft.client.renderer.MultiBufferSource buffer,
                                        int light, int overlay) {
        try {
            Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientItemExtensions");
            Method of = extCls.getMethod("of", net.minecraft.world.item.ItemStack.class);
            Object extensions = of.invoke(null, stack);
            Method getRenderer = extCls.getMethod("getCustomRenderer");
            net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer renderer =
                    (net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer) getRenderer.invoke(extensions);
            renderer.renderByItem(stack, displayContext, poseStack, buffer, light, overlay);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 item 09: TitleScreen hooks ----

    public static void renderTitleMainMenu(Object titleScreen, Object graphics, net.minecraft.client.gui.Font font,
                                           int width, int height, int alpha) {
        try {
            Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
            Method m = hooks.getMethod("renderMainMenu",
                    net.minecraft.client.gui.screens.TitleScreen.class,
                    net.minecraft.client.gui.GuiGraphics.class,
                    net.minecraft.client.gui.Font.class, int.class, int.class, int.class);
            m.invoke(null, titleScreen, graphics, font, width, height, alpha);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderTitleBranding(net.minecraft.client.gui.GuiGraphics graphics,
                                           net.minecraft.client.gui.Font font, int width, int height, int color) {
        try {
            Class<?> bc = Class.forName("net.minecraftforge.internal.BrandingControl");
            java.util.function.BiConsumer<Integer, String> lines = (line, brd) ->
                    graphics.drawString(font, brd, 2, height - (10 + line * (font.lineHeight + 1)), color);
            bc.getMethod("forEachLine", boolean.class, boolean.class, java.util.function.BiConsumer.class)
                    .invoke(null, true, true, lines);
            java.util.function.BiConsumer<Integer, String> above = (line, brd) ->
                    graphics.drawString(font, brd, width - font.width(brd),
                            height - (10 + (line + 1) * (font.lineHeight + 1)), color);
            bc.getMethod("forEachAboveCopyrightLine", java.util.function.BiConsumer.class)
                    .invoke(null, above);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderTitleUpdateIndicator(Object titleScreen, Object graphics,
                                                 int mouseX, int mouseY, float partialTick) {
        try {
            java.lang.reflect.Field f = net.minecraft.client.gui.screens.TitleScreen.class
                    .getDeclaredField("modUpdateNotification");
            f.setAccessible(true);
            Object indicator = f.get(titleScreen);
            if (indicator == null) {
                return;
            }
            Method m = null;
            for (Method cand : indicator.getClass().getMethods()) {
                Class<?>[] ps = cand.getParameterTypes();
                if (ps.length == 4 && ps[0] == net.minecraft.client.gui.GuiGraphics.class
                        && ps[1] == int.class && ps[2] == int.class && ps[3] == float.class
                        && cand.getReturnType() == void.class) {
                    m = cand;
                    break;
                }
            }
            if (m == null) {
                throw new NoSuchMethodException("TitleScreenModUpdateIndicator render(GuiGraphics,int,int,float) not found");
            }
            m.invoke(indicator, graphics, mouseX, mouseY, partialTick);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 item 13: EffectRenderingInventoryScreen hooks ----

    private static volatile MethodHandle onScreenPotionSize;
    private static volatile MethodHandle potionSizeCanceled;
    private static volatile MethodHandle potionSizeCompact;
    private static volatile MethodHandle potionSizeOffset;
    private static volatile MethodHandle shouldRenderEffect;
    private static volatile MethodHandle shouldRenderEffectMh;

    public static Object onScreenPotionSize(Object screen, int availableSpace, boolean compact, int offset) {
        try {
            MethodHandle mh = onScreenPotionSize;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("onScreenPotionSize",
                        net.minecraft.client.gui.screens.Screen.class, int.class, boolean.class, int.class);
                mh = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(
                        Object.class, Object.class, int.class, boolean.class, int.class));
                onScreenPotionSize = mh;
            }
            return (Object) mh.invokeExact(screen, availableSpace, compact, offset);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean potionSizeCanceled(Object event) {
        try {
            MethodHandle mh = potionSizeCanceled;
            if (mh == null) {
                mh = MethodHandles.publicLookup().unreflect(event.getClass().getMethod("isCanceled"))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                potionSizeCanceled = mh;
            }
            return (boolean) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean potionSizeCompact(Object event) {
        try {
            MethodHandle mh = potionSizeCompact;
            if (mh == null) {
                mh = MethodHandles.publicLookup().unreflect(event.getClass().getMethod("isCompact"))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                potionSizeCompact = mh;
            }
            return (boolean) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static int potionSizeOffset(Object event) {
        try {
            MethodHandle mh = potionSizeOffset;
            if (mh == null) {
                mh = MethodHandles.publicLookup().unreflect(event.getClass().getMethod("getHorizontalOffset"))
                        .asType(MethodType.methodType(int.class, Object.class));
                potionSizeOffset = mh;
            }
            return (int) mh.invokeExact(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean shouldRenderEffect(net.minecraft.world.effect.MobEffectInstance instance) {
        try {
            MethodHandle mh = shouldRenderEffectMh;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("shouldRenderEffect", net.minecraft.world.effect.MobEffectInstance.class);
                mh = MethodHandles.publicLookup().unreflect(m).asType(
                        MethodType.methodType(boolean.class, net.minecraft.world.effect.MobEffectInstance.class));
                shouldRenderEffectMh = mh;
            }
            return (boolean) mh.invokeExact(instance);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 item 23: FishingHookRenderer ToolAction hook ----

    private static volatile Object fishingRodCastAction;
    private static volatile Method canPerformActionMethod;

    public static boolean canPerformFishingRodCast(net.minecraft.world.item.ItemStack stack) {
        try {
            Object action = fishingRodCastAction;
            if (action == null) {
                Class<?> toolActions = Class.forName("net.minecraftforge.common.ToolActions");
                action = toolActions.getField("FISHING_ROD_CAST").get(null);
                fishingRodCastAction = action;
            }
            Method m = canPerformActionMethod;
            if (m == null) {
                Class<?> toolAction = Class.forName("net.minecraftforge.common.ToolAction");
                Class<?> forgeItem = Class.forName("net.minecraftforge.common.extensions.IForgeItem");
                m = forgeItem.getMethod("canPerformAction",
                        net.minecraft.world.item.ItemStack.class, toolAction);
                canPerformActionMethod = m;
            }
            return (boolean) m.invoke(stack.getItem(), stack, action);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 item 06: Minecraft.setScreen hooks ----

    private static volatile Method forgeHooksClearGuiLayers;
    private static volatile Method forgeBusPost;
    private static volatile Object forgeEventBus;
    private static volatile java.lang.reflect.Constructor<?> openingCtor;
    private static volatile java.lang.reflect.Constructor<?> closingCtor;

    private static Object eventBus() throws Exception {
        Object bus = forgeEventBus;
        if (bus == null) {
            bus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
            forgeEventBus = bus;
        }
        return bus;
    }

    private static boolean postForgeEvent(Object event) throws Exception {
        Method post = forgeBusPost;
        if (post == null) {
            post = Class.forName("net.minecraftforge.eventbus.api.IEventBus")
                    .getMethod("post", Class.forName("net.minecraftforge.eventbus.api.Event"));
            forgeBusPost = post;
        }
        return (boolean) post.invoke(eventBus(), event);
    }

    public static void clearGuiLayers(Object minecraft) {
        try {
            Method m = forgeHooksClearGuiLayers;
            if (m == null) {
                m = Class.forName("net.minecraftforge.client.ForgeHooksClient")
                        .getMethod("clearGuiLayers", net.minecraft.client.Minecraft.class);
                forgeHooksClearGuiLayers = m;
            }
            m.invoke(null, minecraft);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object postScreenOpening(Object oldScreen, Object newScreen) {
        try {
            java.lang.reflect.Constructor<?> ctor = openingCtor;
            if (ctor == null) {
                ctor = Class.forName("net.minecraftforge.client.event.ScreenEvent$Opening")
                        .getDeclaredConstructor(net.minecraft.client.gui.screens.Screen.class,
                                net.minecraft.client.gui.screens.Screen.class);
                ctor.setAccessible(true);
                openingCtor = ctor;
            }
            Object event = ctor.newInstance(oldScreen, newScreen);
            postForgeEvent(event);
            return event;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean screenEventCanceled(Object event) {
        try {
            return (boolean) event.getClass().getMethod("isCanceled").invoke(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object screenOpeningNewScreen(Object event) {
        try {
            return event.getClass().getMethod("getNewScreen").invoke(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void postScreenClosing(Object screen) {
        try {
            java.lang.reflect.Constructor<?> ctor = closingCtor;
            if (ctor == null) {
                ctor = Class.forName("net.minecraftforge.client.event.ScreenEvent$Closing")
                        .getDeclaredConstructor(net.minecraft.client.gui.screens.Screen.class);
                ctor.setAccessible(true);
                closingCtor = ctor;
            }
            postForgeEvent(ctor.newInstance(screen));
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // ---- Task 22 item 15: WorldOpenFlows hooks ----

    public static void readAdditionalLevelSaveData(Object access) {
        try {
            Method m = access.getClass().getMethod("readAdditionalLevelSaveData");
            m.invoke(access);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasConfirmedExperimentalWarning(Object worldData) {
        try {
            Method m = worldData.getClass().getMethod("hasConfirmedExperimentalWarning");
            return (boolean) m.invoke(worldData);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void createWorldConfirmationScreen(Runnable callback) {
        try {
            Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
            Method m = hooks.getMethod("createWorldConfirmationScreen", Runnable.class);
            m.invoke(null, callback);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void invokeDoLoadLevelConfirm(Object flows, Object screen, String levelId,
                                                boolean safeMode, boolean confirmExperimental) {
        try {
            Method m = flows.getClass().getDeclaredMethod("doLoadLevel",
                    net.minecraft.client.gui.screens.Screen.class, String.class,
                    boolean.class, boolean.class, boolean.class);
            m.setAccessible(true);
            m.invoke(flows, screen, levelId, safeMode, false, confirmExperimental);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
