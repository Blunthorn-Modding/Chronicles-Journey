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
import net.minecraft.util.Formatting;

/** Local, typed organizer draft for a Journey expedition. The server validates every save. */
final class JourneyEditorScreen extends Screen {
    private static final int MAP_X = 1000;
    private static final int MAP_Y = 1000;
    private final Screen parent;
    private JourneyUi.Editor state;
    private Draft draft;
    private Page page = Page.ISLANDS;
    private int destination, route, cost, component, vesselEntry, rulesEntry, sidebarOffset;
    private RoutePane routePane = RoutePane.ROUTE;
    private String notice = "";
    private static final int FORM_WIDTH = 860;
    private final List<FieldLabel> fieldLabels = new ArrayList<>();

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
        if ("Expedition saved.".equals(update.notice())) draft = Draft.read(update.config());
        if (!update.notice().isBlank()) notice = update.notice();
        clearAndInit();
    }

    @Override protected void init() {
        fieldLabels.clear();
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        int tab = panel / Page.values().length;
        for (int i = 0; i < Page.values().length; i++) {
            Page value = Page.values()[i];
            var tabButton = button(value.label, left + i * tab, top + 23, i == Page.values().length - 1 ? panel - i * tab : tab - 2,
                    () -> { page = value; sidebarOffset = 0; clearAndInit(); }, true);
            if (value == page) markSelected(tabButton);
        }
        int bodyTop = top + 45;
        int sidebar = sidebarWidth();
        int detailsLeft = left + sidebar + 6;
        int detailsWidth = panel - sidebar - 6;
        addSidebar(left, bodyTop, sidebar, contentHeight());
        switch (page) {
            case ISLANDS -> islands(detailsLeft, bodyTop, detailsWidth);
            case ROUTES -> routes(detailsLeft, bodyTop, detailsWidth);
            case VESSEL -> vessel(detailsLeft, bodyTop, detailsWidth);
            case RULES -> rules(detailsLeft, bodyTop, detailsWidth);
            case READINESS -> readiness(detailsLeft, bodyTop, detailsWidth);
        }
        int footer = footerY();
        button("Save expedition", left, footer, panel / 2 - 2, this::save, state.editable());
        button("Close", left + panel / 2 + 2, footer, panel - panel / 2 - 2, this::close, true);
    }

    private void addSidebar(int x, int y, int width, int height) {
        List<String> entries = sidebarEntries();
        int rowsTop = y;
        if (page != Page.RULES) {
            button(sidebarAddLabel(), x, y, width, this::addSidebarEntry, editable() && canAddSidebarEntry());
            rowsTop += 22;
        }
        int rows = Math.max(1, (height - 24) / 20);
        sidebarOffset = Math.clamp(sidebarOffset, 0, Math.max(0, entries.size() - rows));
        for (int index = 0; index < rows && sidebarOffset + index < entries.size(); index++) {
            int selected = sidebarOffset + index;
            ButtonWidget item = button(entries.get(selected), x, rowsTop + index * 20, width,
                    () -> { selectSidebarEntry(selected); clearAndInit(); });
            item.active = !pending;
            if (sidebarSelected() == selected) markSelected(item);
        }
        if (entries.size() > rows) {
            int controlsY = y + height - 19;
            ButtonWidget up = button("Up", x, controlsY, width / 2 - 2,
                    () -> { sidebarOffset = Math.max(0, sidebarOffset - rows); clearAndInit(); });
            up.active = sidebarOffset > 0;
            ButtonWidget down = button("Down", x + width / 2 + 2, controlsY, width - width / 2 - 2,
                    () -> { sidebarOffset = Math.min(entries.size() - rows, sidebarOffset + rows); clearAndInit(); });
            down.active = sidebarOffset + rows < entries.size();
        }
    }

    private List<String> sidebarEntries() {
        return switch (page) {
            case ISLANDS -> draft.destinations.stream().map(island -> island.label.isBlank() ? island.id : island.label).toList();
            case ROUTES -> draft.routes.stream().map(path -> islandLabel(path.from) + " → " + islandLabel(path.to) + " · " + path.id).toList();
            case VESSEL -> vesselEntries();
            case RULES -> List.of("Boarding", "Departure", "Respawns");
            case READINESS -> draft.components.stream().map(value -> value.label).toList();
        };
    }

    private String sidebarAddLabel() {
        return switch (page) {
            case ISLANDS -> "Add island";
            case ROUTES -> "Add route";
            case READINESS -> "Add component";
            case VESSEL -> draft.vessel == null ? "Register vessel" : "Add supply chest";
            case RULES -> throw new IllegalStateException("Rules has no add action.");
        };
    }

    private boolean canAddSidebarEntry() {
        return page != Page.ROUTES || draft.destinations.size() >= 2;
    }

    private void addSidebarEntry() {
        switch (page) {
            case ISLANDS -> {
                draft.destinations.add(new Island(nextId("island", draft.destinations.stream().map(island -> island.id).toList()),
                        "New island", "minecraft:overworld", "", 0, 500, 500));
                destination = draft.destinations.size() - 1;
            }
            case ROUTES -> {
                if (draft.destinations.size() < 2) { notice = "Add two islands before adding a route."; return; }
                draft.routes.add(new Route(nextId("route", draft.routes.stream().map(path -> path.id).toList()),
                        draft.destinations.get(0).id, draft.destinations.get(1).id));
                route = draft.routes.size() - 1;
            }
            case READINESS -> { draft.components.add(new Component("New component")); component = draft.components.size() - 1; }
            case VESSEL -> {
                if (draft.vessel != null) {
                    chooseContainer(draft.vessel);
                    return;
                }
                draft.vessel = new Vessel("Wayfarer", firstIsland(), "", 0);
            }
            case RULES -> { }
        }
        clearAndInit();
    }

    private void selectSidebarEntry(int selected) {
        switch (page) {
            case ISLANDS -> destination = selected;
            case ROUTES -> route = selected;
            case VESSEL -> vesselEntry = selected;
            case RULES -> rulesEntry = selected;
            case READINESS -> component = selected;
        }
    }

    private int sidebarSelected() {
        return switch (page) {
            case ISLANDS -> destination;
            case ROUTES -> route;
            case VESSEL -> vesselEntry;
            case RULES -> rulesEntry;
            case READINESS -> component;
        };
    }

    private List<String> vesselEntries() {
        if (draft.vessel == null) return List.of();
        var entries = new ArrayList<String>();
        entries.add("Vessel");
        draft.vessel.chests.forEach(chest -> entries.add("Chest: " + chest.id()));
        for (int index = 0; index < draft.vessel.stores.size(); index++) entries.add("Legacy store " + (index + 1));
        draft.vessel.respawnPoints.forEach(point -> entries.add("Respawn: " + point.id()));
        return List.copyOf(entries);
    }

    private void islands(int x, int y, int width) {
        destination = clamp(destination, draft.destinations.size());
        if (selectedIsland() == null) return;
        Island island = selectedIsland();
        int half = Math.max(80, (width - 4) / 2);
        input(x, y, half, "Island ID", island.id, value -> renameIsland(island, value));
        input(x + half + 4, y, width - half - 4, "Island name", island.label, value -> island.label = value);
        input(x, y + 27, half, "Dimension", island.dimension, value -> island.dimension = value);
        button("Landing Point: " + pointLabel(island.point), x + half + 4, y + 27, width - half - 4, () -> choosePoint(island), editable());
        input(x, y + 54, half, "Chart X", Integer.toString(island.x), value -> island.x = coordinate(value, island.x));
        input(x + half + 4, y + 54, half - 4, "Chart Y", Integer.toString(island.y), value -> island.y = coordinate(value, island.y));
        button("Delete island", x, y + 81, width, this::deleteIsland, editable());
        mapHint = "Click the chart to place " + island.label + ".";
    }

    private String mapHint = "";
    private void routes(int x, int y, int width) {
        route = clamp(route, draft.routes.size());
        if (selectedRoute() == null) return;
        Route value = selectedRoute();
        int half = Math.max(80, (width - 4) / 2);
        cost = clamp(cost, value.costs.size());
        button("Route", x, y, width / 3 - 2, () -> { routePane = RoutePane.ROUTE; clearAndInit(); }, true);
        button("Costs", x + width / 3, y, width / 3 - 2, () -> { routePane = RoutePane.COSTS; clearAndInit(); }, true);
        button("Discovery", x + width * 2 / 3, y, width - width * 2 / 3, () -> { routePane = RoutePane.DISCOVERY; clearAndInit(); }, true);
        switch (routePane) {
            case ROUTE -> {
                input(x, y + 24, half, "Route ID", value.id, v -> value.id = v);
                input(x + half + 4, y + 24, width - half - 4, "Distance", Integer.toString(value.distance), v -> value.distance = bounded(v, 1, 1000, value.distance));
                button("From: " + islandLabel(value.from), x, y + 51, half, () -> { value.from = nextIsland(value.from, value.to); clearAndInit(); }, editable());
                button("To: " + islandLabel(value.to), x + half + 4, y + 51, width - half - 4, () -> { value.to = nextIsland(value.to, value.from); clearAndInit(); }, editable());
                button("Delete route", x, y + 75, width, () -> { draft.routes.remove(route); route = clamp(route, draft.routes.size()); clearAndInit(); }, editable());
            }
            case DISCOVERY -> {
                input(x, y + 24, half, "Discovery event", value.event, v -> value.event = v);
                input(x + half + 4, y + 24, width - half - 4, "Discovery book", value.book, v -> value.book = v);
            }
            case COSTS -> costDetails(value, x, y + 24, width);
        }
    }

    private void costDetails(Route value, int x, int y, int width) {
        int half = Math.max(80, (width - 4) / 2);
        button("Add fuel cost", x, y, Math.max(58, width / 3 - 3), () -> addCost(value, "minecraft:coal", JourneyConfig.Basis.DISTANCE), editable());
        button("Add food cost", x + width / 3, y, Math.max(58, width / 3 - 3), () -> addCost(value, JourneyConfig.FOOD_POOL, JourneyConfig.Basis.DISTANCE_TRAVELER), editable());
        button("Add item cost", x + width * 2 / 3, y, width - width * 2 / 3, () -> addCost(value, "minecraft:stick", JourneyConfig.Basis.FIXED), editable());
        if (selectedCost() == null) return;
        Cost supply = selectedCost();
        button("Select item cost: " + costLabel(supply), x, y + 24, width, () -> client.setScreen(new CostPicker(value)), true);
        boolean foodPool = supply.item.equals(JourneyConfig.FOOD_POOL);
        input(x, y + 48, half, foodPool ? "Food tag" : "Item ID", supply.item, v -> supply.item = v);
        input(x + half + 4, y + 48, Math.max(50, width - half - 54), "Amount", Integer.toString(supply.count), v -> supply.count = positive(v, supply.count));
        String unit = supply.unit.equals("stacks") ? "Stacks" : "Items";
        button(unit, x + width - 50, y + 57, 50, () -> { supply.unit = supply.unit.equals("items") ? "stacks" : "items"; clearAndInit(); }, editable());
        String scope = switch (supply.basis) {
            case FIXED -> "Fixed cost";
            case DISTANCE -> "Per distance";
            case TRAVELER -> "Per traveler";
            case DISTANCE_TRAVELER -> "Distance × crew";
        };
        button(scope, x, y + 76, half, () -> { supply.basis = nextBasis(supply.basis); clearAndInit(); }, editable());
        button("Delete item cost", x + half + 4, y + 76, width - half - 4, () -> { value.costs.remove(cost); cost = clamp(cost, value.costs.size()); clearAndInit(); }, editable());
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
        if (draft.vessel == null) return;
        Vessel value = draft.vessel;
        vesselEntry = clamp(vesselEntry, vesselEntries().size());
        int half = Math.max(80, (width - 4) / 2);
        if (vesselEntry == 0) {
            button("Remove vessel", x, y, width, () -> { draft.vessel = null; vesselEntry = 0; clearAndInit(); }, editable());
            input(x, y + 27, half, "Vessel name", value.name, v -> value.name = v);
            button("Initial dock: " + islandLabel(value.initial), x + half + 4, y + 27, width - half - 4, () -> { value.initial = nextIsland(value.initial, ""); clearAndInit(); }, editable());
            button("Hull Region: " + regionLabel(value.region), x, y + 54, width, () -> chooseRegion(value), editable());
            button("Add respawn Point", x, y + 78, width, () -> chooseRespawn(value), editable());
            return;
        }
        int chestEnd = 1 + value.chests.size();
        int legacyEnd = chestEnd + value.stores.size();
        if (vesselEntry < chestEnd) {
            JourneyConfig.Attachment chest = value.chests.get(vesselEntry - 1);
            fieldLabels.add(new FieldLabel("Bound supply chest: " + chest.id(), x, y + 5, width));
            button("Remove chest binding", x, y + 24, width, () -> { value.chests.remove(vesselEntry - 1); vesselEntry = Math.max(0, vesselEntry - 1); clearAndInit(); }, editable());
        } else if (vesselEntry < legacyEnd) {
            int legacy = vesselEntry - chestEnd;
            fieldLabels.add(new FieldLabel("Legacy supply store " + (legacy + 1), x, y + 5, width));
            button("Remove legacy store", x, y + 24, width, () -> { value.stores.remove(legacy); vesselEntry = Math.max(0, vesselEntry - 1); clearAndInit(); }, editable());
        } else {
            int point = vesselEntry - legacyEnd;
            JourneyConfig.Attachment respawnPoint = value.respawnPoints.get(point);
            fieldLabels.add(new FieldLabel("Ship respawn Point: " + respawnPoint.id(), x, y + 5, width));
            button("Remove respawn Point", x, y + 24, width, () -> { value.respawnPoints.remove(point); vesselEntry = Math.max(0, vesselEntry - 1); clearAndInit(); }, editable());
        }
    }

    private void rules(int x, int y, int width) {
        rulesEntry = Math.clamp(rulesEntry, 0, 2);
        switch (rulesEntry) {
            case 0 -> button(draft.allowAshore ? "Leaving crew ashore allowed" : "All crew must board", x, y, width, () -> { draft.allowAshore = !draft.allowAshore; clearAndInit(); }, editable());
            case 1 -> button(draft.crewCanDepart ? "Traveling crew may confirm" : "Operator confirmation required", x, y, width, () -> { draft.crewCanDepart = !draft.crewCanDepart; clearAndInit(); }, editable());
            case 2 -> button(draft.shipRespawns ? "Ship respawns enabled" : "Ship respawns disabled", x, y, width, () -> { draft.shipRespawns = !draft.shipRespawns; clearAndInit(); }, editable());
            default -> { }
        }
    }

    private void readiness(int x, int y, int width) {
        component = clamp(component, draft.components.size());
        if (selectedComponent() == null) return;
        Component value = selectedComponent();
        int half = Math.max(80, (width - 4) / 2);
        input(x, y, half, "Component label", value.label, v -> value.label = v);
        button("Delete component", x + half + 4, y + 9, width - half - 4, () -> { draft.components.remove(component); component = clamp(component, draft.components.size()); clearAndInit(); }, editable());
        button("Engine Region: " + attachmentLabel(value.region, "Choose Region"), x, y + 27, width, () -> chooseComponentRegion(value), editable());
        button("Recapture region", x, y + 51, width, () -> { value.blocks.clear(); clearAndInit(); }, editable() && value.region != null);
        if (!value.blocks.isEmpty()) {
            String baseline = (value.region == null ? "Legacy" : "Captured") + " baseline: " + value.blocks.size() + " block checks";
            fieldLabels.add(new FieldLabel(baseline, x, y + 80, width));
        }
    }

    private void choosePoint(Island island) {
        pickSite(JourneyUi.SiteKind.POINT, site -> {
            island.point = site.id();
            island.dimension = site.dimension();
            island.pointRevision = site.revision();
        });
    }

    private void chooseRegion(Vessel vessel) {
        pickSite(JourneyUi.SiteKind.REGION, site -> {
            vessel.region = site.id();
            vessel.regionRevision = site.revision();
        });
    }

    private void chooseContainer(Vessel vessel) {
        pickSite(JourneyUi.SiteKind.CONTAINER, site -> vessel.chests.add(new JourneyConfig.Attachment(site.id(), site.revision())));
    }

    private void chooseRespawn(Vessel vessel) {
        pickSite(JourneyUi.SiteKind.POINT, site -> vessel.respawnPoints.add(new JourneyConfig.Attachment(site.id(), site.revision())));
    }

    private void chooseComponentRegion(Component value) {
        pickSite(JourneyUi.SiteKind.REGION, site -> {
            value.region = new JourneyConfig.Attachment(site.id(), site.revision());
            value.blocks.clear();
        });
    }

    private void pickSite(JourneyUi.SiteKind kind, Consumer<JourneyUi.Site> apply) {
        if (state.sites().stream().noneMatch(site -> site.kind() == kind)) {
            notice = "Create a Core " + kind.name().toLowerCase(Locale.ROOT) + " before assigning it.";
            return;
        }
        client.setScreen(new SitePicker(kind, apply));
    }
    private String pointLabel(String id) { return id.isBlank() ? "Choose Point" : id; }
    private String regionLabel(String id) { return id.isBlank() ? "Choose Region" : id; }
    private String attachmentLabel(JourneyConfig.Attachment attachment, String empty) { return attachment == null ? empty : attachment.id(); }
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
    private String costLabel(Cost value) {
        String item = value.item.equals(JourneyConfig.FOOD_POOL) ? "Food" : value.item;
        return item + " " + value.count + " " + (value.unit.equals("stacks") ? "stacks" : "items");
    }
    private int panelWidth() { return Math.min(FORM_WIDTH, width - 18); }
    private int panelLeft() { return (width - panelWidth()) / 2; }
    private int panelTop() { return Math.max(8, (height - 440) / 2); }
    private int footerY() { return Math.max(panelTop() + 166, height - 24); }
    private int contentHeight() { return Math.max(80, footerY() - (panelTop() + 45) - 5); }
    private int sidebarWidth() { return Math.max(92, Math.min(190, panelWidth() / 4)); }
    private int mapHeight() { return Math.max(1, footerY() - (panelTop() + 150)); }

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
        int fieldWidth = Math.max(1, width);
        fieldLabels.add(new FieldLabel(hint, x, y, fieldWidth));
        var field = addDrawableChild(new TextFieldWidget(textRenderer, x, y + 9, fieldWidth, 14, Text.literal(hint)));
        field.setMaxLength(128);
        field.setText(value);
        field.setTooltip(Tooltip.of(Text.literal(hint)));
        field.setEditable(editable() && !pending);
        field.setChangedListener(changed);
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action) {
        return button(label, x, y, width, action, true);
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action, boolean active) {
        String visible = textRenderer.trimToWidth(label, Math.max(1, width - 8));
        var widget = addDrawableChild(ButtonWidget.builder(Text.literal(visible), ignored -> action.run())
                .dimensions(x, y, Math.max(1, width), 18).build());
        if (!visible.equals(label)) widget.setTooltip(Tooltip.of(Text.literal(label)));
        widget.active = active && editable() && !pending || label.equals("Close") || Page.of(label) != null;
        return widget;
    }

    private static void markSelected(ButtonWidget button) {
        button.setMessage(button.getMessage().copy().formatted(Formatting.GOLD));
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
    private Component selectedComponent() { return draft.components.isEmpty() ? null : draft.components.get(component); }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (super.mouseClicked(click, doubled)) return true;
        if (editable() && !pending && page == Page.ISLANDS && selectedIsland() != null && click.button() == 0) {
            int mapLeft = panelLeft() + sidebarWidth() + 6, mapTop = panelTop() + 150;
            int mapWidth = panelWidth() - sidebarWidth() - 6, mapHeight = mapHeight();
            if (click.x() >= mapLeft && click.x() <= mapLeft + mapWidth && click.y() >= mapTop && click.y() <= mapTop + mapHeight) {
                selectedIsland().x = (int) Math.round((click.x() - mapLeft) * MAP_X / mapWidth);
                selectedIsland().y = (int) Math.round((click.y() - mapTop) * MAP_Y / mapHeight);
                clearAndInit(); return true;
            }
        }
        return false;
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX < panelLeft() + sidebarWidth() && mouseY >= panelTop() + 45 && mouseY <= footerY()) {
            int entries = sidebarEntries().size();
            int rows = Math.max(1, (contentHeight() - 24) / 20);
            int next = Math.clamp(sidebarOffset - (int) Math.signum(verticalAmount), 0, Math.max(0, entries - rows));
            if (next != sidebarOffset) { sidebarOffset = next; clearAndInit(); }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        context.drawGuiTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED, net.minecraft.util.Identifier.ofVanilla("popup/background"), left - 6, top - 6, panel + 12, footerY() - top + 27);
        context.drawTextWithShadow(textRenderer, title, left, top + 5, 0xFFFFFFFF);
        int sidebar = sidebarWidth();
        context.fill(left + sidebar + 2, top + 45, left + sidebar + 3, footerY() - 4, 0xFF64716A);
        if (page == Page.ISLANDS) drawMap(context, left + sidebar + 6, top + 150, panel - sidebar - 6, mapHeight());
        for (var label : fieldLabels) context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(label.text(), label.width()),
                label.x(), label.y(), 0xFFBDCBC5);
        String text = !notice.isBlank() ? notice : !state.editable() ? "Enable Chronicle editing to save." : "";
        if (!text.isBlank()) context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(text, Math.max(1, panel - 165))), left + 160, top + 5, 0xFFFFCC66);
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

    /** Keeps every route cost reachable without squeezing a long list into the editor pane. */
    private final class CostPicker extends Screen {
        private final Route route;
        private int offset;

        CostPicker(Route route) {
            super(Text.literal("Select item cost"));
            this.route = route;
        }

        @Override protected void init() {
            int panel = Math.min(360, width - 20);
            int x = (width - panel) / 2;
            int y = Math.max(12, (height - 274) / 2);
            int rows = Math.max(1, Math.min(8, (height - y - 100) / 20));
            offset = Math.clamp(offset, 0, Math.max(0, route.costs.size() - rows));
            for (int index = 0; index < rows && offset + index < route.costs.size(); index++) {
                int selected = offset + index;
                Cost entry = route.costs.get(selected);
                Text label = Text.literal((selected == cost ? "* " : "") + costLabel(entry));
                var choice = addDrawableChild(ButtonWidget.builder(Text.literal(textRenderer.trimToWidth(label.getString(), panel - 8)), ignored -> {
                    cost = selected;
                    close();
                }).dimensions(x, y + 28 + index * 20, panel, 18).build());
                choice.setTooltip(Tooltip.of(label));
            }
            if (route.costs.size() > rows) {
                int navigationY = y + 28 + rows * 20;
                addDrawableChild(ButtonWidget.builder(Text.literal("Scroll up"), ignored -> {
                    offset = Math.max(0, offset - rows);
                    clearAndInit();
                }).dimensions(x, navigationY, panel / 2 - 2, 18).build()).active = offset > 0;
                addDrawableChild(ButtonWidget.builder(Text.literal("Scroll down"), ignored -> {
                    offset = Math.min(route.costs.size() - rows, offset + rows);
                    clearAndInit();
                }).dimensions(x + panel / 2 + 2, navigationY, panel - panel / 2 - 2, 18).build()).active = offset + rows < route.costs.size();
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Back"), ignored -> close())
                    .dimensions(x, height - 26, panel, 18).build());
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, Math.max(12, (height - 274) / 2) + 6, 0xFFFFFFFF);
            super.render(context, mouseX, mouseY, delta);
        }

        @Override public void close() { client.setScreen(JourneyEditorScreen.this); }
        @Override public boolean shouldPause() { return false; }
    }

    /** A filterable picker avoids cycling through large Core point and Region catalogues. */
    private final class SitePicker extends Screen {
        private final Consumer<JourneyUi.Site> apply;
        private final JourneyUi.SiteKind kind;
        private String query = "";
        private int offset;

        SitePicker(JourneyUi.SiteKind kind, Consumer<JourneyUi.Site> apply) {
            super(Text.literal("Choose Core " + kind.name().toLowerCase(Locale.ROOT)));
            this.kind = kind;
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
            var matches = state.sites().stream().filter(site -> site.kind() == kind)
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
    private enum RoutePane { ROUTE, COSTS, DISCOVERY }
    private enum Page { ISLANDS("Islands"), ROUTES("Routes"), VESSEL("Vessel"), RULES("Rules"), READINESS("Readiness"); final String label; Page(String label) { this.label = label; } static Page of(String label) { for (Page page : values()) if (page.label.equals(label)) return page; return null; } }
    private static final class Draft {
        final List<Island> destinations = new ArrayList<>();
        final List<Route> routes = new ArrayList<>();
        final List<Component> components = new ArrayList<>();
        Vessel vessel;
        boolean allowAshore;
        boolean crewCanDepart;
        boolean shipRespawns;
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
                component.region = entry.region();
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
                draft.vessel.chests.addAll(value.chests());
                draft.vessel.respawnPoints.addAll(value.respawnPoints());
            }
            draft.allowAshore = config.allowAshore();
            draft.crewCanDepart = config.crewCanDepart();
            draft.shipRespawns = config.shipRespawns();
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
                required.add(new JourneyConfig.Component(component.label.trim(), blocks, component.region));
            }
            var registration = vessel == null ? null : new JourneyConfig.Vessel(vessel.name.trim(), vessel.initial.trim(), vessel.region,
                    vessel.regionRevision, vessel.stores.stream().map(Draft::position).toList(), vessel.chests, vessel.respawnPoints);
            return new String(new JourneyConfig(islands, paths, required, registration, allowAshore, crewCanDepart, shipRespawns).encode(), StandardCharsets.UTF_8);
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
    private static final class Vessel { String name,initial,region; long regionRevision; final List<Position> stores=new ArrayList<>(); final List<JourneyConfig.Attachment> chests=new ArrayList<>(); final List<JourneyConfig.Attachment> respawnPoints=new ArrayList<>(); Vessel(String name,String initial,String region,long revision){this.name=name;this.initial=initial;this.region=region;regionRevision=revision;} }
    private static final class Component { String label; JourneyConfig.Attachment region; final List<RequiredBlock> blocks=new ArrayList<>(); Component(String label){this.label=label;} }
    private static final class RequiredBlock { String id; final Position position; RequiredBlock(String id,int x,int y,int z){this.id=id;position=new Position(x,y,z);} }
    private static final class Position { int x,y,z; Position(int x,int y,int z){this.x=x;this.y=y;this.z=z;} }
}
