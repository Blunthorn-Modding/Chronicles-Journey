package io.github.chronicle.journey;

import java.util.Objects;
import java.util.random.RandomGenerator;

record RouteDanger(Level level, int chance, boolean unknown, int raidSeconds) {
    static final int DEFAULT_RAID_SECONDS = 300;
    static final int MIN_RAID_SECONDS = 30;
    static final int MAX_RAID_SECONDS = 1800;

    RouteDanger {
        Objects.requireNonNull(level, "A danger level is required.");
        if (chance < 0 || chance > 100) throw new IllegalArgumentException("Incident chance must be between 0 and 100 percent.");
        if (raidSeconds < MIN_RAID_SECONDS || raidSeconds > MAX_RAID_SECONDS) throw new IllegalArgumentException("Raid duration must be between 30 and 1800 seconds.");
    }

    RouteDanger(Level level, int chance, boolean unknown) { this(level, chance, unknown, DEFAULT_RAID_SECONDS); }

    String chartLabel() { return unknown ? "Unknown" : level.label; }

    Incident roll(RandomGenerator random) {
        if (random.nextInt(100) >= chance) return Incident.QUIET;
        return level.incidents[random.nextInt(level.incidents.length)];
    }

    enum Level {
        LOW("Low", 5, Incident.THUNDERSTORM),
        MEDIUM("Medium", 15, Incident.THUNDERSTORM, Incident.ELECTRICAL_STORM),
        HIGH("High", 35, Incident.ELECTRICAL_STORM, Incident.SEVERE_STORM),
        PIRATES("Pirate waters", 35, Incident.PIRATE_RAID);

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
        QUIET("Quiet crossing", "", 0, 0, 0),
        THUNDERSTORM("Thunderstorm", "A thunderstorm gathers around the ship.", 90, 65, 14),
        ELECTRICAL_STORM("Electrical storm", "Thunder cracks across the deck.", 120, 80, 8),
        SEVERE_STORM("Severe storm", "A severe storm rolls over the ship.", 150, 90, 4),
        PIRATE_RAID("Pirate raid", "A pirate ship is coming alongside. Take cover or take out its gunners!", 110, 0, 0);

        final String label;
        final String cue;
        final int durationTicks;
        final int travelerStrikePercent;
        final int skyStrikeIntervalSeconds;

        boolean storm() { return skyStrikeIntervalSeconds > 0; }

        Incident(String label, String cue, int durationSeconds, int travelerStrikePercent, int skyStrikeIntervalSeconds) {
            this.label = label;
            this.cue = cue;
            this.durationTicks = durationSeconds * 20;
            this.travelerStrikePercent = travelerStrikePercent;
            this.skyStrikeIntervalSeconds = skyStrikeIntervalSeconds;
        }
    }
}
