package io.github.chronicle.journey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Server-projected crew chart. The client never invents hidden places or departure authority. */
final class JourneyChartScreen extends Screen {
    private static final int TIMEOUT_TICKS = 200;
    private static final int COMPACT_TABS = 28;
    private static final int PAPER = 0xfff3e8cd;
    private static final int MUTED = 0xffb9c5bd;
    private static final int OCHRE = 0xffefc785;
    private static final int MINT = 0xffa9d8bd;
    private static final int RUST = 0xffffad98;
    private static final int DETAIL_SECTION = 70;
    private static final int DETAIL_ROW = 13;

    private JourneyUi.Chart state;
    private List<SupplyLine> supplyLines;
    private boolean chartTab = true;
    private boolean pending;
    private boolean timedOut;
    private int pendingTicks = -1;
    private int loadingTicks;
    private int detailPage;
    private boolean boardingFocus;

    JourneyChartScreen(JourneyUi.Chart state) {
        super(Text.literal("Navigation table"));
        this.state = state;
        supplyLines = supplyLines(state);
        boardingFocus = state.reviewing();
    }

    void update(JourneyUi.Chart updated) {
        if (!updated.token().equals(state.token())) return;
        state = updated;
        supplyLines = supplyLines(updated);
        pending = false;
        pendingTicks = -1;
        timedOut = false;
        boardingFocus = updated.reviewing();
        if (!boardingFocus) detailPage = 0;
        clearAndInit();
    }

    @Override protected void init() {
        boolean compact = compact();
        int panelLeft = compact ? 9 : Math.max(12, (width - Math.min(1140, width - 24)) / 2);
        int panelWidth = compact ? width - 18 : Math.min(1140, width - 24);
        int header = headerHeight();
        int bodyTop = panelTop() + header;
        int chartWidth = compact ? panelWidth : Math.max(260, panelWidth * 3 / 5);
        int detailsLeft = panelLeft + (compact ? 0 : chartWidth);
        int detailsWidth = compact ? panelWidth : panelWidth - chartWidth;

        if (hasNotes()) {
            button("Notes", width / 2 - 30, panelTop() + (header - 20) / 2, 60,
                    () -> { if (!pending) client.setScreen(new JourneyNotesScreen(this, state.nodes())); }).active = !pending;
        }
        if (compact) {
            button("Chart", panelLeft + 8, bodyTop + 4, 62, () -> { chartTab = true; clearAndInit(); });
            button("Passage", panelLeft + 74, bodyTop + 4, 72, () -> { chartTab = false; clearAndInit(); });
            bodyTop += COMPACT_TABS;
        }
        if (!compact || chartTab) addMapButtons(panelLeft, bodyTop, chartWidth, bodyHeight(bodyTop));
        if (!compact || !chartTab) {
            int detailHeight = bodyHeight(bodyTop);
            if (boardingFocus) {
                detailPage = firstCrewPage(detailHeight);
                boardingFocus = false;
            }
            detailPage = Math.clamp(detailPage, 0, pageCount(detailHeight) - 1);
            addDetailButtons(detailsLeft, bodyTop, detailsWidth, detailHeight);
        }
    }

    private void addMapButtons(int left, int top, int mapWidth, int mapHeight) {
        for (JourneyUi.Node node : state.nodes()) {
            int x = markerX(left, mapWidth, node) - 42;
            int y = markerY(top, mapHeight, node) - 9;
            String route = routeTo(node.id());
            ButtonWidget button = button(node.visited() ? "✓ " + node.label() : node.label(), x, y, 84, () -> select(route));
            button.active = route != null && !pending;
            String dock = node.id().equals(state.dock()) ? "Current dock" : node.visited() ? "Visited" : "";
            if (!dock.isEmpty() || !button.getMessage().getString().endsWith(node.label())) {
                button.setTooltip(Tooltip.of(Text.literal(node.label() + (dock.isEmpty() ? "" : "\n" + dock))));
            }
        }
    }

    private void addDetailButtons(int left, int top, int detailWidth, int detailHeight) {
        ButtonWidget refresh = button("Refresh", left + detailWidth - 68, top + 7, 58,
                () -> send(JourneyUi.Action.REFRESH, ""));
        refresh.active = !pending;
        int actionY = top + detailHeight - 28;
        if (state.reviewing()) {
            button("Back", left + 10, actionY, 62, () -> send(JourneyUi.Action.BACK, ""));
        }
        String label = state.canContinue() ? "Continue voyage" : state.reviewing() ? "Confirm departure"
                : state.loadingDock() ? "Loading dock…" : state.canLoadDock() ? "Load dock" : "Review departure";
        if (state.reviewing() && !state.ashore().isEmpty()) label += " - Leave " + state.ashore().size() + " ashore";
        ButtonWidget review = button(label, left + (state.reviewing() ? 77 : 10), actionY,
                detailWidth - (state.reviewing() ? 87 : 20), () -> send(state.canContinue() ? JourneyUi.Action.CONTINUE
                        : state.reviewing() ? JourneyUi.Action.CONFIRM : state.canLoadDock() ? JourneyUi.Action.LOAD_DOCK : JourneyUi.Action.REVIEW,
                        state.selected()));
        review.active = (state.canReview() || state.canContinue() || state.canLoadDock()) && !pending
                && state.selected() != null && !state.selected().isBlank();

        int pages = pageCount(detailHeight);
        if (pages > 1) {
            ButtonWidget previous = button("<", left + detailWidth - 116, top + 7, 22, () -> { detailPage--; clearAndInit(); });
            previous.active = detailPage > 0;
            ButtonWidget next = button(">", left + detailWidth - 92, top + 7, 22, () -> { detailPage++; clearAndInit(); });
            next.active = detailPage + 1 < pages;
        }
    }

    private ButtonWidget button(String label, int x, int y, int buttonWidth, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(Text.literal(textRenderer.trimToWidth(label, Math.max(1, buttonWidth - 8))),
                ignored -> action.run()).dimensions(x, y, Math.max(1, buttonWidth), 20).build());
    }

    private void select(String route) {
        if (route != null) {
            if (compact()) chartTab = false;
            send(JourneyUi.Action.SELECT, route);
        }
    }

    private void send(JourneyUi.Action action, String value) {
        if (pending) return;
        pending = true;
        pendingTicks = 0;
        timedOut = false;
        JourneyClient.send(action, state.token(), value == null ? "" : value);
    }

    private String routeTo(String node) {
        List<JourneyUi.Edge> matches = state.edges().stream().filter(edge -> edge.from().equals(state.dock()) && edge.to().equals(node)).toList();
        if (matches.isEmpty()) return null;
        for (int index = 0; index < matches.size(); index++) {
            if (matches.get(index).id().equals(state.selected())) return matches.get((index + 1) % matches.size()).id();
        }
        return matches.getFirst().id();
    }

    @Override public void tick() {
        super.tick();
        if (pending && ++pendingTicks >= TIMEOUT_TICKS) {
            pending = false;
            pendingTicks = -1;
            timedOut = true;
            clearAndInit();
        }
        if (!state.loadingDock()) loadingTicks = 0;
        else if (!pending && ++loadingTicks >= 20) {
            loadingTicks = 0;
            send(JourneyUi.Action.REFRESH, "");
        }
        if (client != null && client.player == null) close();
    }

    @Override public void close() {
        if (!pending) client.setScreen(null);
    }

    @Override public boolean shouldPause() { return false; }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int left = compact() ? 9 : Math.max(12, (width - Math.min(1140, width - 24)) / 2);
        int panelWidth = compact() ? width - 18 : Math.min(1140, width - 24);
        int top = panelTop();
        int header = headerHeight();
        int bodyTop = top + header;
        int chartWidth = compact() ? panelWidth : Math.max(260, panelWidth * 3 / 5);
        int detailsLeft = left + (compact() ? 0 : chartWidth);
        int detailsWidth = compact() ? panelWidth : panelWidth - chartWidth;
        int tabsHeight = compact() ? COMPACT_TABS : 0;
        int bodyHeight = bodyHeight(bodyTop + tabsHeight);

        context.fill(left, top, left + panelWidth, top + header + bodyHeight + tabsHeight, 0xee1a2224);
        border(context, left, top, panelWidth, header + bodyHeight + tabsHeight, 0xff64716a);
        int titleY = top + (compact() ? 12 : 17);
        context.drawTextWithShadow(textRenderer, title, left + 16, titleY, PAPER);
        String ship = state.vessel() + (state.dock().isBlank() ? "" : " - " + nodeLabel(state.dock()));
        String dockLabel = textRenderer.trimToWidth(ship, Math.max(1, hasNotes() ? panelWidth / 2 - 54 : panelWidth / 3));
        context.drawTextWithShadow(textRenderer, dockLabel, left + panelWidth - 16 - textRenderer.getWidth(dockLabel), titleY, MUTED);
        context.fill(left, top + header - 1, left + panelWidth, top + header, 0xff34474a);

        if (compact()) {
            context.fill(left, bodyTop + COMPACT_TABS - 1, left + panelWidth, bodyTop + COMPACT_TABS, 0xff34474a);
            bodyTop += COMPACT_TABS;
            bodyHeight = bodyHeight(bodyTop);
        }
        if (!compact() || chartTab) renderChart(context, left, bodyTop, chartWidth, bodyHeight);
        if (!compact() || !chartTab) renderDetails(context, detailsLeft, bodyTop, detailsWidth, bodyHeight);
        super.render(context, mouseX, mouseY, delta);
    }

    private void renderChart(DrawContext context, int left, int top, int chartWidth, int chartHeight) {
        context.fill(left, top, left + chartWidth, top + chartHeight, 0xff152d34);
        for (int x = left + 12; x < left + chartWidth; x += 22) for (int y = top + 12; y < top + chartHeight; y += 22)
            context.fill(x, y, x + 1, y + 1, 0x4475928b);
        border(context, left + 8, top + 8, chartWidth - 16, chartHeight - 16, 0x66739691);
        context.drawTextWithShadow(textRenderer, Text.literal("KNOWN PASSAGES"), left + 18, top + 16, 0xffc5d3c7);
        Map<String, JourneyUi.Node> nodes = new HashMap<>();
        for (JourneyUi.Node node : state.nodes()) nodes.put(node.id(), node);
        for (JourneyUi.Edge edge : state.edges()) {
            JourneyUi.Node from = nodes.get(edge.from()), to = nodes.get(edge.to());
            if (from == null || to == null) continue;
            int x1 = markerX(left, chartWidth, from), y1 = markerY(top, chartHeight, from);
            int x2 = markerX(left, chartWidth, to), y2 = markerY(top, chartHeight, to);
            int color = edge.id().equals(state.selected()) ? OCHRE : 0xff78918e;
            line(context, x1, y1, x2, y2, color);
        }
        for (JourneyUi.Node node : state.nodes()) {
            int x = markerX(left, chartWidth, node), y = markerY(top, chartHeight, node);
            boolean current = node.id().equals(state.dock());
            boolean chosen = state.edges().stream().anyMatch(edge -> edge.id().equals(state.selected()) && edge.to().equals(node.id()));
            context.fill(x - 5, y - 5, x + 6, y + 6, chosen ? OCHRE : current ? MINT : 0xff203b3d);
            border(context, x - 5, y - 5, 11, 11, chosen ? OCHRE : current ? MINT : 0xffb2c7af);
        }
        context.drawTextWithShadow(textRenderer, Text.literal("✓ Visited"), left + 18, top + chartHeight - 20, MINT);
        context.drawTextWithShadow(textRenderer, Text.literal("Selected passage"), left + 80, top + chartHeight - 20, OCHRE);
    }

    private void renderDetails(DrawContext context, int left, int top, int detailWidth, int detailHeight) {
        context.fill(left, top, left + detailWidth, top + detailHeight, 0xff1c272b);
        if (!compact()) context.fill(left, top, left + 1, top + detailHeight, 0xff45595a);
        int x = left + 14, y = top + 11;
        JourneyUi.Edge route = selectedRoute();
        String destination = route == null ? "Choose a passage" : nodeLabel(route.to());
        context.drawTextWithShadow(textRenderer, Text.literal(state.reviewing() ? "CONFIRM PASSAGE" : "PASSAGE"), x, y, 0xffcad1bf);
        context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(destination, detailWidth - 28)), x, y + 14, PAPER);
        String metadata = route == null ? "" : "Distance " + route.distance();
        if (route != null && !route.danger().isEmpty()) metadata += " · " + route.danger() + " danger";
        int metadataX = left + detailWidth - 14 - textRenderer.getWidth(metadata);
        String origin = textRenderer.trimToWidth("From " + nodeLabel(state.dock()), Math.max(0, metadataX - x - 6));
        context.drawTextWithShadow(textRenderer, Text.literal(origin), x, y + 25, MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal(metadata), metadataX, y + 25, MUTED);
        String notice = pending ? "Waiting for the campaign server..." : timedOut ? "No response. Refresh the table and review again." : state.notice();
        var noticeLines = textRenderer.wrapLines(Text.literal(notice), detailWidth - 28);
        for (int line = 0; line < Math.min(2, noticeLines.size()); line++) {
            context.drawTextWithShadow(textRenderer, noticeLines.get(line), x, y + 38 + line * 10, state.canReview() ? MINT : RUST);
        }
        int rows = contentRows(top, detailHeight);
        int supplies = supplyPages(detailHeight);
        int conditions = conditionPages(detailHeight);
        int section = top + DETAIL_SECTION;
        rule(context, left + 14, section, detailWidth - 28);
        int row = section + DETAIL_ROW;
        if (detailPage < supplies) {
            renderSupplies(context, x, row, detailWidth - 28, rows, supplies);
        } else if (detailPage < supplies + conditions) {
            int page = detailPage - supplies;
            context.drawTextWithShadow(textRenderer, Text.literal(pageLabel("Ship condition", page, conditions)), x, row, 0xffcad1bf);
            if (state.condition().isEmpty()) context.drawTextWithShadow(textRenderer, Text.literal("No component checks to display."), x, row + 13, MUTED);
            int from = page * rows;
            for (int index = from; index < Math.min(state.condition().size(), from + rows); index++) {
                var condition = state.condition().get(index);
                row += DETAIL_ROW;
                int color = condition.ready() ? MINT : RUST;
                String integrity = condition.percent() + "% / min " + condition.minimumPercent() + "%";
                int valueX = left + detailWidth - 14 - textRenderer.getWidth(integrity);
                context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(condition.label(), Math.max(1, valueX - x - 8)),
                        x, row, color);
                context.drawTextWithShadow(textRenderer, integrity, valueX, row, color);
            }
        } else {
            int page = detailPage - supplies - conditions;
            List<CrewRow> crew = crew();
            int crewPages = crewPages(detailHeight);
            context.drawTextWithShadow(textRenderer, Text.literal(pageLabel("Boarding", page, crewPages)), x, row, 0xffcad1bf);
            int from = page * rows;
            for (int index = from; index < Math.min(crew.size(), from + rows); index++) {
                CrewRow member = crew.get(index);
                row += DETAIL_ROW;
                String where = detailWidth < 175 ? (member.where().equals("Aboard") ? "On" : "Ashore") : member.where();
                context.drawTextWithShadow(textRenderer, Text.literal(where + " - " + textRenderer.trimToWidth(member.name(), detailWidth - 76)), x, row,
                        member.where().equals("Aboard") ? MINT : RUST);
            }
            if (crew.isEmpty()) context.drawTextWithShadow(textRenderer, Text.literal("No eligible crew."), x, row + 13, RUST);
        }
    }

    private void renderSupplies(DrawContext context, int left, int header, int tableWidth, int rows, int pages) {
        String title = pageLabel("Supplies", detailPage, pages);
        if (supplyLines.isEmpty()) {
            context.drawTextWithShadow(textRenderer, title, left, header, PAPER);
            context.drawTextWithShadow(textRenderer, "No supplies quoted.", left, header + DETAIL_ROW, MUTED);
            return;
        }

        int right = left + tableWidth;
        int aboardWidth = textRenderer.getWidth("Aboard");
        int costWidth = textRenderer.getWidth("Cost");
        int afterWidth = textRenderer.getWidth("After");
        for (var supply : supplyLines) {
            aboardWidth = Math.max(aboardWidth, textRenderer.getWidth(supply.aboard()));
            costWidth = Math.max(costWidth, textRenderer.getWidth(supply.cost()));
            afterWidth = Math.max(afterWidth, textRenderer.getWidth(supply.after()));
        }
        int costEnd = right - afterWidth - 20;
        int aboardEnd = costEnd - costWidth - 20;
        int labelEnd = aboardEnd - aboardWidth - 20;
        int from = detailPage * rows;
        int until = Math.min(supplyLines.size(), from + rows);
        int bottom = header + 10 + (until - from) * DETAIL_ROW;
        context.fill(left, header - 3, right, header + 10, 0xff293a3e);
        for (int index = from; index < until; index++) {
            int y = header + (index - from + 1) * DETAIL_ROW;
            if ((index - from) % 2 == 0) context.fill(left, y - 3, right, y + 10, 0xff223034);
        }
        for (int divider : new int[]{labelEnd, aboardEnd, costEnd}) {
            context.fill(divider, header - 3, divider + 1, bottom, 0xff34474a);
        }
        rule(context, left, header + 9, tableWidth);
        context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(title, labelEnd - left - 12), left + 6, header, PAPER);
        drawAmount(context, "Aboard", aboardEnd, header, MUTED);
        drawAmount(context, "Cost", costEnd, header, MUTED);
        drawAmount(context, "After", right, header, MUTED);

        for (int index = from; index < until; index++) {
            var supply = supplyLines.get(index);
            int y = header + (index - from + 1) * DETAIL_ROW;
            boolean debit = supply.aboard().isEmpty();
            if (debit) {
                int background = (index - from) % 2 == 0 ? 0xff223034 : 0xff1c272b;
                context.fill(left, y - 3, right, y + 10, background);
                context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(supply.label(), tableWidth - 18), left + 12, y, MUTED);
                continue;
            }
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(supply.label(), Math.max(1, labelEnd - left - 12)), left + 6, y, PAPER);
            drawAmount(context, supply.aboard(), aboardEnd, y, PAPER);
            drawAmount(context, supply.cost(), costEnd, y, OCHRE);
            drawAmount(context, supply.after(), right, y, supply.shortage() ? RUST : MINT);
        }
    }

    private void drawAmount(DrawContext context, String value, int right, int y, int color) {
        context.drawTextWithShadow(textRenderer, value, right - 6 - textRenderer.getWidth(value), y, color);
    }

    private JourneyUi.Edge selectedRoute() {
        return state.edges().stream().filter(edge -> edge.id().equals(state.selected())).findFirst().orElse(null);
    }

    private String nodeLabel(String id) {
        return state.nodes().stream().filter(node -> node.id().equals(id)).map(JourneyUi.Node::label).findFirst().orElse(id);
    }

    private String itemLabel(String id) {
        try {
            Item item = Registries.ITEM.get(Identifier.of(id));
            if (item != null && item != net.minecraft.item.Items.AIR) return item.getName().getString();
        } catch (IllegalArgumentException ignored) {
            // A stale server item ID remains visible through the stable fallback.
        }
        int separator = id.indexOf(':');
        String fallback = separator >= 0 ? id.substring(separator + 1) : id;
        return fallback.replace('_', ' ');
    }

    private List<SupplyLine> supplyLines(JourneyUi.Chart chart) {
        var lines = new ArrayList<SupplyLine>();
        for (var supply : chart.supplies()) {
            String item = supply.item();
            String label = VesselSupplies.isFoodPool(item) ? "Food (saturation)" : itemLabel(item);
            boolean shortage = supply.remaining() < 0;
            String remaining = shortage ? "-" + VesselSupplies.formatAmount(item, -supply.remaining())
                    : VesselSupplies.formatAmount(item, supply.remaining());
            lines.add(new SupplyLine(label, VesselSupplies.formatAmount(item, supply.aboard()),
                    VesselSupplies.formatAmount(item, supply.cost()), remaining, shortage));
            for (var food : supply.food()) {
                lines.add(new SupplyLine("Spend " + food.count() + " × " + itemLabel(food.item()), "", "", "", false));
            }
        }
        return List.copyOf(lines);
    }

    private int contentRows(int top, int detailHeight) {
        int sectionRows = (actionY(top, detailHeight) - (top + DETAIL_SECTION + DETAIL_ROW + 9)) / DETAIL_ROW;
        return Math.max(1, Math.min(12, sectionRows));
    }

    private int supplyPages(int detailHeight) {
        return pages(supplyLines.size(), contentRows(0, detailHeight));
    }

    private int conditionPages(int detailHeight) {
        return pages(state.condition().size(), contentRows(0, detailHeight));
    }

    private int crewPages(int detailHeight) {
        return pages(crew().size(), contentRows(0, detailHeight));
    }

    private int firstCrewPage(int detailHeight) { return supplyPages(detailHeight) + conditionPages(detailHeight); }
    private int pageCount(int detailHeight) { return firstCrewPage(detailHeight) + crewPages(detailHeight); }
    private static int pages(int size, int rows) { return Math.max(1, (size + rows - 1) / rows); }
    private static String pageLabel(String label, int page, int count) {
        return count == 1 ? label : label + " " + (page + 1) + "/" + count;
    }

    private List<CrewRow> crew() {
        List<CrewRow> crew = new ArrayList<>();
        state.aboard().stream().sorted(Comparator.naturalOrder()).forEach(name -> crew.add(new CrewRow("Aboard", name)));
        state.ashore().stream().sorted(Comparator.naturalOrder()).forEach(name -> crew.add(new CrewRow("Ashore", name)));
        return crew;
    }

    private static int markerX(int left, int width, JourneyUi.Node node) {
        return Math.clamp(left + node.x() * width / 1000, left + 52, left + width - 52);
    }

    private static int markerY(int top, int height, JourneyUi.Node node) {
        return Math.clamp(top + node.y() * height / 1000, top + 41, top + height - 29);
    }

    private static void line(DrawContext context, int x1, int y1, int x2, int y2, int color) {
        int dx = Math.abs(x2 - x1), sx = x1 < x2 ? 1 : -1;
        int dy = -Math.abs(y2 - y1), sy = y1 < y2 ? 1 : -1;
        int error = dx + dy;
        while (true) {
            context.fill(x1, y1, x1 + 1, y1 + 1, color);
            if (x1 == x2 && y1 == y2) return;
            int twice = 2 * error;
            if (twice >= dy) { error += dy; x1 += sx; }
            if (twice <= dx) { error += dx; y1 += sy; }
        }
    }

    private boolean compact() { return width < 720; }
    private boolean hasNotes() { return state.nodes().stream().anyMatch(node -> !node.notes().isEmpty()); }
    private int headerHeight() { return compact() ? 34 : 52; }
    private int panelTop() { return compact() ? 8 : Math.max(18, (height - 620) / 2); }
    private int bodyHeight(int bodyTop) { return Math.max(120, Math.min(compact() ? 610 : 520, height - bodyTop - 14)); }
    private static int actionY(int top, int detailHeight) { return top + detailHeight - 28; }
    private static void rule(DrawContext context, int x, int y, int width) { context.fill(x, y, x + width, y + 1, 0xff34474a); }
    private static void border(DrawContext context, int x, int y, int width, int height, int color) {
        context.fill(x, y, x + width, y + 1, color); context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y, x + 1, y + height, color); context.fill(x + width - 1, y, x + width, y + height, color);
    }
    private record CrewRow(String where, String name) {}
    private record SupplyLine(String label, String aboard, String cost, String after, boolean shortage) {}
}
