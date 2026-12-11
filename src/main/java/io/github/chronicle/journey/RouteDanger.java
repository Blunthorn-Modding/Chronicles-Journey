package io.github.chronicle.journey;

import java.util.Objects;
import java.util.random.RandomGenerator;

record RouteDanger(Level level, int chance, boolean unknown) {
    RouteDanger {
        Objects.requireNonNull(level, "A danger level is required.");
        if (chance < 0 || chance > 100) throw new IllegalArgumentException("Incident chance must be between 0 and 100 percent.");
    }

    String chartLabel() { return unknown ? "Unknown" : level.label; }

    Incident roll(RandomGenerator random) {
        if (random.nextInt(100) >= chance) return Incident.QUIET;
        return level.incidents[random.nextInt(level.incidents.length)];
    }

    enum Level {
        LOW("Low", 5, Incident.THUNDERSTORM),
        MEDIUM("Medium", 15, Incident.THUNDERSTORM, Incident.ELECTRICAL_STORM),
        HIGH("High", 35, Incident.ELECTRICAL_STORM, Incident.SEVERE_STORM);

        final String label;
        final int defaultChance;
        private final Incident[] incidents;

        Level(String label, int defaultChance, Incident... incidents) {
            this.label = label;
            this.defaultChance = defaultChance;
            this.incidents = incidents;
        }

        String forecast() {
            return java.util.Arrays.stream(incidents).map(incident -> incident.label)
                    .collect(java.util.stream.Collectors.joining(", "));
        }
    }

    enum Incident {
        QUIET("Quiet crossing", ""),
        THUNDERSTORM("Thunderstorm", "A thunderstorm gathers around the ship."),
        ELECTRICAL_STORM("Electrical storm", "Thunder cracks across the deck."),
        SEVERE_STORM("Severe storm", "A severe storm rolls over the ship.");

        final String label;
        final String cue;
        Incident(String label, String cue) {
            this.label = label;
            this.cue = cue;
        }
    }
}
