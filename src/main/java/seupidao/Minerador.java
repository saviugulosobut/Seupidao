package seupidao;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Minerador implements ClientModInitializer {
    private static final String MINERAR = "#mine diamond_ore deepslate_diamond_ore";

    private boolean ligado = false;

    // turno de trabalho
    private int meta = 100000;
    private int preco = 500;
    private int ganhos = 0;
    private int diamantesAntes = 0;

    // fuga de lava
    private final Deque<BlockPos> seguros = new ArrayDeque<>();
    private BlockPos fuga = null;
    private int tempoFuga = 0;
    private int sustos = 0;

    // nariz de diamante (so vale enquanto o jogo esta aberto)
    private final Map<ChunkPos, Integer> achados = new HashMap<>();
    private final Set<ChunkPos> visitados = new HashSet<>();
    private BlockPos exploracao = null;
    private int semDiamante = 0;
    private int semTotem = 0;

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
        carregarConfig(mc);
        ligado = true;
        ganhos = 0;
        sustos = 0;
        semDiamante = 0;
        semTotem = 0;
        fuga = null;
        exploracao = null;
        seguros.clear();
        diamantesAntes = mc.player.getInventory().count(Items.DIAMOND);
        comando(mc, "#allowSprint true");
        comando(mc, "#allowParkour false");
        comando(mc, "#avoidance true");
        comando(mc, "#maxFallHeightNoWater 3");
        comando(mc, "#allowDownward false");
        comando(mc, MINERAR);
        avisar(mc, "Meta do turno: " + meta);
    }

    private void vigiar(MinecraftClient mc) {
        var p = mc.player;
        boolean temOutroJogador = mc.world.getPlayers().stream().anyMatch(o -> o != p);
        if (temOutroJogador) sair(mc, "Jogador por perto");
        else if (p.getHealth() <= 10) sair(mc, "Vida baixa");
        else if (semTotem > 40) sair(mc, "Sem totem na outra mao");
        else if (p.getHungerManager().getFoodLevel() <= 8) parar(mc, "Com fome, coma algo");
        else if (p.getInventory().getEmptySlot() == -1) parar(mc, "Inventario cheio");
        if (!ligado) return;

        // da 2 segundos pro autototem repor
        semTotem = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) ? 0 : semTotem + 1;

        contar(mc);
        if (!ligado) return;
        lava(mc);
        if (ligado && fuga == null) nariz(mc);
    }

    private void contar(MinecraftClient mc) {
        int agora = mc.player.getInventory().count(Items.DIAMOND);
        if (agora > diamantesAntes) {
            int novos = agora - diamantesAntes;
            ganhos += novos * preco;
            achados.merge(mc.player.getChunkPos(), novos, Integer::sum);
            semDiamante = 0;
            avisar(mc, "Turno: " + ganhos + " / " + meta);
        }
        diamantesAntes = agora;
        if (ganhos >= meta) {
            mc.player.playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            parar(mc, "Meta batida: " + ganhos);
        }
    }

    // lava com ar em volta = lava que pode escorrer ou que da pra cair dentro
    private boolean lavaPerto(MinecraftClient mc, BlockPos centro) {
        for (BlockPos b : BlockPos.iterate(centro.add(-3, -2, -3), centro.add(3, 3, 3))) {
            if (!mc.world.getFluidState(b).isIn(FluidTags.LAVA)) continue;
            for (Direction d : Direction.values()) {
                if (mc.world.getBlockState(b.offset(d)).isAir()) return true;
            }
        }
        return false;
    }

    private void lava(MinecraftClient mc) {
        BlockPos pos = mc.player.getBlockPos();
        if (fuga != null) {
            if (pos.getSquaredDistance(fuga) <= 4) {
                fuga = null;
                comando(mc, MINERAR);
            } else if (++tempoFuga > 400) {
                parar(mc, "Nao consegui fugir da lava, assuma o controle");
            }
            return;
        }
        if (lavaPerto(mc, pos)) {
            if (++sustos > 3 || seguros.isEmpty()) {
                parar(mc, "Muita lava aqui, mude de lugar");
                return;
            }
            fuga = seguros.peekFirst();
            tempoFuga = 0;
            seguros.clear();
            exploracao = null;
            comando(mc, "#stop");
            comando(mc, "#goto " + fuga.getX() + " " + fuga.getY() + " " + fuga.getZ());
            avisar(mc, "Lava! Voltando");
        } else if (mc.player.age % 20 == 0 && mc.player.isOnGround()) {
            seguros.addLast(pos.toImmutable());
            if (seguros.size() > 10) seguros.removeFirst();
        }
    }

    // sem diamante ha 5 minutos: vai pra uma area nova, perto das que renderam
    private void nariz(MinecraftClient mc) {
        ChunkPos aqui = mc.player.getChunkPos();
        visitados.add(aqui);
        if (exploracao != null) {
            BlockPos pos = mc.player.getBlockPos();
            if (Math.abs(pos.getX() - exploracao.getX()) + Math.abs(pos.getZ() - exploracao.getZ()) < 8
                    || ++semDiamante > 2400) {
                exploracao = null;
                semDiamante = 0;
                comando(mc, "#stop");
                comando(mc, MINERAR);
            }
            return;
        }
        if (++semDiamante < 6000) return;

        ChunkPos melhor = null;
        double nota = -Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkPos c = new ChunkPos(aqui.x + dx * 5, aqui.z + dz * 5);
                if (c.equals(aqui)) continue;
                double n = Math.random();
                if (visitados.contains(c)) n -= 100;
                for (var e : achados.entrySet()) {
                    double dist = Math.hypot(e.getKey().x - c.x, e.getKey().z - c.z);
                    n += e.getValue() / (1 + dist);
                }
                if (n > nota) { nota = n; melhor = c; }
            }
        }
        exploracao = new BlockPos(melhor.getStartX() + 8, -58, melhor.getStartZ() + 8);
        visitados.add(melhor);
        semDiamante = 0;
        comando(mc, "#stop");
        comando(mc, "#goto " + exploracao.getX() + " -58 " + exploracao.getZ());
        avisar(mc, "Area fraca, indo pra outra");
    }

    private void carregarConfig(MinecraftClient mc) {
        Path arquivo = FabricLoader.getInstance().getConfigDir().resolve("seupidao.properties");
        try {
            if (!Files.exists(arquivo)) Files.writeString(arquivo, "meta=100000\npreco=500\n");
            Properties cfg = new Properties();
            try (var leitor = Files.newBufferedReader(arquivo)) { cfg.load(leitor); }
            meta = Integer.parseInt(cfg.getProperty("meta", "100000").trim());
            preco = Integer.parseInt(cfg.getProperty("preco", "500").trim());
        } catch (IOException | NumberFormatException e) {
            avisar(mc, "Config com erro, usando meta " + meta);
        }
    }

    private void avisar(MinecraftClient mc, String texto) {
        mc.player.sendMessage(Text.literal("[Minerador] " + texto), true);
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
