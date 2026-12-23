package seupidao;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.math.BigDecimal;

public class Menu extends Screen {
    private final Minerador bot;
    private TextFieldWidget meta, preco, veio;
    private String erro = "";

    Menu(Minerador bot) {
        super(Text.literal("Minerador"));
        this.bot = bot;
    }

    // 10k = 10 mil, 1,5kk = 1,5 milhao, 2kkk = 2 bilhoes
    static long ler(String texto) {
        String t = texto.trim().toLowerCase().replace(',', '.');
        long vezes = 1;
        while (t.endsWith("k")) {
            t = t.substring(0, t.length() - 1);
            vezes = Math.multiplyExact(vezes, 1000L);
        }
        long valor = new BigDecimal(t).multiply(BigDecimal.valueOf(vezes)).longValueExact();
        if (valor <= 0) throw new NumberFormatException();
        return valor;
    }

    @Override
    protected void init() {
        int x = width / 2 - 75;
        meta = campo(x, 50, bot.meta);
        preco = campo(x, 90, bot.preco);
        veio = campo(x, 130, Integer.toString(bot.veioMinimo));
        addDrawableChild(ButtonWidget.builder(Text.literal("Salvar"), b -> salvar()).dimensions(x, 165, 150, 20).build());
    }

    private TextFieldWidget campo(int x, int y, String valor) {
        TextFieldWidget c = new TextFieldWidget(textRenderer, x, y, 150, 18, Text.empty());
        c.setMaxLength(20);
        c.setText(valor);
        return addDrawableChild(c);
    }

    private void salvar() {
        try {
            ler(meta.getText());
            ler(preco.getText());
            int minimo = Integer.parseInt(veio.getText().trim());
            bot.salvarConfig(meta.getText().trim(), preco.getText().trim(), minimo);
            close();
        } catch (NumberFormatException | ArithmeticException e) {
            erro = "Valor invalido. Exemplos: 500, 100k, 2kk";
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int x = width / 2 - 75;
        ctx.drawTextWithShadow(textRenderer, "Meta do turno", x, 39, 0xFFFFFF);
        ctx.drawTextWithShadow(textRenderer, "Preco do diamante", x, 79, 0xFFFFFF);
        ctx.drawTextWithShadow(textRenderer, "Veio escondido: minimo", x, 119, 0xFFFFFF);
        ctx.drawTextWithShadow(textRenderer, erro, x, 190, 0xFF5555);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
