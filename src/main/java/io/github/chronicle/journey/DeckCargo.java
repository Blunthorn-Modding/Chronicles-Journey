package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A single unoccupied vehicle or cushion, identified independently of its world. */
record DeckCargo(UUID id, String type, double x, double y, double z, String nbt) {
    private static final int MAX_ENTITIES = 32;
    private static final int MAX_BYTES = 512 * 1024;
    private static final Set<String> AIRCRAFT = Set.of("immersive_aircraft:gyrodyne", "immersive_aircraft:biplane",
            "immersive_aircraft:airship", "immersive_aircraft:cargo_airship", "immersive_aircraft:warship",
            "immersive_aircraft:quadrocopter", "immersive_aircraft:bamboo_hopper");

    DeckCargo {
        if (id == null || !supported(type) || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || nbt == null || nbt.isBlank() || nbt.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Invalid Journey deck cargo.");
        }
    }

    static boolean aircraft(String type) { return AIRCRAFT.contains(type); }
    static boolean supported(String type) {
        return type != null && (aircraft(type) || type.equals("cushionbackport:cushion") || type.equals("minecraft:cushion"));
    }

    static void requireSameIdentities(List<DeckCargo> expected, List<DeckCargo> actual) {
        var identities = new java.util.HashMap<UUID, String>();
        for (var entry : expected) identities.put(entry.id, entry.type);
        if (actual.size() != expected.size() || actual.stream().anyMatch(entry -> !entry.type.equals(identities.remove(entry.id)))
                || !identities.isEmpty()) {
            throw new IllegalStateException("Reviewed aircraft or cushion identities changed during transit. Restore the missing cargo before continuing.");
        }
    }

    static List<DeckCargo> validate(List<DeckCargo> cargo, AreaBounds bounds) {
        var ids = new HashSet<UUID>();
        int bytes = 0;
        if (cargo.size() > MAX_ENTITIES) throw new IllegalArgumentException("A ship can carry up to 32 aircraft and cushions.");
        for (var entry : cargo) {
            if (!ids.add(entry.id) || entry.x < 0 || entry.y < 0 || entry.z < 0
                    || entry.x >= bounds.sizeX() || entry.y >= bounds.sizeY() || entry.z >= bounds.sizeZ()) {
                throw new IllegalArgumentException("Duplicate or misplaced Journey deck cargo.");
            }
            bytes += entry.nbt.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_BYTES) throw new IllegalArgumentException("Aircraft and cushion data exceeds 512 KiB.");
        }
        return List.copyOf(cargo);
    }

    static void write(DataOutputStream out, List<DeckCargo> cargo) throws IOException {
        out.writeByte(cargo.size());
        for (var entry : cargo) {
            out.writeLong(entry.id.getMostSignificantBits());
            out.writeLong(entry.id.getLeastSignificantBits());
            out.writeUTF(entry.type);
            out.writeDouble(entry.x);
            out.writeDouble(entry.y);
            out.writeDouble(entry.z);
            byte[] data = entry.nbt.getBytes(StandardCharsets.UTF_8);
            out.writeInt(data.length);
            out.write(data);
        }
    }

    static List<DeckCargo> read(DataInputStream in) throws IOException {
        int count = in.readUnsignedByte();
        if (count > MAX_ENTITIES) throw new IOException("Too many Journey deck entities.");
        int remaining = MAX_BYTES;
        var cargo = new ArrayList<DeckCargo>(count);
        for (int i = 0; i < count; i++) {
            var id = new UUID(in.readLong(), in.readLong());
            String type = in.readUTF();
            double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
            int length = in.readInt();
            if (length <= 0 || length > remaining) throw new IOException("Invalid Journey deck cargo length.");
            remaining -= length;
            var data = in.readNBytes(length);
            if (data.length != length) throw new IOException("Incomplete Journey deck cargo.");
            cargo.add(new DeckCargo(id, type, x, y, z, new String(data, StandardCharsets.UTF_8)));
        }
        return cargo;
    }
}
