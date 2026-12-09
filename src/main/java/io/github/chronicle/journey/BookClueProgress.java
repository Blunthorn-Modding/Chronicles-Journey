package io.github.chronicle.journey;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.books.BookConfig;
import io.github.chronicle.core.books.BookDefinition;
import io.github.chronicle.core.persistence.AtomicDataFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/** Durable, campaign-wide discoveries. The editor only writes the clue assignments. */
final class BookClueProgress {
    private final AtomicDataFile file;
    private Set<Opening> opened;

    private BookClueProgress(AtomicDataFile file, Set<Opening> opened) {
        this.file = file;
        this.opened = Set.copyOf(opened);
    }

    static BookClueProgress open(Path path) throws IOException {
        var storage = new AtomicDataFile(path, 1024 * 1024);
        byte[] bytes = storage.load();
        if (bytes == null) return new BookClueProgress(storage, Set.of());
        try {
            var root = BookConfig.strictObject(new String(bytes, StandardCharsets.UTF_8));
            if (!root.keySet().equals(Set.of("schema", "opened")) || !root.get("schema").toString().equals("1")
                    || !root.get("opened").isJsonArray()) throw new IllegalArgumentException("Invalid Journey clue progress.");
            var known = new HashSet<Opening>();
            for (var entry : root.getAsJsonArray("opened")) {
                if (!entry.isJsonObject()) throw new IllegalArgumentException("Invalid Journey clue opening.");
                var row = entry.getAsJsonObject();
                if (!row.keySet().equals(Set.of("book", "destination")) || !text(row, "book") || !text(row, "destination")) {
                    throw new IllegalArgumentException("Invalid Journey clue opening.");
                }
                if (!known.add(new Opening(row.get("book").getAsString(), row.get("destination").getAsString()))) {
                    throw new IllegalArgumentException("Repeated Journey clue opening.");
                }
            }
            return new BookClueProgress(storage, known);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unable to read Journey clue progress.", invalid);
        }
    }

    static boolean validBookId(String book) {
        return book.length() <= BookDefinition.MAX_ID && AuthoringSite.NAMESPACED_ID.matcher(book).matches();
    }

    private static boolean text(JsonObject row, String name) {
        return row.get(name).isJsonPrimitive() && row.getAsJsonPrimitive(name).isString();
    }

    record Opening(String book, String destination) {
        Opening {
            if (!validBookId(book) || !AuthoringSite.ID.matcher(destination).matches()) {
                throw new IllegalArgumentException("Invalid Journey clue opening.");
            }
        }
    }

    Set<Opening> opened() { return opened; }

    boolean recordOpening(Opening opening) throws IOException {
        if (opened.contains(opening)) return false;
        var learned = new HashSet<>(opened);
        learned.add(opening);
        var entries = new JsonArray();
        learned.stream().sorted(Comparator.comparing(Opening::book).thenComparing(Opening::destination)).forEach(learnedClue -> {
            var row = new JsonObject();
            row.addProperty("book", learnedClue.book());
            row.addProperty("destination", learnedClue.destination());
            entries.add(row);
        });
        var root = new JsonObject();
        root.addProperty("schema", 1);
        root.add("opened", entries);
        file.save(root.toString().getBytes(StandardCharsets.UTF_8));
        opened = Set.copyOf(learned);
        return true;
    }
}
