package io.github.chronicle.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class BookClueProgressTest {
    private static final BookClueProgress.Opening CHART = new BookClueProgress.Opening("journey:chart", "isles");
    @TempDir Path directory;

    @Test
    void recordsOneOpeningAndRestoresItAfterRestart() throws IOException {
        var path = directory.resolve("journey-clues.json");
        var progress = BookClueProgress.open(path);
        assertTrue(progress.opened().isEmpty());
        assertTrue(progress.recordOpening(CHART));
        assertFalse(progress.recordOpening(CHART));
        assertEquals(Set.of(CHART), BookClueProgress.open(path).opened());
    }

    @Test
    void leavesProgressAloneWhenFileChangesBeforeTheOpeningIsSaved() throws IOException {
        var path = directory.resolve("journey-clues.json");
        var progress = BookClueProgress.open(path);
        String encoded = "{\"book\":\"journey:chart\",\"destination\":\"isles\"}";
        Files.writeString(path, "{\"schema\":1,\"opened\":[" + encoded + "," + encoded + "]}");
        assertThrows(IOException.class, () -> progress.recordOpening(CHART));
        assertTrue(progress.opened().isEmpty());
        assertThrows(IOException.class, () -> BookClueProgress.open(path));
        assertTrue(Files.readString(path).contains("journey:chart"));
    }
}
