package seupidao;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Minerador implements ClientModInitializer {
    private boolean ligado = false;

    // configuracao (menu na tecla J)
    String meta = "100k";
    String preco = "500";
    int veioMinimo = 5;

    private long ganhos = 0;
    private int diamantesAntes = 0;
    private int semTotem = 0;

    // alvo atual
    private BlockPos alvo = null;
    private int tempoAlvo = 0;
    private int espera = 0;
    private final Set<BlockPos> ignorados = new HashSet<>();

    // fuga de lava
    private final Deque<BlockPos> seguros = new ArrayDeque<>();
    private BlockPos fuga = null;
    private int tempoFuga = 0;
    private int sustos = 0;

    // nariz de diamante
    private final Map<ChunkPos, Integer> achados = new HashMap<>();
    private final Set<ChunkPos> visitados = new HashSet<>();
    private BlockPos exploracao = null;
    private int tempoExploracao = 0;

    @Override
    public void onInitializeClient() {
        carregarConfig();
        KeyBinding tecla = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Ligar/desligar minerador", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "Seupidao"));
        KeyBinding menu = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Menu do minerador", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "Seupidao"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            // sem o Baritone, os comandos "#" iriam parar no chat publico
            if (!FabricLoader.getInstance().isModLoaded("baritone")) return;
            if (mc.player == null || mc.world == null) { ligado = false; return; }
            while (menu.wasPressed()) mc.setScreen(new Menu(this));
            while (tecla.wasPressed()) {
                if (ligado) parar(mc, "Desligado");
                else ligar(mc);
            }
            if (ligado) vigiar(mc);
        });
    }

    private void ligar(MinecraftClient mc) {
        ligado = true;
        ganhos = 0;
        sustos = 0;
        semTotem = 0;
        espera = 0;
        alvo = null;
        fuga = null;
        exploracao = null;
        seguros.clear();
        ignorados.clear();
        diamantesAntes = mc.player.getInventory().count(Items.DIAMOND);
        comando(mc, "#allowSprint true");
        comando(mc, "#allowParkour false");
        comando(mc, "#avoidance true");
        comando(mc, "#maxFallHeightNoWater 3");
        comando(mc, "#allowDownward false");
        avisar(mc, "Meta do turno: " + meta);
    }

    private void vigiar(MinecraftClient mc) {
        var p = mc.player;
        semTotem = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) ? 0 : semTotem + 1;

        if (mc.world.getPlayers().stream().anyMatch(o -> o != p)) sair(mc, "Jogador por perto");
        else if (p.getHealth() <= 10) sair(mc, "Vida baixa");
        else if (semTotem > 40) sair(mc, "Sem totem na outra mao");
        else if (p.getHungerManager().getFoodLevel() <= 8) parar(mc, "Com fome, coma algo");
        else if (p.getInventory().getEmptySlot() == -1) parar(mc, "Inventario cheio");
        if (!ligado) return;

        contar(mc);
        if (!ligado) return;
        lava(mc);
        if (ligado && fuga == null) minerar(mc);
    }

    private void contar(MinecraftClient mc) {
        int agora = mc.player.getInventory().count(Items.DIAMOND);
        if (agora > diamantesAntes) {
            int novos = agora - diamantesAntes;
            ganhos += novos * Menu.ler(preco);
            achados.merge(mc.player.getChunkPos(), novos, Integer::sum);
            avisar(mc, "Turno: " + ganhos + " / " + meta);
        }
        diamantesAntes = agora;
        if (ganhos >= Menu.ler(meta)) {
            mc.player.playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            parar(mc, "Meta batida: " + ganhos);
        }
    }

    private boolean minerio(BlockState s) {
        return s.isOf(Blocks.DIAMOND_ORE) || s.isOf(Blocks.DEEPSLATE_DIAMOND_ORE);
    }

    private void minerar(MinecraftClient mc) {
        BlockPos pos = mc.player.getBlockPos();
        if (alvo != null) {
            tempoAlvo++;
            boolean chegou = pos.getSquaredDistance(alvo) <= 2 && !minerio(mc.world.getBlockState(alvo));
            if (chegou || tempoAlvo > 1200) {
                ignorados.add(alvo);
                alvo = null;
                espera = 20;
                comando(mc, "#stop");
            }
            return;
        }
        if (exploracao != null) {
            boolean chegou = Math.abs(pos.getX() - exploracao.getX()) + Math.abs(pos.getZ() - exploracao.getZ()) < 8;
            if (chegou || ++tempoExploracao > 2400) {
                exploracao = null;
                comando(mc, "#stop");
            }
        }
        if (--espera > 0) return;
        espera = 100;
        visitados.add(mc.player.getChunkPos());

        BlockPos achado = procurar(mc);
        if (achado != null) {
            alvo = achado;
            tempoAlvo = 0;
            exploracao = null;
            comando(mc, "#stop");
            comando(mc, "#goto " + alvo.getX() + " " + alvo.getY() + " " + alvo.getZ());
        } else if (exploracao == null) {
            explorar(mc);
        }
    }

    // veio exposto vale sempre; veio escondido so se for grande
    private BlockPos procurar(MinecraftClient mc) {
        BlockPos eu = mc.player.getBlockPos();
        Set<BlockPos> vistos = new HashSet<>();
        BlockPos melhor = null;
        double menor = Double.MAX_VALUE;
        BlockPos de = new BlockPos(eu.getX() - 32, -63, eu.getZ() - 32);
        BlockPos ate = new BlockPos(eu.getX() + 32, 16, eu.getZ() + 32);
        for (BlockPos b : BlockPos.iterate(de, ate)) {
            if (!minerio(mc.world.getBlockState(b)) || vistos.contains(b)) continue;

            List<BlockPos> veio = new ArrayList<>();
            Deque<BlockPos> fila = new ArrayDeque<>();
            fila.add(b.toImmutable());
            vistos.add(b.toImmutable());
            boolean exposto = false;
            while (!fila.isEmpty()) {
                BlockPos atual = fila.poll();
                veio.add(atual);
                for (Direction d : Direction.values()) {
                    if (mc.world.getBlockState(atual.offset(d)).isAir()) exposto = true;
                }
                for (BlockPos v : BlockPos.iterate(atual.add(-1, -1, -1), atual.add(1, 1, 1))) {
                    if (minerio(mc.world.getBlockState(v)) && !vistos.contains(v)) {
                        vistos.add(v.toImmutable());
                        fila.add(v.toImmutable());
                    }
                }
            }
            if (!exposto && veio.size() < veioMinimo) continue;

            for (BlockPos o : veio) {
                double dist = eu.getSquaredDistance(o);
                if (dist < menor && !ignorados.contains(o) && !lavaPerto(mc, o)) {
                    menor = dist;
                    melhor = o;
                }
            }
        }
        return melhor;
    }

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
                espera = 0;
                comando(mc, "#stop");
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
            if (alvo != null) ignorados.add(alvo);
            alvo = null;
            exploracao = null;
            fuga = seguros.peekFirst();
            tempoFuga = 0;
            seguros.clear();
            comando(mc, "#stop");
            comando(mc, "#goto " + fuga.getX() + " " + fuga.getY() + " " + fuga.getZ());
            avisar(mc, "Lava! Voltando");
        } else if (mc.player.age % 20 == 0 && mc.player.isOnGround()) {
            seguros.addLast(pos.toImmutable());
            if (seguros.size() > 10) seguros.removeFirst();
        }
    }

    // nada que valha a pena por perto: vai pra outra area
    private void explorar(MinecraftClient mc) {
        ChunkPos aqui = mc.player.getChunkPos();
        ChunkPos melhor = null;
        double nota = -Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                ChunkPos c = new ChunkPos(aqui.x + dx * 4, aqui.z + dz * 4);
                double n = Math.random();
                if (visitados.contains(c)) n -= 100;
                for (var e : achados.entrySet()) {
                    n += e.getValue() / (1 + Math.hypot(e.getKey().x - c.x, e.getKey().z - c.z));
                }
                if (n > nota) { nota = n; melhor = c; }
            }
        }
        visitados.add(melhor);
        exploracao = new BlockPos(melhor.getStartX() + 8, -58, melhor.getStartZ() + 8);
        tempoExploracao = 0;
        comando(mc, "#goto " + exploracao.getX() + " -58 " + exploracao.getZ());
        avisar(mc, "Procurando em outra area");
    }

    private Path arquivo() {
        return FabricLoader.getInstance().getConfigDir().resolve("seupidao.properties");
    }

    private void carregarConfig() {
        if (!Files.exists(arquivo())) return;
        try (var leitor = Files.newBufferedReader(arquivo())) {
            Properties cfg = new Properties();
            cfg.load(leitor);
            String m = cfg.getProperty("meta", meta);
            String p = cfg.getProperty("preco", preco);
            Menu.ler(m);
            Menu.ler(p);
            meta = m;
            preco = p;
            veioMinimo = Integer.parseInt(cfg.getProperty("veio", "5").trim());
        } catch (IOException | NumberFormatException | ArithmeticException e) {
            System.err.println("[Minerador] config com erro: " + e);
        }
    }

    void salvarConfig(String novaMeta, String novoPreco, int novoVeio) {
        meta = novaMeta;
        preco = novoPreco;
        veioMinimo = novoVeio;
        try {
            Files.writeString(arquivo(), "meta=" + meta + "\npreco=" + preco + "\nveio=" + veioMinimo + "\n");
        } catch (IOException e) {
            System.err.println("[Minerador] nao salvou a config: " + e);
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
