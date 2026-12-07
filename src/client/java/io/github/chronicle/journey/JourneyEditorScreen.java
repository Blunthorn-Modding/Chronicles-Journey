package io.github.chronicle.journey;

import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Local, typed organizer draft for a Journey expedition. The server validates every save. */
final class JourneyEditorScreen extends Screen {
    private static final int MAP_X = 1000;
    private static final int MAP_Y = 1000;
    private final Screen parent;
    private JourneyUi.Editor state;
    private Draft draft;
    private Page page = Page.ISLANDS;
    private int destination, route, cost, component, block, store;
    private String notice = "";
    private static final int FORM_WIDTH = 620;
    private final List<FieldLabel> fieldLabels = new ArrayList<>();
    private boolean form;

    JourneyEditorScreen(Screen parent, JourneyUi.Editor state) {
        super(Text.literal("Journey expedition editor"));
        this.parent = parent;
        this.state = state;
        this.draft = Draft.read(state.config());
        this.notice = draft.problem.isEmpty() ? state.notice() : draft.problem;
    }

    void update(JourneyUi.Editor update) {
        if (!update.token().equals(state.token())) return;
        state = update;
        pending = false;
        pendingTicks = 0;
        if (!update.notice().isBlank()) notice = update.notice();
        clearAndInit();
    }

    @Override protected void init() {
        fieldLabels.clear();
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        int tab = panel / Page.values().length;
        for (int i = 0; i < Page.values().length; i++) {
            Page value = Page.values()[i];
            button(value.label, left + i * tab, top + 24, i == Page.values().length - 1 ? panel - i * tab : tab - 2,
                    () -> { page = value; clearAndInit(); }, true);
        }
        form = true;
        switch (page) {
            case ISLANDS -> islands(left, top, FORM_WIDTH);
            case ROUTES -> routes(left, top, FORM_WIDTH);
            case VESSEL -> vessel(left, top, FORM_WIDTH);
            case RULES -> rules(left, top, FORM_WIDTH);
            case READINESS -> readiness(left, top, FORM_WIDTH);
        }
        form = false;
        int footer = footerY();
        button("Save expedition", left, footer, panel / 2 - 2, this::save, state.editable());
        button("Close", left + panel / 2 + 2, footer, panel - panel / 2 - 2, this::close, true);
    }

    private void islands(int x, int y, int width) {
        destination = clamp(destination, draft.destinations.size());
        button("Add island", x, y + 52, 126, () -> { draft.destinations.add(new Island(nextId("island", draft.destinations.stream().map(island -> island.id).toList()), "New island", "minecraft:overworld", "", 0, 500, 500)); destination = draft.destinations.size() - 1; clearAndInit(); }, editable());
        if (selectedIsland() == null) return;
        button("Previous", x + 130, y + 52, 100, () -> { destination = Math.max(0, destination - 1); clearAndInit(); }, destination > 0);
        button("Next", x + 234, y + 52, 80, () -> { destination = Math.min(draft.destinations.size() - 1, destination + 1); clearAndInit(); }, destination + 1 < draft.destinations.size());
        button("Delete", x + 318, y + 52, 85, this::deleteIsland, editable());
        Island island = selectedIsland();
        input(x, y + 80, 120, "ID", island.id, value -> renameIsland(island, value));
        input(x + 124, y + 80, 150, "Island name", island.label, value -> island.label = value);
        input(x + 278, y + 80, 150, "Dimension", island.dimension, value -> island.dimension = value);
        button("Point: " + pointLabel(island.point), x + 432, y + 80, width - 432, () -> choosePoint(island), editable());
        input(x, y + 104, 120, "Map X", Integer.toString(island.x), value -> island.x = coordinate(value, island.x));
        input(x + 124, y + 104, 120, "Map Y", Integer.toString(island.y), value -> island.y = coordinate(value, island.y));
        mapHint = "Click the chart to place " + island.label + ".";
    }

    private String mapHint = "";
    private void routes(int x, int y, int width) {
        route = clamp(route, draft.routes.size());
        button("Add route", x, y + 52, 128, () -> { if (draft.destinations.size() < 2) { notice = "Add two islands before adding a route."; return; } draft.routes.add(new Route(nextId("route", draft.routes.stream().map(path -> path.id).toList()), draft.destinations.get(0).id, draft.destinations.get(1).id)); route = draft.routes.size() - 1; clearAndInit(); }, editable());
        if (selectedRoute() == null) return;
        button("Previous", x + 132, y + 52, 104, () -> { route = Math.max(0, route - 1); clearAndInit(); }, route > 0);
        button("Next", x + 240, y + 52, 85, () -> { route = Math.min(draft.routes.size() - 1, route + 1); clearAndInit(); }, route + 1 < draft.routes.size());
        button("Delete", x + 329, y + 52, 85, () -> { draft.routes.remove(route); route = clamp(route, draft.routes.size()); clearAndInit(); }, editable());
        Route value = selectedRoute();
        input(x, y + 80, 130, "Route ID", value.id, v -> value.id = v);
        button("From: " + islandLabel(value.from), x + 134, y + 80, 150, () -> { value.from = nextIsland(value.from, value.to); clearAndInit(); }, editable());
        button("To: " + islandLabel(value.to), x + 288, y + 80, 150, () -> { value.to = nextIsland(value.to, value.from); clearAndInit(); }, editable());
        input(x + 442, y + 80, width - 442, "Distance", Integer.toString(value.distance), v -> value.distance = bounded(v, 1, 1000, value.distance));
        cost = clamp(cost, value.costs.size());
        button("Add coal", x, y + 108, 132, () -> addCost(value, "minecraft:coal", JourneyConfig.Basis.DISTANCE), editable());
        button("Add food", x + 136, y + 108, 132, () -> addCost(value, JourneyConfig.FOOD_POOL, JourneyConfig.Basis.DISTANCE_TRAVELER), editable());
        button("Add supply", x + 272, y + 108, 132, () -> addCost(value, "", JourneyConfig.Basis.FIXED), editable());
        input(x, y + 184, width / 2 - 2, "Discovery Event", value.event, v -> value.event = v);
        input(x + width / 2 + 2, y + 184, width - width / 2 - 2, "Discovery book", value.book, v -> value.book = v);
        if (selectedCost() == null) return;
        Cost supply = selectedCost();
        button("Prev supply", x, y + 132, 156, () -> { cost = Math.max(0, cost - 1); clearAndInit(); }, cost > 0);
        button("Next supply", x + 160, y + 132, 156, () -> { cost = Math.min(value.costs.size() - 1, cost + 1); clearAndInit(); }, cost + 1 < value.costs.size());
        button("Delete supply", x + 320, y + 132, 164, () -> { value.costs.remove(cost); cost = clamp(cost, value.costs.size()); clearAndInit(); }, editable());
        boolean foodPool = supply.item.equals(JourneyConfig.FOOD_POOL);
        input(x, y + 156, 195, foodPool ? "Food pool" : "Item ID", supply.item, v -> supply.item = v);
        input(x + 199, y + 156, 110, "Quantity", Integer.toString(supply.count), v -> supply.count = positive(v, supply.count));
        String unit = supply.unit.equals("stacks") ? "Stacks" : foodPool ? "Rations" : "Items";
        button(unit, x + 313, y + 156, 105, () -> { supply.unit = supply.unit.equals("items") ? "stacks" : "items"; clearAndInit(); }, editable());
        String scope = switch (supply.basis) {
            case FIXED -> "Fixed cost";
            case DISTANCE -> "Per distance";
            case TRAVELER -> "Per traveler";
            case DISTANCE_TRAVELER -> "Distance × crew";
        };
        button(scope, x + 422, y + 156, width - 422, () -> { supply.basis = nextBasis(supply.basis); clearAndInit(); }, editable());
    }

    private void addCost(Route route, String item, JourneyConfig.Basis basis) {
        for (int index = 0; index < route.costs.size(); index++) {
            if (route.costs.get(index).item.equals(item)) {
                cost = index;
                clearAndInit();
                return;
            }
        }
        route.costs.add(new Cost(item, 1, "items", basis));
        cost = route.costs.size() - 1;
        clearAndInit();
    }

    private void vessel(int x, int y, int width) {
        button(draft.vessel == null ? "Register vessel" : "Remove vessel", x, y + 52, 110, () -> { draft.vessel = draft.vessel == null ? new Vessel("Wayfarer", firstIsland(), "", 0) : null; clearAndInit(); }, editable());
        if (draft.vessel == null) return;
        Vessel value = draft.vessel;
        input(x, y + 80, 150, "Vessel name", value.name, v -> value.name = v);
        button("Initial dock: " + islandLabel(value.initial), x + 154, y + 80, 166, () -> { value.initial = nextIsland(value.initial, ""); clearAndInit(); }, editable());
        button("Hull Region: " + regionLabel(value.region), x + 324, y + 80, width - 324, () -> chooseRegion(value), editable());
        button("Add supply store", x, y + 108, 116, () -> { value.stores.add(new Position(0, 0, 0)); store = value.stores.size() - 1; clearAndInit(); }, editable());
        store = clamp(store, value.stores.size());
        if (selectedStore() == null) return;
        Position position = selectedStore();
        button("Previous", x + 120, y + 108, 70, () -> { store = Math.max(0, store - 1); clearAndInit(); }, store > 0);
        button("Next", x + 194, y + 108, 70, () -> { store = Math.min(value.stores.size() - 1, store + 1); clearAndInit(); }, store + 1 < value.stores.size());
        button("Remove", x + 268, y + 108, 70, () -> { value.stores.remove(store); store = clamp(store, value.stores.size()); clearAndInit(); }, editable());
        positionFields(x, y + 136, position, "Store offset");
    }

    private void rules(int x, int y, int width) {
        button(draft.allowAshore ? "Leaving crew ashore allowed" : "All crew must board", x, y + 56, width, () -> { draft.allowAshore = !draft.allowAshore; clearAndInit(); }, editable());
        button(draft.crewCanDepart ? "Traveling crew may confirm" : "Operator confirmation required", x, y + 82, width, () -> { draft.crewCanDepart = !draft.crewCanDepart; clearAndInit(); }, editable());
    }

    private void readiness(int x, int y, int width) {
        component = clamp(component, draft.components.size());
        button("Add component", x, y + 52, 112, () -> { draft.components.add(new Component("New component")); component = draft.components.size() - 1; clearAndInit(); }, editable());
        if (selectedComponent() == null) return;
        Component value = selectedComponent();
        button("Previous", x + 116, y + 52, 70, () -> { component = Math.max(0, component - 1); clearAndInit(); }, component > 0);
        button("Next", x + 190, y + 52, 70, () -> { component = Math.min(draft.components.size() - 1, component + 1); clearAndInit(); }, component + 1 < draft.components.size());
        button("Delete", x + 264, y + 52, 70, () -> { draft.components.remove(component); component = clamp(component, draft.components.size()); clearAndInit(); }, editable());
        input(x, y + 80, width, "Component label", value.label, v -> value.label = v);
        button("Add required block", x, y + 108, 126, () -> { value.blocks.add(new RequiredBlock("minecraft:iron_block", 0, 0, 0)); block = value.blocks.size() - 1; clearAndInit(); }, editable());
        block = clamp(block, value.blocks.size());
        if (selectedBlock() == null) return;
        RequiredBlock required = selectedBlock();
        button("Previous", x + 130, y + 108, 70, () -> { block = Math.max(0, block - 1); clearAndInit(); }, block > 0);
        button("Next", x + 204, y + 108, 70, () -> { block = Math.min(value.blocks.size() - 1, block + 1); clearAndInit(); }, block + 1 < value.blocks.size());
        button("Remove", x + 278, y + 108, 70, () -> { value.blocks.remove(block); block = clamp(block, value.blocks.size()); clearAndInit(); }, editable());
        input(x, y + 136, 200, "Required block ID", required.id, v -> required.id = v);
        positionFields(x + 204, y + 136, required.position, "Block offset");
    }

    private void positionFields(int x, int y, Position position, String label) {
        input(x, y, 80, label + " X", Integer.toString(position.x), v -> position.x = signed(v, position.x));
        input(x + 84, y, 80, label + " Y", Integer.toString(position.y), v -> position.y = signed(v, position.y));
        input(x + 168, y, 80, label + " Z", Integer.toString(position.z), v -> position.z = signed(v, position.z));
    }

    private void choosePoint(Island island) {
        pickSite(false, site -> {
            island.point = site.id();
            island.dimension = site.dimension();
            island.pointRevision = site.revision();
        });
    }

    private void chooseRegion(Vessel vessel) {
        pickSite(true, site -> {
            vessel.region = site.id();
            vessel.regionRevision = site.revision();
        });
    }

    private void pickSite(boolean region, Consumer<JourneyUi.Site> apply) {
        if (state.sites().stream().noneMatch(site -> site.region() == region)) {
            notice = "Create a Core " + (region ? "Region" : "Point") + " before assigning it.";
            return;
        }
        client.setScreen(new SitePicker(region, apply));
    }
    private String pointLabel(String id) { return id.isBlank() ? "Choose Point" : id; }
    private String regionLabel(String id) { return id.isBlank() ? "Choose Region" : id; }
    private String islandLabel(String id) { return draft.destinations.stream().filter(value -> value.id.equals(id)).map(value -> value.label).findFirst().orElse(id.isBlank() ? "Choose island" : id); }
    private String nextIsland(String current, String excluded) {
        var choices = draft.destinations.stream().filter(island -> !island.id.equals(excluded)).map(island -> island.id).toList();
        if (choices.isEmpty()) return "";
        return choices.get((choices.indexOf(current) + 1) % choices.size());
    }
    private String firstIsland() { return draft.destinations.isEmpty() ? "" : draft.destinations.get(0).id; }
    private void deleteIsland() { Island value=selectedIsland(); if(value==null)return; long connected=draft.routes.stream().filter(path->path.from.equals(value.id)||path.to.equals(value.id)).count(); if(connected>0){notice="Remove the "+connected+" connected route"+(connected==1?"":"s")+" before deleting this island.";clearAndInit();return;} if(draft.vessel!=null&&draft.vessel.initial.equals(value.id)){notice="Choose another initial vessel dock before deleting this island.";clearAndInit();return;}draft.destinations.remove(destination);destination=clamp(destination,draft.destinations.size());clearAndInit(); }
    private void renameIsland(Island island, String next) {
        String previous = island.id;
        if (previous.equals(next)) return;
        if (!AuthoringSite.ID.matcher(next).matches()) {
            notice = "Use a valid Chronicle ID for this island.";
            return;
        }
        if (draft.destinations.stream().anyMatch(other -> other != island && other.id.equals(next))) {
            notice = "That island ID is already in use.";
            return;
        }
        island.id = next;
        for (Route path : draft.routes) {
            if (path.from.equals(previous)) path.from = next;
            if (path.to.equals(previous)) path.to = next;
        }
        if (draft.vessel != null && previous.equals(draft.vessel.initial)) draft.vessel.initial = next;
        notice = "";
    }
    private static String nextId(String prefix,List<String> existing) { int index=1;while(existing.contains(prefix+"_"+index))index++;return prefix+"_"+index; }
    private int panelWidth() { return Math.min(FORM_WIDTH, width - 18); }
    private int panelLeft() { return (width - panelWidth()) / 2; }
    private int panelTop() { return Math.max(8, (height - 320) / 2); }
    private int footerY() { return Math.min(panelTop() + 284, height - 22); }
    private int mapHeight() { return Math.max(1, footerY() - (panelTop() + 159)); }

    private int formX(int x) { return panelLeft() + (x - panelLeft()) * panelWidth() / FORM_WIDTH; }

    private boolean pending;
    private int pendingTicks;

    private void save() {
        if (!editable() || pending) return;
        try {
            JourneyClient.send(JourneyUi.Action.SAVE, state.token(), draft.encode());
            pending = true;
            pendingTicks = 0;
            notice = "Saving expedition configuration…";
            clearAndInit();
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            notice = invalid.getMessage();
        }
    }
    private boolean editable() { return state.editable() && draft.problem.isEmpty(); }
    private void input(int x, int y, int width, String hint, String value, java.util.function.Consumer<String> changed) {
        int left = formX(x), fieldWidth = Math.max(1, formX(x + width) - left);
        fieldLabels.add(new FieldLabel(hint, left, y, fieldWidth));
        var field = addDrawableChild(new TextFieldWidget(textRenderer, left, y + 9, fieldWidth, 14, Text.literal(hint)));
        field.setMaxLength(128);
        field.setText(value);
        field.setTooltip(Tooltip.of(Text.literal(hint)));
        field.setEditable(editable() && !pending);
        field.setChangedListener(changed);
    }

    private void button(String label, int x, int y, int width, Runnable action, boolean active) {
        if (form) {
            width = formX(x + width) - formX(x);
            x = formX(x);
        }
        String visible = textRenderer.trimToWidth(label, Math.max(1, width - 8));
        var widget = addDrawableChild(ButtonWidget.builder(Text.literal(visible), ignored -> action.run())
                .dimensions(x, y, Math.max(1, width), 18).build());
        if (!visible.equals(label)) widget.setTooltip(Tooltip.of(Text.literal(label)));
        widget.active = active && editable() && !pending || label.equals("Close") || Page.of(label) != null;
    }
    private static int clamp(int value, int size) { return size == 0 ? 0 : Math.max(0, Math.min(value, size - 1)); }
    private static int bounded(String value, int min, int max, int fallback) { try { return Math.clamp(Integer.parseInt(value), min, max); } catch (NumberFormatException ignored) { return fallback; } }
    private static int coordinate(String value, int fallback) { return bounded(value, 0, 1000, fallback); }
    private static int positive(String value, int fallback) { return bounded(value, 1, 65_536, fallback); }
    private static int signed(String value, int fallback) { try { return Math.max(-30_000_000, Math.min(30_000_000, Integer.parseInt(value))); } catch (NumberFormatException ignored) { return fallback; } }
    private static JourneyConfig.Basis nextBasis(JourneyConfig.Basis basis) {
        var choices = JourneyConfig.Basis.values();
        return choices[(basis.ordinal() + 1) % choices.length];
    }
    private Island selectedIsland() { return draft.destinations.isEmpty() ? null : draft.destinations.get(destination); }
    private Route selectedRoute() { return draft.routes.isEmpty() ? null : draft.routes.get(route); }
    private Cost selectedCost() { Route value = selectedRoute(); return value == null || value.costs.isEmpty() ? null : value.costs.get(cost); }
    private Position selectedStore() { return draft.vessel == null || draft.vessel.stores.isEmpty() ? null : draft.vessel.stores.get(store); }
    private Component selectedComponent() { return draft.components.isEmpty() ? null : draft.components.get(component); }
    private RequiredBlock selectedBlock() { Component value = selectedComponent(); return value == null || value.blocks.isEmpty() ? null : value.blocks.get(block); }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (super.mouseClicked(click, doubled)) return true;
        if (editable() && !pending && page == Page.ISLANDS && selectedIsland() != null && click.button() == 0) {
            int mapLeft = panelLeft() + 10, mapTop = panelTop() + 140, mapWidth = panelWidth() - 20, mapHeight = mapHeight();
            if (click.x() >= mapLeft && click.x() <= mapLeft + mapWidth && click.y() >= mapTop && click.y() <= mapTop + mapHeight) {
                selectedIsland().x = (int) Math.round((click.x() - mapLeft) * MAP_X / mapWidth);
                selectedIsland().y = (int) Math.round((click.y() - mapTop) * MAP_Y / mapHeight);
                clearAndInit(); return true;
            }
        }
        return false;
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        context.drawGuiTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED, net.minecraft.util.Identifier.ofVanilla("popup/background"), left - 6, top - 6, panel + 12, footerY() - top + 27);
        context.drawTextWithShadow(textRenderer, title, left, top + 5, 0xFFFFFFFF);
        if (page == Page.ISLANDS) drawMap(context, left + 10, top + 140, panel - 20, mapHeight());
        for (var label : fieldLabels) context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(label.text(), label.width()),
                label.x(), label.y(), 0xFFBDCBC5);
        String text = !notice.isBlank() ? notice : !state.editable() ? "Enable Chronicle editing to save." : page == Page.ISLANDS ? mapHint : "";
        if (!text.isBlank()) context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(text, panel)), left, top + 43, 0xFFFFCC66);
        super.render(context, mouseX, mouseY, delta);
    }

    private void drawMap(DrawContext context, int x, int y, int width, int height) {
        context.fill(x, y, x + width, y + height, 0xFF173238);
        context.fill(x + 1, y + 1, x + width - 1, y + height - 1, 0xFF23444A);
        for (Route value : draft.routes) { Island from = draft.destinations.stream().filter(island -> island.id.equals(value.from)).findFirst().orElse(null); Island to = draft.destinations.stream().filter(island -> island.id.equals(value.to)).findFirst().orElse(null); if (from != null && to != null) line(context, x + from.x * width / MAP_X, y + from.y * height / MAP_Y, x + to.x * width / MAP_X, y + to.y * height / MAP_Y, 0xFFEAC375); }
        for (int i = 0; i < draft.destinations.size(); i++) { Island island = draft.destinations.get(i); int px = x + island.x * width / MAP_X, py = y + island.y * height / MAP_Y; context.fill(px - 4, py - 4, px + 5, py + 5, i == destination ? 0xFFF0C77C : 0xFF9FC6BA); context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(island.label, 80)), px + 7, py - 4, 0xFFFFFFFF); }
    }
    private static void line(DrawContext context, int x0, int y0, int x1, int y1, int color) { int dx=Math.abs(x1-x0),sx=x0<x1?1:-1,dy=-Math.abs(y1-y0),sy=y0<y1?1:-1,error=dx+dy; while(true){context.fill(x0,y0,x0+1,y0+1,color);if(x0==x1&&y0==y1)return;int twice=2*error;if(twice>=dy){error+=dy;x0+=sx;}if(twice<=dx){error+=dx;y0+=sy;}} }
    @Override public boolean shouldPause() { return false; }
    @Override public void tick() { if (pending && ++pendingTicks > 200) { pending=false; notice="The server did not answer. Reopen the editor before retrying."; clearAndInit(); } }
    @Override public void close() { client.setScreen(parent); }

    /** A filterable picker avoids cycling through large Core point and Region catalogues. */
    private final class SitePicker extends Screen {
        private final Consumer<JourneyUi.Site> apply;
        private final boolean region;
        private String query = "";
        private int offset;

        SitePicker(boolean region, Consumer<JourneyUi.Site> apply) {
            super(Text.literal("Choose Core " + (region ? "Region" : "Point")));
            this.region = region;
            this.apply = apply;
        }

        @Override protected void init() {
            int panel = Math.min(360, width - 20);
            int x = (width - panel) / 2;
            int y = Math.max(12, (height - 274) / 2);
            var filter = addDrawableChild(new TextFieldWidget(textRenderer, x, y + 24, panel, 18, Text.literal("Filter by ID or dimension")));
            filter.setPlaceholder(Text.literal("Filter by ID or dimension"));
            filter.setMaxLength(128);
            filter.setText(query);
            filter.setChangedListener(value -> { query = value; offset = 0; clearAndInit(); });
            setInitialFocus(filter);
            String needle = query.toLowerCase(Locale.ROOT);
            var matches = state.sites().stream().filter(site -> site.region() == region)
                    .filter(site -> (site.id() + " " + site.dimension()).toLowerCase(Locale.ROOT).contains(needle)).toList();
            int rows = Math.max(1, Math.min(8, (height - y - 100) / 20));
            offset = Math.clamp(offset, 0, Math.max(0, matches.size() - rows));
            for (int i = 0; i < rows && offset + i < matches.size(); i++) {
                var site = matches.get(offset + i);
                Text label = Text.literal(site.id() + " · " + site.dimension());
                var choice = addDrawableChild(ButtonWidget.builder(Text.literal(textRenderer.trimToWidth(label.getString(), panel - 8)), ignored -> {
                    apply.accept(site);
                    close();
                }).dimensions(x, y + 48 + i * 20, panel, 18).build());
                choice.setTooltip(Tooltip.of(label));
            }
            if (matches.size() > rows) {
                int navigationY = y + 48 + rows * 20;
                addDrawableChild(ButtonWidget.builder(Text.literal("Previous"), ignored -> {
                    offset = Math.max(0, offset - rows);
                    clearAndInit();
                }).dimensions(x, navigationY, panel / 2 - 2, 18).build()).active = offset > 0;
                addDrawableChild(ButtonWidget.builder(Text.literal("Next"), ignored -> {
                    offset = Math.min(matches.size() - rows, offset + rows);
                    clearAndInit();
                }).dimensions(x + panel / 2 + 2, navigationY, panel - panel / 2 - 2, 18).build()).active = offset + rows < matches.size();
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Cancel"), ignored -> close())
                    .dimensions(x, height - 26, panel, 18).build());
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, Math.max(12, (height - 274) / 2) + 6, 0xFFFFFFFF);
            super.render(context, mouseX, mouseY, delta);
        }

        @Override public void close() { client.setScreen(JourneyEditorScreen.this); }
        @Override public boolean shouldPause() { return false; }
    }

    private record FieldLabel(String text, int x, int y, int width) {}
    private enum Page { ISLANDS("Islands"), ROUTES("Routes"), VESSEL("Vessel"), RULES("Rules"), READINESS("Readiness"); final String label; Page(String label) { this.label = label; } static Page of(String label) { for (Page page : values()) if (page.label.equals(label)) return page; return null; } }
    private static final class Draft {
        final List<Island> destinations = new ArrayList<>();
        final List<Route> routes = new ArrayList<>();
        final List<Component> components = new ArrayList<>();
        Vessel vessel;
        boolean allowAshore;
        boolean crewCanDepart;
        String problem = "";

        static Draft read(String json) {
            var draft = new Draft();
            JourneyConfig config;
            try {
                config = JourneyConfig.decode(json.getBytes(StandardCharsets.UTF_8));
            } catch (IllegalArgumentException invalid) {
                draft.problem = "The existing Journey configuration could not be read. It was left unchanged.";
                return draft;
            }
            for (var destination : config.destinations().values()) {
                draft.destinations.add(new Island(destination.id(), destination.label(), destination.dimension(),
                        destination.landingPoint(), destination.pointRevision(), destination.x(), destination.y()));
            }
            for (var passage : config.routes()) {
                var route = new Route(passage.id(), passage.from(), passage.to());
                route.distance = passage.distance();
                if (passage.discovery() != null) {
                    route.event = passage.discovery().event();
                    route.book = passage.discovery().book();
                }
                for (var supply : passage.supplies()) {
                    route.costs.add(new Cost(supply.item(), supply.count(), supply.stacks() ? "stacks" : "items", supply.basis()));
                }
                draft.routes.add(route);
            }
            for (var entry : config.requiredComponents()) {
                var component = new Component(entry.label());
                for (var block : entry.blocks()) {
                    var offset = block.offset();
                    component.blocks.add(new RequiredBlock(block.block(), offset.x(), offset.y(), offset.z()));
                }
                draft.components.add(component);
            }
            if (config.vessel() != null) {
                var value = config.vessel();
                draft.vessel = new Vessel(value.name(), value.initialDestination(), value.region(), value.regionRevision());
                for (var offset : value.stores()) draft.vessel.stores.add(new Position(offset.x(), offset.y(), offset.z()));
            }
            draft.allowAshore = config.allowAshore();
            draft.crewCanDepart = config.crewCanDepart();
            return draft;
        }

        String encode() {
            var islands = new LinkedHashMap<String, JourneyConfig.Destination>();
            for (var island : destinations) {
                String id = island.id.trim();
                var destination = new JourneyConfig.Destination(id, island.label.trim(), island.dimension.trim(),
                        island.point, island.pointRevision, island.x, island.y);
                if (islands.putIfAbsent(id, destination) != null) throw new IllegalArgumentException("Duplicate island ID: " + id);
            }
            var paths = new ArrayList<JourneyConfig.Route>();
            for (var route : routes) {
                var supplies = route.costs.stream().map(cost -> new JourneyConfig.Cost(cost.item.trim(), cost.count,
                        cost.unit.equals("stacks"), cost.basis)).toList();
                var discovery = route.event.isBlank() && route.book.isBlank() ? null
                        : new JourneyConfig.Discovery(route.event.trim(), route.book.trim());
                paths.add(new JourneyConfig.Route(route.id.trim(), route.from.trim(), route.to.trim(), route.distance, supplies, discovery));
            }
            var required = new ArrayList<JourneyConfig.Component>();
            for (var component : components) {
                var blocks = component.blocks.stream().map(block -> new JourneyConfig.RequiredBlock(position(block.position), block.id.trim())).toList();
                required.add(new JourneyConfig.Component(component.label.trim(), blocks));
            }
            var registration = vessel == null ? null : new JourneyConfig.Vessel(vessel.name.trim(), vessel.initial.trim(), vessel.region,
                    vessel.regionRevision, vessel.stores.stream().map(Draft::position).toList());
            return new String(new JourneyConfig(islands, paths, required, registration, allowAshore, crewCanDepart).encode(), StandardCharsets.UTF_8);
        }

        private static BlockPosition position(Position position) {
            return new BlockPosition(position.x, position.y, position.z);
        }
    }
    private static final class Island { String id,label,dimension,point; long pointRevision; int x,y; Island(String id,String label,String dimension,String point,long pointRevision,int x,int y){this.id=id;this.label=label;this.dimension=dimension;this.point=point;this.pointRevision=pointRevision;this.x=x;this.y=y;} }
    private static final class Route { String id,from,to,event="",book=""; int distance=1; final List<Cost> costs=new ArrayList<>(); Route(String id,String from,String to){this.id=id;this.from=from;this.to=to;} }
    private static final class Cost {
        String item;
        String unit;
        int count;
        JourneyConfig.Basis basis;

        Cost(String item, int count, String unit, JourneyConfig.Basis basis) {
            this.item = item;
            this.count = count;
            this.unit = unit;
            this.basis = basis;
        }
    }
    private static final class Vessel { String name,initial,region; long regionRevision; final List<Position> stores=new ArrayList<>(); Vessel(String name,String initial,String region,long revision){this.name=name;this.initial=initial;this.region=region;regionRevision=revision;} }
    private static final class Component { String label; final List<RequiredBlock> blocks=new ArrayList<>(); Component(String label){this.label=label;} }
    private static final class RequiredBlock { String id; final Position position; RequiredBlock(String id,int x,int y,int z){this.id=id;position=new Position(x,y,z);} }
    private static final class Position { int x,y,z; Position(int x,int y,int z){this.x=x;this.y=y;this.z=z;} }
}
