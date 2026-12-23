package seupidao;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

public class Minerador implements ClientModInitializer {
    private boolean ligado = false;

    @Override
    public void onInitializeClient() {
        KeyBinding tecla = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Ligar/desligar minerador", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "Seupidao"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            // sem o Baritone, os comandos "#" iriam parar no chat publico
            if (!FabricLoader.getInstance().isModLoaded("baritone")) return;
            if (mc.player == null || mc.world == null) { ligado = false; return; }
            while (tecla.wasPressed()) {
                if (ligado) parar(mc, "Desligado");
                else ligar(mc);
            }
            if (ligado) vigiar(mc);
        });
    }

    private void ligar(MinecraftClient mc) {
        ligado = true;
        comando(mc, "#allowSprint true");
        comando(mc, "#allowParkour false");
        comando(mc, "#avoidance true");
        comando(mc, "#maxFallHeightNoWater 3");
        comando(mc, "#mine diamond_ore deepslate_diamond_ore");
    }

    private void vigiar(MinecraftClient mc) {
        var p = mc.player;
        boolean temOutroJogador = mc.world.getPlayers().stream().anyMatch(o -> o != p);
        if (temOutroJogador) sair(mc, "Jogador por perto");
        else if (p.getHealth() <= 10) sair(mc, "Vida baixa");
        else if (!p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) sair(mc, "Sem totem na outra mao");
        else if (p.getHungerManager().getFoodLevel() <= 8) parar(mc, "Com fome, coma algo");
        else if (p.getInventory().getEmptySlot() == -1) parar(mc, "Inventario cheio");
    }

    private void comando(MinecraftClient mc, String texto) {
        mc.player.networkHandler.sendChatMessage(texto);
    }

    private void parar(MinecraftClient mc, String motivo) {
        ligado = false;
        comando(mc, "#stop");
        mc.player.sendMessage(Text.literal("[Minerador] " + motivo), false);
    }

    private void sair(MinecraftClient mc, String motivo) {
        parar(mc, motivo);
        mc.getNetworkHandler().getConnection().disconnect(Text.literal("[Minerador] " + motivo));
    }
}
