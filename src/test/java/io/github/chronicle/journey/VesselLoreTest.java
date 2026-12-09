package io.github.chronicle.journey;

import net.minecraft.nbt.StringNbtReader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class VesselLoreTest {
    @Test
    void loreMarkerTextInPagesAndSignsIsOrdinaryText() throws Exception {
        var data = StringNbtReader.readCompound("{Book:{title:'chronicle_book',pages:['chronicle_book']},text:'chronicle_book'}");

        assertEquals(0, VesselLore.countMarkers(data));
    }

    @Test
    void actualKeysCountInDirectAndNestedCargoEvenWithMalformedValues() throws Exception {
        var data = StringNbtReader.readCompound("""
                {Items:[
                  {components:{'minecraft:custom_data':{chronicle_book:{book:'chart'}}}},
                  {components:{'minecraft:container':[{item:{components:{'minecraft:custom_data':{chronicle_book:1}}}}]}}
                ]}
                """);

        assertEquals(2, VesselLore.countMarkers(data));
    }
}
