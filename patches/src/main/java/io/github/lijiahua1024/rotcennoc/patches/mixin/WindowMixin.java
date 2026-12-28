package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.platform.DisplayData;
import com.mojang.blaze3d.platform.ScreenManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.platform.WindowEventHandler;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;
import org.lwjgl.glfw.GLFW;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Hand-written D8 conflict patch for {@code com.mojang.blaze3d.platform.Window#<init>}:
 * keeps vanilla {@code GLFW.glfwCreateWindow} intact so window/render mixins (e.g. Sodium,
 * Embeddium, Iris) inject cleanly, while invoking Forge's {@link ImmediateWindowHandler#positionWindow}
 * hook immediately after window handle assignment (matching Forge's Window.java.patch under
 * Artynis's no-early-window mode where {@code setupMinecraftWindow} delegates directly to
 * {@code GLFW.glfwCreateWindow}).
 */
@Mixin(Window.class)
public abstract class WindowMixin {
    @Shadow private int x;
    @Shadow private int y;
    @Shadow private int windowedX;
    @Shadow private int windowedY;
    @Shadow private int width;
    @Shadow private int height;
    @Shadow private int windowedWidth;
    @Shadow private int windowedHeight;

    @Inject(
            method = "<init>",
            at = @At(
                    value = "FIELD",
                    target = "Lcom/mojang/blaze3d/platform/Window;window:J",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$positionWindowHook(
            WindowEventHandler eventHandler,
            ScreenManager screenManager,
            DisplayData displayData,
            String preferredFullscreenVideoMode,
            String title,
            CallbackInfo ci
    ) {
        ImmediateWindowHandler.positionWindow(
                Optional.ofNullable(screenManager.getMonitor(GLFW.glfwGetPrimaryMonitor())),
                w -> this.width = this.windowedWidth = w,
                h -> this.height = this.windowedHeight = h,
                x -> this.windowedX = this.x = x,
                y -> this.windowedY = this.y = y
        );
    }
}
