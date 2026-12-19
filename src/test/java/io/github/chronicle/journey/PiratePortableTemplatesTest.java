package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.loot.LootEntry;
import io.github.chronicle.core.loot.LootType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PiratePortableTemplatesTest {
    private static final AreaSnapshot HULL = new AreaSnapshot(
            new AreaBounds("pirate_template", "minecraft:overworld", 1, new BlockPosition(0, 0, 0), new BlockPosition(1, 1, 1)),
            List.of("{\"Name\":\"minecraft:air\"}"), new int[8], Map.of());
    private static final LootType TABLE = new LootType("journey:pirate_review", "Cargo", "Ordinary pirate cargo", 1, 0,
            List.of(new LootEntry("minecraft:coal", 100, 2, 4, "{}")));

    @Test
    void portableCodecKeepsRelativeGuardsAndLootDefinitions() {
        var template = new PiratePortableTemplates.Template("raider", HULL,
                List.of(new PiratePortableTemplates.Guard(0.5, 1, 0.5, 90, 0)),
                List.of(new PiratePortableTemplates.Loot(4, TABLE.id())), List.of(TABLE));
        assertEquals(template, PiratePortableTemplates.decode(PiratePortableTemplates.encode(template)));
    }

    @Test
    void invalidFixtureReferencesAreRejectedBeforePlacement() {
        assertThrows(IllegalArgumentException.class, () -> new PiratePortableTemplates.Template("raider", HULL,
                List.of(new PiratePortableTemplates.Guard(2, 1, 0.5, 0, 0)), List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PiratePortableTemplates.Template("raider", HULL,
                List.of(), List.of(new PiratePortableTemplates.Loot(4, TABLE.id())), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PiratePortableTemplates.Template("raider", HULL,
                List.of(), List.of(new PiratePortableTemplates.Loot(4, TABLE.id()), new PiratePortableTemplates.Loot(4, TABLE.id())), List.of(TABLE)));
    }
}
