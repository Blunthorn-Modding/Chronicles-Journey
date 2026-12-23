package io.github.chronicle.journey;

import com.google.gson.JsonParser;
import io.github.chronicle.core.areas.AreaSnapshot;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Identifier;

/** Evaluates required components against the same captured source used for the transfer. */
final class VesselReadiness {
    private VesselReadiness() {}

    static void validateConfiguration(List<JourneyConfig.Component> components) {
        for (var component : components) {
            replacements(component);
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
        requireReady(evaluate(source, components));
    }

    static void requireReady(List<Condition> conditions) {
        for (var condition : conditions) {
            if (!condition.ready()) throw new IllegalStateException("Vessel readiness blocked. " + condition.problem());
        }
    }

    static List<Condition> evaluate(AreaSnapshot source, List<JourneyConfig.Component> components) {
        return components.stream().map(component -> evaluate(source, component)).toList();
    }

    private static Condition evaluate(AreaSnapshot source, JourneyConfig.Component component) {
        String label = component.label();
        int total = component.blocks().size();
        int minimum = component.minimumPercent();
        if (total == 0) return new Condition(label, 0, 0, minimum, label + " needs a captured baseline.");
        Set<String> replacements = replacements(component);
        var bounds = source.bounds();
        int matching = 0;
        String missing = "";
        for (var required : component.blocks()) {
            var offset = required.offset();
            int x = offset.x();
            int y = offset.y();
            int z = offset.z();
            if (x < 0 || y < 0 || z < 0 || x >= bounds.sizeX() || y >= bounds.sizeY() || z >= bounds.sizeZ()) {
                return new Condition(label, 0, total, minimum,
                        label + " has a required block outside the vessel Region at offset " + position(x, y, z) + ".");
            }
            // The inspected snapshot is captured with x changing fastest, then z, then y.
            int index = x + bounds.sizeX() * (z + bounds.sizeZ() * y);
            var block = JsonParser.parseString(source.cell(index).blockStateJson()).getAsJsonObject();
            String found = block.get("Name").getAsString();
            boolean sameMaterial = required.block().equals(found) || replacements.contains(required.block()) && replacements.contains(found);
            if (sameMaterial) {
                matching++;
            } else if (missing.isEmpty()) {
                var min = bounds.min();
                String accepted = replacements.contains(required.block()) ? required.block() + " or #" + component.replacementTag() : required.block();
                missing = label + " needs " + accepted + " at " + position(min.x() + x, min.y() + y, min.z() + z)
                        + ". Found " + found + ".";
            }
        }
        String problem = "";
        if (matching * 100 < minimum * total) {
            problem = minimum == 100 ? missing
                    : label + " is at " + matching * 100 / total + "% integrity (minimum " + minimum + "%). " + missing;
        }
        return new Condition(label, matching, total, minimum, problem);
    }

    private static Set<String> replacements(JourneyConfig.Component component) {
        if (component.replacementTag() == null) return Set.of();
        TagKey<Block> key = TagKey.of(RegistryKeys.BLOCK, Identifier.of(component.replacementTag()));
        var blocks = Registries.BLOCK.getEntryList(key).filter(tag -> tag.size() > 0)
                .orElseThrow(() -> new IllegalArgumentException("Block tag #" + component.replacementTag()
                        + " for " + component.label() + " is missing or empty."));
        return blocks.stream().map(entry -> entry.value()).filter(block -> !block.getDefaultState().isAir())
                .map(block -> Registries.BLOCK.getId(block).toString()).collect(Collectors.toUnmodifiableSet());
    }

    record Condition(String label, int matching, int total, int minimumPercent, String problem) {
        int percent() { return total == 0 ? 0 : matching * 100 / total; }
        boolean ready() { return problem.isEmpty(); }
    }

    private static String position(int x, int y, int z) {
        return x + ", " + y + ", " + z;
    }
}
