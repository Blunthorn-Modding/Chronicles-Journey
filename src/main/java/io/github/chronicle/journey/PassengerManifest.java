package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** The confirmed crew split and relative standing positions aboard the vessel. */
record PassengerManifest(List<Traveler> travelers, List<UUID> ashore) {
    static final int MAX_CREW = 32;

    PassengerManifest {
        travelers = List.copyOf(travelers);
        ashore = List.copyOf(ashore);
        if (travelers.isEmpty() || travelers.size() + ashore.size() > MAX_CREW) {
            throw new IllegalArgumentException("Invalid Journey passenger count.");
        }
        var ids = new HashSet<>(ashore);
        if (ids.size() != ashore.size()) throw new IllegalArgumentException("Duplicate Journey crew member.");
        var berths = new ArrayList<Box>();
        for (var traveler : travelers) {
            if (!ids.add(traveler.id())) throw new IllegalArgumentException("Duplicate Journey crew member.");
            var berth = bodyAt(traveler.offset());
            if (berths.stream().anyMatch(berth::intersects)) {
                throw new IllegalArgumentException("Travelers must stand apart before departure.");
            }
            berths.add(berth);
        }
    }

    static Box bodyAt(Vec3d feet) {
        return new Box(feet.x - 0.31, feet.y, feet.z - 0.31, feet.x + 0.31, feet.y + 1.81, feet.z + 0.31);
    }

    Set<UUID> travelerIds() {
        return travelers.stream().map(Traveler::id).collect(Collectors.toUnmodifiableSet());
    }

    void requireBoardingPolicy(boolean allowAshore) {
        if (!allowAshore && !ashore.isEmpty()) {
            throw new IllegalStateException("Everyone must board before departure under this expedition's boarding policy.");
        }
    }

    void validateBounds(AreaBounds bounds) {
        for (var traveler : travelers) {
            var body = bodyAt(traveler.offset());
            if (body.minX < 0 || body.minY < 1 || body.minZ < 0
                    || body.maxX > bounds.sizeX() || body.maxY > bounds.sizeY() || body.maxZ > bounds.sizeZ()) {
                throw new IllegalArgumentException("Each traveler needs standing room and a deck within the vessel footprint.");
            }
        }
    }

    void write(DataOutputStream out) throws IOException {
        out.writeByte(travelers.size());
        for (var traveler : travelers) {
            writeId(out, traveler.id());
            var offset = traveler.offset();
            out.writeDouble(offset.x);
            out.writeDouble(offset.y);
            out.writeDouble(offset.z);
        }
        out.writeByte(ashore.size());
        for (UUID id : ashore) writeId(out, id);
    }

    static PassengerManifest read(DataInputStream in) throws IOException {
        var travelers = new ArrayList<Traveler>();
        int count = in.readUnsignedByte();
        if (count < 1 || count > MAX_CREW) throw new IOException("Invalid Journey passenger count.");
        for (int i = 0; i < count; i++) {
            travelers.add(new Traveler(readId(in), new Vec3d(in.readDouble(), in.readDouble(), in.readDouble())));
        }
        var ashore = new ArrayList<UUID>();
        int left = in.readUnsignedByte();
        if (count + left > MAX_CREW) throw new IOException("Invalid Journey crew count.");
        for (int i = 0; i < left; i++) ashore.add(readId(in));
        return new PassengerManifest(travelers, ashore);
    }

    private static void writeId(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readId(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    record Traveler(UUID id, Vec3d offset) {
        Traveler {
            if (!Double.isFinite(offset.x) || !Double.isFinite(offset.y) || !Double.isFinite(offset.z)) {
                throw new IllegalArgumentException("Invalid Journey passenger position.");
            }
        }

        Vec3d feet(AreaBounds bounds) {
            return offset.add(bounds.min().x(), bounds.min().y(), bounds.min().z());
        }
    }
}
