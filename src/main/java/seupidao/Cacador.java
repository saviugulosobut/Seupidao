package seupidao;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.entity.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

public class Cacador implements ClientModInitializer {
    private static final int PASSO = 160;

    private boolean ligado = false;
    private final List<BlockPos> achadas = new ArrayList<>();

    // busca em espiral quadrada a partir de onde ligou
    private int x, z, direcao, lado, andados, tempo;

    @Override
    public void onInitializeClient() {
        KeyBinding tecla = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Ligar/desligar cacador de bases", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "Seupidao"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            // sem o Baritone, os comandos "#" iriam parar no chat publico
            if (!FabricLoader.getInstance().isModLoaded("baritone")) return;
            if (mc.player == null || mc.world == null) { ligado = false; return; }
            while (tecla.wasPressed()) {
                if (ligado) parar(mc, "Desligado");
                else ligar(mc);
            }
            if (ligado) procurar(mc);
        });
    }

    private void ligar(MinecraftClient mc) {
        ligado = true;
        x = mc.player.getBlockX();
        z = mc.player.getBlockZ();
        direcao = 0;
        lado = 1;
        andados = 0;
        comando(mc, "#allowBreak false");
        comando(mc, "#allowPlace false");
        comando(mc, "#allowSprint true");
        comando(mc, "#maxFallHeightNoWater 3");
        proximoPonto(mc);
    }

    private void procurar(MinecraftClient mc) {
        var p = mc.player;
        if (mc.world.getPlayers().stream().anyMatch(o -> o != p)) { sair(mc, "Jogador por perto"); return; }
        if (p.getHealth() <= 10) { sair(mc, "Vida baixa"); return; }
        if (p.getHungerManager().getFoodLevel() <= 8) { parar(mc, "Com fome, coma algo"); return; }

        if (p.age % 40 == 0) olharChunks(mc);

        boolean chegou = Math.abs(p.getBlockX() - x) + Math.abs(p.getBlockZ() - z) < 16;
        if (chegou || ++tempo > 2400) {
            comando(mc, "#stop");
            proximoPonto(mc);
        }
    }

    private void proximoPonto(MinecraftClient mc) {
        if (direcao == 0) x += PASSO;
        else if (direcao == 1) z += PASSO;
        else if (direcao == 2) x -= PASSO;
        else z -= PASSO;
        if (++andados >= lado) {
            andados = 0;
            direcao = (direcao + 1) % 4;
            if (direcao % 2 == 0) lado++;
        }
        tempo = 0;
        comando(mc, "#goto " + x + " " + z);
    }

    private void olharChunks(MinecraftClient mc) {
        ChunkPos eu = mc.player.getChunkPos();
        int raio = mc.options.getViewDistance().getValue();
        for (int dx = -raio; dx <= raio; dx++) {
            for (int dz = -raio; dz <= raio; dz++) {
                WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(eu.x + dx, eu.z + dz);
                if (chunk != null) avaliar(mc, chunk);
            }
        }
    }

    // da pontos pro que jogador usa; vila e masmorra quase nao pontuam
    private void avaliar(MinecraftClient mc, WorldChunk chunk) {
        double pontos = 0;
        int baus = 0;
        boolean deJogador = false;
        BlockPos onde = null;
        for (BlockEntity b : chunk.getBlockEntities().values()) {
            if (b instanceof ShulkerBoxBlockEntity || b instanceof EnderChestBlockEntity) {
                pontos += 5;
                deJogador = true;
            } else if (b instanceof BeaconBlockEntity) {
                pontos += 10;
                deJogador = true;
            } else if (b instanceof HopperBlockEntity) {
                pontos += 3;
                deJogador = true;
            } else if (b instanceof ChestBlockEntity) {
                pontos += 1;
                baus++;
            } else if (b instanceof AbstractFurnaceBlockEntity || b instanceof BrewingStandBlockEntity) {
                pontos += 1;
            } else if (b instanceof MobSpawnerBlockEntity) {
                pontos -= 5;
                continue;
            } else {
                continue;
            }
            onde = b.getPos();
        }
        if (onde == null || pontos < 10 || !(deJogador || baus >= 8)) return;
        for (BlockPos antiga : achadas) {
            if (antiga.getSquaredDistance(onde) < 100 * 100) return;
        }
        achadas.add(onde);
        anotar(mc, onde, pontos);
    }

    private void anotar(MinecraftClient mc, BlockPos onde, double pontos) {
        String linha = "x=" + onde.getX() + " y=" + onde.getY() + " z=" + onde.getZ() + " pontos=" + (int) pontos;
        mc.player.sendMessage(Text.literal("[Cacador] Possivel base: " + linha), false);
        mc.player.playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        Path arquivo = FabricLoader.getInstance().getConfigDir().resolve("bases.txt");
        try {
            Files.writeString(arquivo, linha + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[Cacador] nao salvou: " + e);
        }
    }

    private void comando(MinecraftClient mc, String texto) {
        mc.player.networkHandler.sendChatMessage(texto);
    }

    private void parar(MinecraftClient mc, String motivo) {
        ligado = false;
        comando(mc, "#stop");
        comando(mc, "#allowBreak true");
        comando(mc, "#allowPlace true");
        mc.player.sendMessage(Text.literal("[Cacador] " + motivo), false);
    }

    private void sair(MinecraftClient mc, String motivo) {
        parar(mc, motivo);
        mc.getNetworkHandler().getConnection().disconnect(Text.literal("[Cacador] " + motivo));
    }
}
