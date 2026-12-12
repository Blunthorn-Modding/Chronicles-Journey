package io.github.chronicle.journey;

import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

/** Local, typed organizer draft for a Journey expedition. The server validates every save. */
final class JourneyEditorScreen extends Screen {
    private static final int MAP_X = 1000;
    private static final int MAP_Y = 1000;
    private final Screen parent;
    private JourneyUi.Editor state;
    private Draft draft;
    private Page page = Page.ISLANDS;
    private int destination, route, cost, component, vesselEntry, pirateEntry, rulesEntry, sidebarOffset;
    private int costOffset, discoveryOffset;
    private int noteIndex, noteOffset;
    private int clueBook;
    private List<JourneyUi.LoreBook> clueBooks = List.of();
    private boolean islandNotes;
    private RoutePane routePane = RoutePane.ROUTE;
    private boolean addingCost;
    private String notice = "";
    private static final int FORM_WIDTH = 860;
    private final List<FieldLabel> fieldLabels = new ArrayList<>();
    private final List<ScrollArea> scrollAreas = new ArrayList<>();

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
        scrollAreas.clear();
        if (page == Page.CLUES) {
            var books = new LinkedHashMap<String, JourneyUi.LoreBook>();
            state.books().forEach(book -> books.put(book.id(), book));
            draft.bookClues.keySet().forEach(id -> books.putIfAbsent(id, new JourneyUi.LoreBook(id, id, "")));
            clueBooks = List.copyOf(books.values());
            clueBook = clamp(clueBook, clueBooks.size());
        }
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        var pages = Page.values();
        int tabSpace = panel - (pages.length - 1) * 2;
        int minimumTabs = 0;
        for (Page value : pages) minimumTabs += textRenderer.getWidth(value.label) + 8;
        int sparePerTab = (tabSpace - minimumTabs) / pages.length;
        int tabX = left;
        for (int i = 0; i < pages.length; i++) {
            Page value = pages[i];
            int tabWidth = i == pages.length - 1 ? left + panel - tabX : textRenderer.getWidth(value.label) + 8 + sparePerTab;
            var tabButton = button(value.label, tabX, top + 23, tabWidth,
                    () -> { page = value; sidebarOffset = 0; clearAndInit(); }, true);
            if (value == page) markSelected(tabButton);
            tabX += tabWidth + 2;
        }
        int bodyTop = top + 45;
        int sidebar = sidebarWidth();
        int detailsLeft = left + sidebar + 6;
        int detailsWidth = panel - sidebar - 6;
        addSidebar(left, bodyTop, sidebar, contentHeight());
        switch (page) {
            case ISLANDS -> islands(detailsLeft, bodyTop, detailsWidth);
            case CLUES -> clues(detailsLeft, bodyTop, detailsWidth);
            case ROUTES -> routes(detailsLeft, bodyTop, detailsWidth);
            case VESSEL -> vessel(detailsLeft, bodyTop, detailsWidth);
            case PIRATE_SHIP -> pirateShip(detailsLeft, bodyTop, detailsWidth);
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
        if (page != Page.RULES && !(page == Page.PIRATE_SHIP && draft.pirateShip != null)) {
            button(sidebarAddLabel(), x, y, width, this::addSidebarEntry, editable() && canAddSidebarEntry());
            rowsTop += 22;
        }
        if (page == Page.VESSEL && draft.vessel != null) {
            button("Add respawn Point", x, rowsTop, width, () -> chooseRespawn(draft.vessel),
                    draft.vessel.respawnPoints.size() < JourneyConfig.Vessel.MAX_RESPAWN_POINTS);
            rowsTop += 22;
        }
        if (page == Page.PIRATE_SHIP && draft.pirateShip != null) {
            button("Add guard Point", x, rowsTop, width, () -> choosePirateGuard(draft.pirateShip),
                    draft.pirateShip.guards.size() < PirateShip.MAX_GUARDS && editable());
            rowsTop += 22;
            button("Add cannon Point", x, rowsTop, width, () -> choosePirateCannon(draft.pirateShip),
                    draft.pirateShip.cannons.size() < PirateShip.MAX_CANNONS && editable());
            rowsTop += 22;
        }
        int listHeight = height - (rowsTop - y);
        addList(x, rowsTop, width, listHeight, entries, sidebarOffset, sidebarSelected(), true,
                this::selectSidebarEntry, value -> sidebarOffset = value,
                switch (page) {
                    case ROUTES -> index -> routeDescription(draft.routes.get(index));
                    case CLUES -> index -> bookLabel(clueBooks.get(index)) + "\n" + clueBooks.get(index).id();
                    default -> null;
                });
    }

    private int rows(int height, int entries) {
        int fullRows = Math.max(1, (height + 2) / 20);
        return entries <= fullRows ? fullRows : Math.max(1, (height - 18) / 20);
    }

    private void addList(int x, int y, int width, int height, List<String> entries, int requestedOffset, int selected, boolean canSelect,
                         IntConsumer pick, IntConsumer changeOffset, IntFunction<String> tooltip) {
        int rows = rows(height, entries.size());
        int maxOffset = Math.max(0, entries.size() - rows);
        int offset = Math.clamp(requestedOffset, 0, maxOffset);
        changeOffset.accept(offset);
        for (int row = 0; row < rows && offset + row < entries.size(); row++) {
            int index = offset + row;
            var item = button(entries.get(index), x, y + row * 20, width,
                    () -> { pick.accept(index); clearAndInit(); });
            item.active = canSelect && !pending;
            if (tooltip != null) item.setTooltip(Tooltip.of(Text.literal(tooltip.apply(index))));
            if (selected == index) markSelected(item);
        }
        if (maxOffset > 0) {
            IntConsumer scroll = step -> {
                int next = Math.clamp(offset + step, 0, maxOffset);
                if (offset != next) {
                    changeOffset.accept(next);
                    clearAndInit();
                }
            };
            scrollAreas.add(new ScrollArea(x, y, width, height, scroll));
            int controlsY = y + rows * 20;
            button("Up", x, controlsY, width / 2 - 2, () -> scroll.accept(-rows)).active = offset > 0;
            button("Down", x + width / 2 + 2, controlsY, width - width / 2 - 2,
                    () -> scroll.accept(rows)).active = offset < maxOffset;
        }
    }

    private List<String> sidebarEntries() {
        return switch (page) {
            case ISLANDS -> draft.destinations.stream().map(island -> island.label.isBlank() ? island.id : island.label).toList();
            case CLUES -> clueBooks.stream().map(book -> (draft.bookClues.containsKey(book.id()) ? "✓ " : "") + book.title()).toList();
            case ROUTES -> draft.routes.stream().map(path -> {
                String destinationLabel = islandLabel(path.to);
                boolean shared = draft.routes.stream().anyMatch(other -> other != path && other.to.equals(path.to));
                return shared ? destinationLabel + " ← " + islandLabel(path.from) : destinationLabel;
            }).toList();
            case VESSEL -> vesselEntries();
            case PIRATE_SHIP -> pirateEntries();
            case RULES -> List.of("Boarding", "Departure", "Respawns");
            case READINESS -> draft.components.stream().map(value -> value.label).toList();
        };
    }

    private String sidebarAddLabel() {
        return switch (page) {
            case ISLANDS -> "Add island";
            case CLUES -> "Find book";
            case ROUTES -> "Add route";
            case READINESS -> "Add component";
            case VESSEL -> draft.vessel == null ? "Register vessel" : "Add supply chest";
            case PIRATE_SHIP -> "Use custom ship";
            case RULES -> throw new IllegalStateException("Rules has no add action.");
        };
    }

    private boolean canAddSidebarEntry() {
        if (page == Page.CLUES) return !clueBooks.isEmpty();
        if (page == Page.ROUTES) return draft.destinations.size() >= 2;
        if (page == Page.VESSEL && draft.vessel != null) {
            return draft.vessel.stores.size() + draft.vessel.chests.size() < JourneyConfig.Vessel.MAX_STORES;
        }
        if (page == Page.PIRATE_SHIP && draft.pirateShip != null) return false;
        return true;
    }

    private void addSidebarEntry() {
        switch (page) {
            case ISLANDS -> {
                draft.destinations.add(new Island(nextId("island", draft.destinations.stream().map(island -> island.id).toList()),
                        "New island", "minecraft:overworld", "", 0, 500, 500));
                destination = draft.destinations.size() - 1;
                islandNotes = false;
            }
            case ROUTES -> {
                if (draft.destinations.size() < 2) { notice = "Add two islands before adding a route."; return; }
                draft.routes.add(new Route(nextId("route", draft.routes.stream().map(path -> path.id).toList()),
                        draft.destinations.get(0).id, draft.destinations.get(1).id));
                selectRoute(draft.routes.size() - 1);
                routePane = RoutePane.ROUTE;
                sidebarOffset = route;
            }
            case CLUES -> {
                var choices = clueBooks.stream().map(book -> new PickerChoice<>(book, bookLabel(book), book.id())).toList();
                client.setScreen(new ChoicePicker<>("Find a lore book", "Filter by title, author or ID", choices, book -> {
                    clueBook = clueBooks.indexOf(book);
                    sidebarOffset = clueBook;
                }));
                return;
            }
            case READINESS -> { draft.components.add(new Component("New component")); component = draft.components.size() - 1; }
            case VESSEL -> {
                if (draft.vessel != null) {
                    chooseContainer(draft.vessel);
                    return;
                }
                draft.vessel = new Vessel("Wayfarer", firstIsland(), "", 0);
            }
            case PIRATE_SHIP -> pickSite(JourneyUi.SiteKind.REGION, site -> {
                draft.pirateShip = new PirateShipDraft();
                draft.pirateShip.region = new JourneyConfig.Attachment(site.id(), site.revision());
                pirateEntry = 0;
            });
            case RULES -> { }
        }
        clearAndInit();
    }

    private void selectSidebarEntry(int selected) {
        switch (page) {
            case ISLANDS -> {
                destination = selected;
                noteIndex = 0;
                noteOffset = 0;
                if (selectedIsland().notes.isEmpty()) islandNotes = false;
            }
            case CLUES -> clueBook = selected;
            case ROUTES -> selectRoute(selected);
            case VESSEL -> vesselEntry = selected;
            case PIRATE_SHIP -> pirateEntry = selected;
            case RULES -> rulesEntry = selected;
            case READINESS -> component = selected;
        }
    }

    private void selectRoute(int selected) {
        route = selected;
        cost = 0;
        costOffset = 0;
        discoveryOffset = 0;
        addingCost = false;
    }

    private String routeDescription(Route value) {
        String endpoints = islandLabel(value.from) + " → " + islandLabel(value.to);
        boolean duplicate = draft.routes.stream().anyMatch(other -> other != value
                && other.from.equals(value.from) && other.to.equals(value.to));
        return duplicate ? endpoints + "\n" + value.id : endpoints;
    }

    private int sidebarSelected() {
        return switch (page) {
            case ISLANDS -> destination;
            case CLUES -> clueBook;
            case ROUTES -> route;
            case VESSEL -> vesselEntry;
            case PIRATE_SHIP -> pirateEntry;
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

    private List<String> pirateEntries() {
        if (draft.pirateShip == null) return List.of();
        var entries = new ArrayList<String>();
        entries.add("Pirate ship");
        draft.pirateShip.guards.forEach(point -> entries.add("Guard: " + point.id()));
        draft.pirateShip.cannons.forEach(point -> entries.add("Cannon: " + point.id()));
        return List.copyOf(entries);
    }

    private void islands(int x, int y, int width) {
        destination = clamp(destination, draft.destinations.size());
        if (selectedIsland() == null) return;
        Island island = selectedIsland();
        if (islandNotes) {
            islandNotes(island, x, y, width);
            return;
        }
        int half = Math.max(80, (width - 4) / 2);
        input(x, y, half, "Island ID", island.id, value -> renameIsland(island, value));
        input(x + half + 4, y, width - half - 4, "Island name", island.label, value -> island.label = value);
        input(x, y + 27, half, "Dimension", island.dimension, value -> island.dimension = value);
        button("Landing Point: " + pointLabel(island.point), x + half + 4, y + 27, width - half - 4, () -> choosePoint(island), editable());
        input(x, y + 54, half, "Chart X", Integer.toString(island.x), value -> island.x = coordinate(value, island.x));
        input(x + half + 4, y + 54, half - 4, "Chart Y", Integer.toString(island.y), value -> island.y = coordinate(value, island.y));
        if (island.notes.isEmpty()) {
            button("Delete island", x, y + 81, width, this::deleteIsland, editable());
        } else {
            button("Notes", x, y + 81, half, () -> { islandNotes = true; clearAndInit(); }).active = !pending;
            button("Delete island", x + half + 4, y + 81, width - half - 4, this::deleteIsland, editable());
        }
        mapHint = "Click the chart to place " + island.label + ".";
    }

    private void islandNotes(Island island, int x, int y, int width) {
        int listWidth = routeSidebarWidth(width);
        int right = x + listWidth + 6;
        int detailWidth = width - listWidth - 6;
        int body = y + 24;
        button("Island details", x, y, listWidth, () -> { islandNotes = false; clearAndInit(); }).active = !pending;
        fieldLabels.add(new FieldLabel(islandLabel(island.id), right, y + 5, detailWidth));
        noteIndex = clamp(noteIndex, island.notes.size());
        addList(x, body, listWidth, footerY() - body - 5,
                island.notes.stream().map(note -> note.title.isBlank() ? "Untitled note" : note.title).toList(),
                noteOffset, noteIndex, true, index -> noteIndex = index, offset -> noteOffset = offset,
                index -> island.notes.get(index).title);
        if (island.notes.isEmpty()) return;
        NoteDraft note = island.notes.get(noteIndex);
        input(right, body, detailWidth, "Title", note.title, JourneyConfig.MAX_NOTE_TITLE, value -> note.title = value);
        button(note.kind.label, right, body + 27, detailWidth, () -> {
            var kinds = JourneyConfig.NoteKind.values();
            note.kind = kinds[(note.kind.ordinal() + 1) % kinds.length];
            clearAndInit();
        });
        String clue = note.discovery == null ? "Choose clue" : "Clue: " + state.discoveryChoices().stream()
                .filter(choice -> choice.event().equals(note.discovery.event()) && choice.book().equals(note.discovery.book()))
                .map(JourneyUi.DiscoveryChoice::eventLabel).findFirst().orElse(note.discovery.event());
        button(clue, right, body + 49, detailWidth, () -> pickNoteClue(note));
        int deleteY = footerY() - 23;
        fieldLabels.add(new FieldLabel("Note text", right, body + 72, detailWidth));
        if (editable() && !pending) {
            var bodyField = addDrawableChild(EditBoxWidget.builder().x(right).y(body + 82).hasBackground(true)
                    .build(textRenderer, detailWidth, Math.max(12, deleteY - body - 85), Text.literal("Note text")));
            bodyField.setMaxLength(JourneyConfig.MAX_NOTE_TEXT);
            bodyField.setText(note.text);
            bodyField.setScrollY(0);
            bodyField.setChangeListener(value -> note.text = value);
        } else {
            fieldLabels.add(new FieldLabel(note.text, right, body + 83, detailWidth, true));
        }
        button("Delete note", right, deleteY, detailWidth, () -> {
            island.notes.remove(noteIndex);
            if (island.notes.isEmpty()) islandNotes = false;
            clearAndInit();
        });
    }

    private void clues(int x, int y, int width) {
        if (clueBooks.isEmpty()) {
            fieldLabels.add(new FieldLabel("Create a lore book in Core’s Books & Lore first.", x, y + 5, width, true));
            return;
        }
        var book = clueBooks.get(clueBook);
        String island = draft.bookClues.get(book.id());
        fieldLabels.add(new FieldLabel(bookLabel(book), x, y + 5, width));
        fieldLabels.add(new FieldLabel(island == null ? "Choose the island this book will reveal." : "Reveals " + islandLabel(island),
                x, y + 22, width, true));
        var choices = draft.destinations.stream()
                .filter(destination -> draft.vessel == null || !destination.id.equals(draft.vessel.initial))
                .map(destination -> new PickerChoice<>(destination.id, islandLabel(destination.id), destination.id)).toList();
        boolean available = state.books().contains(book);
        button(island == null ? "Mark as clue" : "Change island", x, y + 49, width, () -> {
            client.setScreen(new ChoicePicker<>("Choose the island to reveal", "Filter by island name or ID", choices,
                    id -> draft.bookClues.put(book.id(), id)));
        }, !choices.isEmpty() && available);
        if (island != null) {
            button("Remove clue", x, y + 71, width, () -> { draft.bookClues.remove(book.id()); clearAndInit(); });
        }
        String hint = !available ? "This book is missing from Books & Lore."
                : choices.isEmpty() ? "Add an island other than the initial dock first."
                : "The crew discovers the island by opening this book in play.";
        fieldLabels.add(new FieldLabel(hint, x, y + 101, width, true));
    }

    private static String bookLabel(JourneyUi.LoreBook book) {
        return book.author().isBlank() ? book.title() : book.title() + " by " + book.author();
    }

    private String mapHint = "";

    private void routes(int x, int y, int width) {
        route = clamp(route, draft.routes.size());
        if (selectedRoute() == null) return;
        Route value = selectedRoute();
        for (var pane : RoutePane.values()) {
            int index = pane.ordinal();
            int start = width * index / 3;
            int end = width * (index + 1) / 3;
            var tab = button(pane.label, x + start, y, end - start - (index < 2 ? 2 : 0), () -> {
                routePane = pane;
                clearAndInit();
            });
            tab.active = !pending;
            if (routePane == pane) markSelected(tab);
        }
        int body = y + 24;
        int listWidth = routeSidebarWidth(width);
        int right = x + listWidth + 6;
        int rightWidth = width - listWidth - 6;
        int listHeight = footerY() - body - 5;
        switch (routePane) {
            case ROUTE -> {
                int half = (width - 4) / 2;
                input(x, body, half, "Route ID", value.id, v -> value.id = v);
                input(x + half + 4, body, width - half - 4, "Distance", Integer.toString(value.distance), v -> value.distance = bounded(v, 1, 1000, value.distance));
                button("From: " + islandLabel(value.from), x, body + 27, half, () -> { value.from = nextIsland(value.from, value.to); clearAndInit(); });
                button("To: " + islandLabel(value.to), x + half + 4, body + 27, width - half - 4, () -> { value.to = nextIsland(value.to, value.from); clearAndInit(); });
                routeDanger(value, x, body + 49, half, width - half - 4);
                boolean pirates = value.danger != null && value.danger.level() == RouteDanger.Level.PIRATES;
                button("Delete route", x + (pirates ? 0 : half + 4), body + (pirates ? 98 : 75), pirates ? half : width - half - 4, () -> {
                    draft.routes.remove(route);
                    selectRoute(clamp(route, draft.routes.size()));
                    clearAndInit();
                });
            }
            case COSTS -> {
                costList(value, x, body, listWidth, listHeight);
                costDetails(value, right, body, rightWidth);
            }
            case DISCOVERY -> {
                discoveryList(value, x, body, listWidth, listHeight);
                discoveryDetails(value, right, body, rightWidth);
            }
        }
    }

    private void routeDanger(Route route, int x, int y, int left, int right) {
        var danger = route.danger;
        var level = danger == null ? null : danger.level();
        var selector = button("Danger: " + (level == null ? "Off" : level.label), x, y + 6, left, () -> {
            var next = level == null ? RouteDanger.Level.LOW : switch (level) {
                case LOW -> RouteDanger.Level.MEDIUM;
                case MEDIUM -> RouteDanger.Level.HIGH;
                case HIGH -> RouteDanger.Level.PIRATES;
                case PIRATES -> null;
            };
            route.danger = next == null ? null : new RouteDanger(next, next.defaultChance, danger != null && danger.unknown());
            clearAndInit();
        });
        if (danger == null) return;
        selector.setTooltip(Tooltip.of(Text.literal(level.label + " danger. Possible encounters: " + level.forecast())));
        input(x + left + 4, y, right, "Incident chance (%)", Integer.toString(danger.chance()), 3,
                text -> route.danger = new RouteDanger(level, bounded(text, 0, 100, route.danger.chance()), route.danger.unknown(), route.danger.raidSeconds()));
        var disclosure = button(danger.unknown() ? "Crew: Unknown" : "Crew: Known", x, y + 26, left, () -> {
            route.danger = new RouteDanger(level, route.danger.chance(), !route.danger.unknown(), route.danger.raidSeconds());
            clearAndInit();
        });
        disclosure.setTooltip(Tooltip.of(Text.literal("Choose whether the crew sees the danger level or Unknown.")));
        if (level == RouteDanger.Level.PIRATES) {
            input(x + left + 4, y + 24, right, "Boarding time (seconds)", Integer.toString(danger.raidSeconds()), 4,
                    text -> route.danger = new RouteDanger(level, route.danger.chance(), route.danger.unknown(),
                            bounded(text, RouteDanger.MIN_RAID_SECONDS, RouteDanger.MAX_RAID_SECONDS, route.danger.raidSeconds())));
        }
    }

    private int routeSidebarWidth(int width) {
        return Math.clamp(width * 2 / 5, 85, 165);
    }

    private void costList(Route value, int x, int y, int width, int height) {
        cost = clamp(cost, value.costs.size());
        var add = button("Add cost", x, y, width, () -> { addingCost = true; clearAndInit(); },
                value.costs.size() < JourneyConfig.MAX_ROUTE_COSTS);
        if (addingCost) markSelected(add);
        addList(x, y + 22, width, height - 22, value.costs.stream().map(this::costLabel).toList(),
                costOffset, addingCost ? -1 : cost, true, index -> { cost = index; addingCost = false; },
                offset -> costOffset = offset, null);
    }

    private void costDetails(Route value, int x, int y, int width) {
        Cost supply = selectedCost();
        if (addingCost) {
            button("Fuel (coal)", x, y, width, () -> addCost(value, "minecraft:coal", JourneyConfig.Basis.DISTANCE));
            button("Food", x, y + 22, width, () -> addCost(value, JourneyConfig.FOOD_POOL, JourneyConfig.Basis.DISTANCE_TRAVELER));
            button("Other item", x, y + 44, width, () -> addCost(value, "", JourneyConfig.Basis.FIXED));
            button("Cancel", x, y + 70, width, () -> { addingCost = false; clearAndInit(); });
            return;
        }
        if (supply == null) {
            fieldLabels.add(new FieldLabel("Free passage", x, y + 5, width));
            return;
        }
        boolean foodPool = supply.item.equals(JourneyConfig.FOOD_POOL);
        input(x, y, width, foodPool ? "Food tag" : "Item ID", supply.item, v -> supply.item = v);
        int half = (width - 4) / 2;
        input(x, y + 27, half, "Amount", Integer.toString(supply.count), v -> supply.count = positive(v, supply.count));
        String unit = supply.unit.equals("stacks") ? "Stacks" : "Items";
        button(unit, x + half + 4, y + 35, width - half - 4, () -> {
            supply.unit = supply.unit.equals("items") ? "stacks" : "items";
            clearAndInit();
        });
        String scope = switch (supply.basis) {
            case FIXED -> "Fixed cost";
            case DISTANCE -> "Per distance";
            case TRAVELER -> "Per traveler";
            case DISTANCE_TRAVELER -> "Distance × crew";
        };
        button(scope, x, y + 57, width, () -> { supply.basis = nextBasis(supply.basis); clearAndInit(); });
        button("Remove cost", x, y + 79, width, () -> {
            value.costs.remove(cost);
            cost = clamp(cost, value.costs.size());
            clearAndInit();
        });
    }

    private void addCost(Route route, String item, JourneyConfig.Basis basis) {
        for (int index = 0; index < route.costs.size(); index++) {
            if (route.costs.get(index).item.equals(item)) {
                selectCost(index);
                return;
            }
        }
        if (route.costs.size() >= JourneyConfig.MAX_ROUTE_COSTS) return;
        route.costs.add(new Cost(item, 1, "items", basis));
        selectCost(route.costs.size() - 1);
    }

    private void selectCost(int selected) {
        cost = selected;
        costOffset = selected;
        addingCost = false;
        clearAndInit();
    }

    private void discoveryList(Route value, int x, int y, int width, int height) {
        var always = button("No extra clue", x, y, width, () -> {
            value.event = "";
            value.book = "";
            clearAndInit();
        });
        if (value.event.isBlank()) markSelected(always);
        var choices = state.discoveryChoices();
        int selected = -1;
        for (int index = 0; index < choices.size(); index++) {
            var choice = choices.get(index);
            if (choice.event().equals(value.event) && choice.book().equals(value.book)) {
                selected = index;
                break;
            }
        }
        addList(x, y + 22, width, height - 22, choices.stream().map(JourneyUi.DiscoveryChoice::eventLabel).toList(),
                discoveryOffset, selected, editable(), index -> {
                    var choice = choices.get(index);
                    value.event = choice.event();
                    value.book = choice.book();
                }, offset -> discoveryOffset = offset, index -> choices.get(index).eventLabel() + "\n" + choices.get(index).bookLabel());
    }

    private void discoveryDetails(Route value, int x, int y, int width) {
        if (value.event.isBlank()) {
            fieldLabels.add(new FieldLabel("Visible when both islands are known.", x, y + 5, width, true));
            return;
        }
        var choice = state.discoveryChoices().stream()
                .filter(entry -> entry.event().equals(value.event) && entry.book().equals(value.book)).findFirst();
        fieldLabels.add(new FieldLabel("Event", x, y + 5, width));
        fieldLabels.add(new FieldLabel(choice.map(JourneyUi.DiscoveryChoice::eventLabel).orElse(value.event), x, y + 16, width));
        fieldLabels.add(new FieldLabel("Clue book", x, y + 32, width));
        fieldLabels.add(new FieldLabel(choice.map(JourneyUi.DiscoveryChoice::bookLabel).orElse(value.book), x, y + 43, width));
        String help = choice.map(entry -> (entry.onOpening() ? "Book opened" : "Book found")
                + " triggers the Event. The route appears after the Event completes.")
                .orElse("This saved Event and book pairing is unavailable. Check it in Core Events or choose another.");
        fieldLabels.add(new FieldLabel(help, x, y + 61, width, true));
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

    private void pirateShip(int x, int y, int width) {
        if (draft.pirateShip == null) {
            fieldLabels.add(new FieldLabel("Built-in pirate ship", x, y + 5, width));
            fieldLabels.add(new FieldLabel("Journey places its temporary raider, standard loot barrel, two cannons and guards.", x, y + 21, width, true));
            fieldLabels.add(new FieldLabel("Use custom ship to select a Core Region containing your build.", x, y + 48, width, true));
            return;
        }
        PirateShipDraft value = draft.pirateShip;
        pirateEntry = clamp(pirateEntry, pirateEntries().size());
        if (pirateEntry == 0) {
            fieldLabels.add(new FieldLabel("Your built pirate ship", x, y + 5, width));
            button("Use built-in pirate ship", x, y + 24, width, () -> {
                draft.pirateShip = null;
                pirateEntry = 0;
                clearAndInit();
            }, editable());
            button("Ship Region: " + attachmentLabel(value.region, "Choose Region"), x, y + 48, width,
                    () -> choosePirateRegion(value), editable());
            button("Recapture ship", x, y + 72, width, () -> {
                value.capture = null;
                clearAndInit();
            }, editable() && value.region != null);
            String capture = value.capture == null ? "Save expedition to capture the ship and its current loot."
                    : "Captured pirate ship is ready for the next raid.";
            fieldLabels.add(new FieldLabel(capture, x, y + 96, width, true));
            fieldLabels.add(new FieldLabel("Fill chests or barrels in the Region for loot. Guard and cannon Points need clear deck tiles.", x, y + 121, width, true));
            return;
        }
        int cannonStart = 1 + value.guards.size();
        if (pirateEntry < cannonStart) {
            int index = pirateEntry - 1;
            JourneyConfig.Attachment point = value.guards.get(index);
            fieldLabels.add(new FieldLabel("Axe guard spawn Point: " + point.id(), x, y + 5, width));
            fieldLabels.add(new FieldLabel("One vindicator spawns here when the pirate ship arrives.", x, y + 21, width, true));
            button("Remove guard Point", x, y + 54, width, () -> {
                value.guards.remove(index);
                value.capture = null;
                pirateEntry = Math.max(0, pirateEntry - 1);
                clearAndInit();
            }, editable());
        } else {
            int index = pirateEntry - cannonStart;
            JourneyConfig.Attachment point = value.cannons.get(index);
            fieldLabels.add(new FieldLabel("Cannon Point: " + point.id(), x, y + 5, width));
            fieldLabels.add(new FieldLabel("One pillager fires a cannonball from this point.", x, y + 21, width, true));
            button("Remove cannon Point", x, y + 54, width, () -> {
                value.cannons.remove(index);
                value.capture = null;
                pirateEntry = Math.max(0, pirateEntry - 1);
                clearAndInit();
            }, editable());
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
        button("Component Region: " + attachmentLabel(value.region, "Choose Region"), x, y + 27, width, () -> chooseComponentRegion(value), editable());
        button("Recapture region", x, y + 51, width, () -> { value.blocks.clear(); clearAndInit(); }, editable() && value.region != null);
        input(x, y + 76, half, "Minimum (%)", value.minimumPercent, 3, v -> value.minimumPercent = v);
        input(x + half + 4, y + 76, width - half - 4, "Replacement tag", value.replacementTag, 129,
                v -> value.replacementTag = v);
        if (!value.blocks.isEmpty()) {
            String baseline = "Baseline: " + value.blocks.size() + " block checks";
            fieldLabels.add(new FieldLabel(baseline, x, y + 105, width));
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

    private void choosePirateRegion(PirateShipDraft value) {
        pickSite(JourneyUi.SiteKind.REGION, site -> {
            value.region = new JourneyConfig.Attachment(site.id(), site.revision());
            value.capture = null;
        });
    }

    private void choosePirateGuard(PirateShipDraft value) {
        pickSite(JourneyUi.SiteKind.POINT, site -> {
            if (value.uses(site.id())) {
                notice = "Each pirate marker Point can have one role.";
                return;
            }
            value.guards.add(new JourneyConfig.Attachment(site.id(), site.revision()));
            value.capture = null;
        });
    }

    private void choosePirateCannon(PirateShipDraft value) {
        pickSite(JourneyUi.SiteKind.POINT, site -> {
            if (value.uses(site.id())) {
                notice = "Each pirate marker Point can have one role.";
                return;
            }
            value.cannons.add(new JourneyConfig.Attachment(site.id(), site.revision()));
            value.capture = null;
        });
    }

    private void pickSite(JourneyUi.SiteKind kind, Consumer<JourneyUi.Site> apply) {
        String kindName = kind.name().toLowerCase(Locale.ROOT);
        var choices = state.sites().stream().filter(site -> site.kind() == kind)
                .map(site -> new PickerChoice<>(site, site.id() + " · " + site.dimension(), "")).toList();
        if (choices.isEmpty()) {
            notice = "Create a Core " + kindName + " before assigning it.";
            return;
        }
        client.setScreen(new ChoicePicker<>("Choose Core " + kindName, "Filter by ID or dimension", choices, apply));
    }

    private void pickNoteClue(NoteDraft note) {
        var choices = state.discoveryChoices().stream().map(choice -> new PickerChoice<>(choice,
                choice.eventLabel() + " · " + choice.bookLabel(), (choice.onOpening() ? "Book opened" : "Book found")
                + "\n" + choice.event() + "\n" + choice.book())).toList();
        if (choices.isEmpty()) {
            notice = "Create an enabled, once-per-campaign Book found or Book opened Event in Core.";
            return;
        }
        client.setScreen(new ChoicePicker<>("Choose a book clue", "Filter by Event or book", choices,
                choice -> note.discovery = new JourneyConfig.Discovery(choice.event(), choice.book())));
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
    private void deleteIsland() {
        Island value = selectedIsland();
        if (value == null) return;
        long connected = draft.routes.stream().filter(path -> path.from.equals(value.id) || path.to.equals(value.id)).count();
        if (connected > 0) {
            notice = "Remove the " + connected + " connected route" + (connected == 1 ? "" : "s") + " before deleting this island.";
        } else if (draft.vessel != null && draft.vessel.initial.equals(value.id)) {
            notice = "Choose another initial vessel dock before deleting this island.";
        } else {
            draft.bookClues.values().removeIf(island -> island.equals(value.id));
            draft.destinations.remove(destination);
            destination = clamp(destination, draft.destinations.size());
        }
        clearAndInit();
    }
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
        draft.bookClues.replaceAll((book, islandId) -> islandId.equals(previous) ? next : islandId);
        notice = "";
    }
    private static String nextId(String prefix,List<String> existing) { int index=1;while(existing.contains(prefix+"_"+index))index++;return prefix+"_"+index; }
    private String costLabel(Cost value) {
        if (value.item.equals(JourneyConfig.FOOD_POOL)) return "Food";
        if (value.item.isBlank()) return "New item cost";
        var id = Identifier.tryParse(value.item);
        var item = id == null ? Items.AIR : Registries.ITEM.get(id);
        return item == Items.AIR ? value.item : item.getName().getString();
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
        input(x, y, width, hint, value, 128, changed);
    }

    private void input(int x, int y, int width, String hint, String value, int maxLength, Consumer<String> changed) {
        int fieldWidth = Math.max(1, width);
        fieldLabels.add(new FieldLabel(hint, x, y, fieldWidth));
        var field = addDrawableChild(new TextFieldWidget(textRenderer, x, y + 9, fieldWidth, 14, Text.literal(hint)));
        field.setMaxLength(maxLength);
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
        if (editable() && !pending && page == Page.ISLANDS && !islandNotes && selectedIsland() != null && click.button() == 0) {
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
        if (verticalAmount != 0) {
            for (var area : scrollAreas) {
                if (area.contains(mouseX, mouseY)) {
                    area.scroll().accept(-(int) Math.signum(verticalAmount));
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int panel = panelWidth(), left = panelLeft(), top = panelTop();
        context.drawGuiTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED, net.minecraft.util.Identifier.ofVanilla("popup/background"), left - 6, top - 6, panel + 12, footerY() - top + 27);
        context.drawTextWithShadow(textRenderer, title, left, top + 5, 0xFFFFFFFF);
        int sidebar = sidebarWidth();
        context.fill(left + sidebar + 2, top + 45, left + sidebar + 3, footerY() - 4, 0xFF64716A);
        if (page == Page.ROUTES && selectedRoute() != null && routePane != RoutePane.ROUTE) {
            int divider = left + sidebar + 8 + routeSidebarWidth(panel - sidebar - 6);
            context.fill(divider, top + 69, divider + 1, footerY() - 4, 0xFF64716A);
        }
        if (page == Page.ISLANDS && !islandNotes) drawMap(context, left + sidebar + 6, top + 150, panel - sidebar - 6, mapHeight());
        for (var label : fieldLabels) {
            if (label.wrap()) {
                int row = label.y();
                for (var line : textRenderer.wrapLines(Text.literal(label.text()), label.width())) {
                    if (row + 9 > footerY()) break;
                    context.drawTextWithShadow(textRenderer, line, label.x(), row, 0xFFBDCBC5);
                    row += 11;
                }
            } else {
                context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(label.text(), label.width()), label.x(), label.y(), 0xFFBDCBC5);
            }
        }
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

    private record PickerChoice<T>(T value, String label, String detail) {}

    /** A filterable picker for Core's site and book clue catalogues. */
    private final class ChoicePicker<T> extends Screen {
        private final Consumer<T> apply;
        private final List<PickerChoice<T>> choices;
        private final String prompt;
        private String query = "";
        private int offset;

        ChoicePicker(String title, String prompt, List<PickerChoice<T>> choices, Consumer<T> apply) {
            super(Text.literal(title));
            this.choices = choices;
            this.prompt = prompt;
            this.apply = apply;
        }

        @Override protected void init() {
            int panel = Math.min(360, width - 20);
            int x = (width - panel) / 2;
            int y = Math.max(12, (height - 274) / 2);
            var filter = addDrawableChild(new TextFieldWidget(textRenderer, x, y + 24, panel, 18, Text.literal(prompt)));
            filter.setPlaceholder(Text.literal(prompt));
            filter.setMaxLength(128);
            filter.setText(query);
            filter.setChangedListener(value -> { query = value; offset = 0; clearAndInit(); });
            setInitialFocus(filter);
            String needle = query.toLowerCase(Locale.ROOT);
            var matches = choices.stream().filter(choice -> (choice.label() + " " + choice.detail())
                    .toLowerCase(Locale.ROOT).contains(needle)).toList();
            int rows = Math.max(1, Math.min(8, (height - y - 100) / 20));
            offset = Math.clamp(offset, 0, Math.max(0, matches.size() - rows));
            for (int i = 0; i < rows && offset + i < matches.size(); i++) {
                var match = matches.get(offset + i);
                var choice = addDrawableChild(ButtonWidget.builder(Text.literal(textRenderer.trimToWidth(match.label(), panel - 8)), ignored -> {
                    apply.accept(match.value());
                    close();
                }).dimensions(x, y + 48 + i * 20, panel, 18).build());
                choice.setTooltip(Tooltip.of(Text.literal(match.label() + (match.detail().isEmpty() ? "" : "\n" + match.detail()))));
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

    private record FieldLabel(String text, int x, int y, int width, boolean wrap) {
        FieldLabel(String text, int x, int y, int width) { this(text, x, y, width, false); }
    }

    private record ScrollArea(int x, int y, int width, int height, IntConsumer scroll) {
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        }
    }

    private enum RoutePane {
        ROUTE("Route"), COSTS("Costs"), DISCOVERY("Discovery");
        final String label;
        RoutePane(String label) { this.label = label; }
    }
    private enum Page { ISLANDS("Islands"), ROUTES("Routes"), CLUES("Clues"), VESSEL("Vessel"), PIRATE_SHIP("Pirate ship"), RULES("Rules"), READINESS("Readiness"); final String label; Page(String label) { this.label = label; } static Page of(String label) { for (Page page : values()) if (page.label.equals(label)) return page; return null; } }
    private static final class Draft {
        final List<Island> destinations = new ArrayList<>();
        final List<Route> routes = new ArrayList<>();
        final List<Component> components = new ArrayList<>();
        final Map<String, String> bookClues = new LinkedHashMap<>();
        Vessel vessel;
        PirateShipDraft pirateShip;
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
                var island = new Island(destination.id(), destination.label(), destination.dimension(),
                        destination.landingPoint(), destination.pointRevision(), destination.x(), destination.y());
                for (var note : destination.notes()) {
                    island.notes.add(new NoteDraft(note.kind(), note.title(), note.text(), note.discovery()));
                }
                draft.destinations.add(island);
            }
            for (var passage : config.routes()) {
                var route = new Route(passage.id(), passage.from(), passage.to());
                route.distance = passage.distance();
                route.danger = passage.danger();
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
                component.minimumPercent = Integer.toString(entry.minimumPercent());
                component.replacementTag = entry.replacementTag() == null ? "" : "#" + entry.replacementTag();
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
            if (config.pirateShip() != null) {
                var design = config.pirateShip();
                draft.pirateShip = new PirateShipDraft();
                draft.pirateShip.region = design.region();
                draft.pirateShip.guards.addAll(design.guards());
                draft.pirateShip.cannons.addAll(design.cannons());
                draft.pirateShip.capture = design.capture();
            }
            draft.allowAshore = config.allowAshore();
            draft.crewCanDepart = config.crewCanDepart();
            draft.shipRespawns = config.shipRespawns();
            draft.bookClues.putAll(config.bookClues());
            return draft;
        }

        String encode() {
            var islands = new LinkedHashMap<String, JourneyConfig.Destination>();
            for (var island : destinations) {
                String id = island.id.trim();
                var notes = island.notes.stream().map(note -> note.encode(island.label)).toList();
                var destination = new JourneyConfig.Destination(id, island.label.trim(), island.dimension.trim(),
                        island.point, island.pointRevision, island.x, island.y, notes);
                if (islands.putIfAbsent(id, destination) != null) throw new IllegalArgumentException("Duplicate island ID: " + id);
            }
            var paths = new ArrayList<JourneyConfig.Route>();
            for (var route : routes) {
                var supplies = route.costs.stream().map(cost -> new JourneyConfig.Cost(cost.item.trim(), cost.count,
                        cost.unit.equals("stacks"), cost.basis)).toList();
                var discovery = route.event.isBlank() && route.book.isBlank() ? null
                        : new JourneyConfig.Discovery(route.event.trim(), route.book.trim());
                paths.add(new JourneyConfig.Route(route.id.trim(), route.from.trim(), route.to.trim(), route.distance, supplies, discovery, route.danger));
            }
            var required = new ArrayList<JourneyConfig.Component>();
            for (var component : components) {
                var blocks = component.blocks.stream().map(block -> new JourneyConfig.RequiredBlock(position(block.position), block.id.trim())).toList();
                required.add(component.encode(blocks));
            }
            var registration = vessel == null ? null : new JourneyConfig.Vessel(vessel.name.trim(), vessel.initial.trim(), vessel.region,
                    vessel.regionRevision, vessel.stores.stream().map(Draft::position).toList(), vessel.chests, vessel.respawnPoints);
            PirateShip.Design pirateDesign = pirateShip == null ? null
                    : new PirateShip.Design(pirateShip.region, pirateShip.guards, pirateShip.cannons, pirateShip.capture);
            return new String(new JourneyConfig(islands, paths, required, registration, allowAshore, crewCanDepart, shipRespawns,
                    bookClues, pirateDesign).encode(), StandardCharsets.UTF_8);
        }

        private static BlockPosition position(Position position) {
            return new BlockPosition(position.x, position.y, position.z);
        }
    }
    private static final class Island {
        String id, label, dimension, point;
        long pointRevision;
        int x, y;
        final List<NoteDraft> notes = new ArrayList<>();

        Island(String id, String label, String dimension, String point, long pointRevision, int x, int y) {
            this.id = id;
            this.label = label;
            this.dimension = dimension;
            this.point = point;
            this.pointRevision = pointRevision;
            this.x = x;
            this.y = y;
        }
    }

    private static final class NoteDraft {
        JourneyConfig.NoteKind kind;
        String title;
        String text;
        JourneyConfig.Discovery discovery;

        NoteDraft(JourneyConfig.NoteKind kind, String title, String text, JourneyConfig.Discovery discovery) {
            this.kind = kind;
            this.title = title;
            this.text = text;
            this.discovery = discovery;
        }

        JourneyConfig.Note encode(String islandLabel) {
            if (title.isBlank() || text.isBlank() || discovery == null) {
                throw new IllegalArgumentException(islandLabel + " has a note that needs a title, text and book clue.");
            }
            return new JourneyConfig.Note(kind, title.strip(), text.replace('\n', ' ').replace('\r', ' ').strip(), discovery);
        }
    }
    private static final class Route {
        String id, from, to, event = "", book = "";
        int distance = 1;
        RouteDanger danger;
        final List<Cost> costs = new ArrayList<>();

        Route(String id, String from, String to) { this.id = id; this.from = from; this.to = to; }
    }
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
    private static final class PirateShipDraft {
        JourneyConfig.Attachment region;
        final List<JourneyConfig.Attachment> guards = new ArrayList<>();
        final List<JourneyConfig.Attachment> cannons = new ArrayList<>();
        String capture;

        boolean uses(String id) {
            return guards.stream().anyMatch(marker -> marker.id().equals(id))
                    || cannons.stream().anyMatch(marker -> marker.id().equals(id));
        }
    }
    private static final class Component {
        String label;
        JourneyConfig.Attachment region;
        String minimumPercent = "100";
        String replacementTag = "";
        final List<RequiredBlock> blocks = new ArrayList<>();

        Component(String label) { this.label = label; }

        JourneyConfig.Component encode(List<JourneyConfig.RequiredBlock> captured) {
            if (!minimumPercent.matches("[0-9]{1,3}")) {
                throw new IllegalArgumentException("Enter a minimum integrity from 1 to 100 for " + label + ".");
            }
            String tag = replacementTag.trim();
            if (tag.startsWith("#")) tag = tag.substring(1);
            return new JourneyConfig.Component(label.trim(), captured, region, Integer.parseInt(minimumPercent),
                    tag.isEmpty() ? null : tag);
        }
    }
    private static final class RequiredBlock { String id; final Position position; RequiredBlock(String id,int x,int y,int z){this.id=id;position=new Position(x,y,z);} }
    private static final class Position { int x,y,z; Position(int x,int y,int z){this.x=x;this.y=y;this.z=z;} }
}
