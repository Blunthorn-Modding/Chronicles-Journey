package io.github.chronicle.journey;

import com.google.gson.JsonParser;
import io.github.chronicle.core.areas.AreaSnapshot;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

/** Evaluates required components against the same captured source used for the transfer. */
final class VesselReadiness {
    private VesselReadiness() {}

    static void validateConfiguration(List<JourneyConfig.Component> components) {
        for (var component : components) {
            for (var required : component.blocks()) {
                var id = Identifier.of(required.block());
                if (!Registries.BLOCK.containsId(id)) {
                    throw new IllegalArgumentException("Unknown block " + id + " for component " + component.label() + ".");
                }
                var state = Registries.BLOCK.get(id).getDefaultState();
                if (state.isAir() || !VesselTransfer.supported(state)) {
                    throw new IllegalArgumentException("Block " + id + " for component " + component.label()
                            + " must be a solid or functional block supported by the transfer pilot.");
                }
            }
        }
    }

    static void requireReady(AreaSnapshot source, List<JourneyConfig.Component> components) {
        var problems = problems(source, components);
        if (!problems.isEmpty()) throw new IllegalStateException("Vessel readiness blocked. " + problems.getFirst());
    }

    static List<String> problems(AreaSnapshot source, List<JourneyConfig.Component> components) {
        var problems = new ArrayList<String>();
        for (var component : components) {
            String problem = firstProblem(source, component);
            if (problem != null) problems.add(problem);
        }
        return List.copyOf(problems);
    }

    private static String firstProblem(AreaSnapshot source, JourneyConfig.Component component) {
        var bounds = source.bounds();
        for (var required : component.blocks()) {
            var offset = required.offset();
            int x = offset.x();
            int y = offset.y();
            int z = offset.z();
            if (x >= bounds.sizeX() || y >= bounds.sizeY() || z >= bounds.sizeZ()) {
                return component.label() + " has a required block outside the vessel Region at offset " + position(x, y, z) + ".";
            }
            // The inspected snapshot is captured with x changing fastest, then z, then y.
            int index = x + bounds.sizeX() * (z + bounds.sizeZ() * y);
            var block = JsonParser.parseString(source.cell(index).blockStateJson()).getAsJsonObject();
            String found = block.get("Name").getAsString();
            if (!required.block().equals(found)) {
                var min = bounds.min();
                return component.label() + " needs " + required.block() + " at " + position(min.x() + x, min.y() + y, min.z() + z)
                        + ". Found " + found + ".";
            }
        }
        return null;
    }

    private static String position(int x, int y, int z) {
        return x + ", " + y + ", " + z;
    }
}
