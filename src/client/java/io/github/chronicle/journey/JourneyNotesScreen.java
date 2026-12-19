package io.github.chronicle.journey;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ScrollableTextWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/** Displays the destination notes already revealed by the server's chart. */
final class JourneyNotesScreen extends Screen {
    private static final int PAPER = 0xfff3e8cd;
    private static final int MUTED = 0xffb9c5bd;
    private static final int ROW = 20;

    private final Screen parent;
    private final List<Entry> entries;
    private int selected;
    private int offset;

    JourneyNotesScreen(Screen parent, List<JourneyUi.Node> nodes) {
        super(Text.literal("Destination notes"));
        this.parent = parent;
        this.entries = nodes.stream().flatMap(node -> node.notes().stream().map(note -> new Entry(node.label(), note))).toList();
    }

    @Override protected void init() {
        int left = left();
        int top = top();
        int sidebar = sidebar();
        int rows = visibleRows();
        int maximum = Math.max(0, entries.size() - rows);
        offset = Math.clamp(offset, 0, maximum);
        for (int row = 0; row < rows && offset + row < entries.size(); row++) {
            int index = offset + row;
            Entry entry = entries.get(index);
            String title = entry.note().title();
            int labelWidth = sidebar - 8;
            String label = textRenderer.getWidth(title) <= labelWidth
                    ? title : textRenderer.trimToWidth(title, labelWidth - textRenderer.getWidth("…")) + "…";
            var item = button(label, left + 10, top + 36 + row * ROW, sidebar, () -> {
                selected = index;
                clearAndInit();
            });
            item.setTooltip(Tooltip.of(Text.literal(entry.destination() + "\n" + title)));
            if (selected == index) item.setMessage(item.getMessage().copy().formatted(Formatting.GOLD));
        }
        int bottom = top + panelHeight() - 28;
        if (!entries.isEmpty()) {
            Entry entry = entries.get(selected);
            int x = left + sidebar + 26;
            int detailWidth = left + panelWidth() - x - 10;
            int bodyY = kindY(entry, detailWidth) + 10;
            addDrawableChild(new ScrollableTextWidget(x - 4, bodyY, detailWidth + 4, Math.max(12, bottom - bodyY - 5),
                    Text.literal(entry.note().text()), textRenderer) {
                @Override protected void drawBox(DrawContext context) {}
            }.textColor(PAPER));
        }
        if (maximum > 0) {
            button("Up", left + 10, bottom, sidebar / 2 - 2, () -> scroll(-rows)).active = offset > 0;
            button("Down", left + 10 + sidebar / 2 + 2, bottom, sidebar - sidebar / 2 - 2, () -> scroll(rows)).active = offset < maximum;
        }
        button("Back to chart", left + panelWidth() - 108, bottom, 98, this::close);
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int left = left();
        int top = top();
        int right = left + panelWidth();
        int bottom = top + panelHeight();
        context.fill(left, top, right, bottom, 0xee1a2224);
        context.fill(left, top + 28, right, top + 29, 0xff64716a);
        context.drawTextWithShadow(textRenderer, title, left + 10, top + 11, PAPER);
        if (entries.isEmpty()) {
            context.drawTextWithShadow(textRenderer, "The crew has uncovered no destination notes yet.", left + 10, top + 41, MUTED);
        } else {
            int x = left + sidebar() + 26;
            int detailWidth = right - x - 10;
            context.fill(x - 9, top + 36, x - 8, bottom - 30, 0xff64716a);
            Entry entry = entries.get(selected);
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(entry.destination(), detailWidth), x, top + 37, MUTED);
            int y = top + 51;
            for (var line : textRenderer.wrapLines(Text.literal(entry.note().title()), detailWidth)) {
                context.drawTextWithShadow(textRenderer, line, x, y, PAPER);
                y += 11;
            }
            context.drawTextWithShadow(textRenderer, entry.note().kind(), x, y + 2, 0xffefc785);
        }
        super.render(context, mouseX, mouseY, delta);
    }

    private int kindY(Entry entry, int detailWidth) {
        return top() + 53 + 11 * textRenderer.wrapLines(Text.literal(entry.note().title()), detailWidth).size();
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX >= left() && mouseX <= left() + sidebar() + 10 && verticalAmount != 0
                && entries.size() > visibleRows()) {
            scroll(verticalAmount < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void scroll(int step) {
        offset = Math.clamp(offset + step, 0, Math.max(0, entries.size() - visibleRows()));
        clearAndInit();
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(Text.literal(label), ignored -> action.run())
                .dimensions(x, y, width, 18).build());
    }

    private int visibleRows() { return Math.max(1, (panelHeight() - 66) / ROW); }
    private int panelWidth() { return Math.min(780, width - 18); }
    private int panelHeight() { return Math.min(400, height - 16); }
    private int left() { return (width - panelWidth()) / 2; }
    private int top() { return (height - panelHeight()) / 2; }
    private int sidebar() { return Math.clamp(panelWidth() / 3, 86, 220); }

    @Override public void tick() { if (client != null && client.player == null) client.setScreen(null); }
    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }

    private record Entry(String destination, JourneyUi.ChartNote note) {}
}
