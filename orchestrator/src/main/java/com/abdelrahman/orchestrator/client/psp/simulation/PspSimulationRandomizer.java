package com.abdelrahman.orchestrator.client.psp.simulation;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * Picks a valid {@code X-Simulate} header value from weighted options.
 *
 * <p>Only the simulation layer uses this class. The PSP client and the payment
 * worker receive a configured HTTP client and never see the generated value.</p>
 *
 * <p>Weights and simulation values can be overridden with {@code PSP_SIMULATION_*}
 * environment variables; missing or blank values use the defaults.</p>
 */
public final class PspSimulationRandomizer {

    public static final String ENV_ENABLED = "PSP_SIMULATION_ENABLED";
    public static final String ENV_WEIGHT_NONE = "PSP_SIMULATION_WEIGHT_NONE";
    public static final String ENV_WEIGHT_DECLINE = "PSP_SIMULATION_WEIGHT_DECLINE";
    public static final String ENV_WEIGHT_TEMP_FAILURE = "PSP_SIMULATION_WEIGHT_TEMP_FAILURE";
    public static final String ENV_WEIGHT_RESPONSE_LOST = "PSP_SIMULATION_WEIGHT_RESPONSE_LOST";
    public static final String ENV_WEIGHT_PENDING = "PSP_SIMULATION_WEIGHT_PENDING";
    public static final String ENV_WEIGHT_DELAY = "PSP_SIMULATION_WEIGHT_DELAY";
    public static final String ENV_PENDING_COUNT = "PSP_SIMULATION_PENDING_COUNT";
    public static final String ENV_DELAY_MS = "PSP_SIMULATION_DELAY_MS";

    public enum Mode {
        NONE,
        DECLINE,
        TEMP_FAILURE,
        RESPONSE_LOST,
        PENDING,
        DELAY
    }

    /** The PSP operation a request belongs to. */
    public enum Call {
        AUTHORIZE,
        CAPTURE,
        VOID,
        QUERY
    }

    public record Config(boolean enabled, Map<Mode, Integer> weights, int pendingCount, long delayMs) {

        public Config(Map<Mode, Integer> weights, int pendingCount, long delayMs) {
            this(true, weights, pendingCount, delayMs);
        }

        public Config {
            Objects.requireNonNull(weights, "weights are required");
            if (weights.isEmpty()) {
                throw new IllegalArgumentException("At least one weight is required");
            }
            if (weights.values().stream().anyMatch(weight -> weight == null || weight < 0)) {
                throw new IllegalArgumentException("Weights must be non-negative");
            }
            if (weights.values().stream().mapToInt(Integer::intValue).sum() <= 0) {
                throw new IllegalArgumentException("At least one weight must be positive");
            }
            if (pendingCount <= 0) {
                throw new IllegalArgumentException("pendingCount must be positive");
            }
            if (delayMs < 0) {
                throw new IllegalArgumentException("delayMs must be non-negative");
            }

            EnumMap<Mode, Integer> copy = new EnumMap<>(Mode.class);
            for (Mode mode : Mode.values()) {
                copy.put(mode, weights.getOrDefault(mode, 0));
            }
            weights = copy;
        }

        public static Config defaultConfig() {
            return fromEnvironment(Map.of());
        }

        public static Config fromEnvironment() {
            return fromEnvironment(System.getenv());
        }

        public static Config fromEnvironment(Map<String, String> environment) {
            Objects.requireNonNull(environment, "environment is required");

            return new Config(
                    enabled(environment),
                    Map.of(
                            Mode.NONE, intValue(environment, ENV_WEIGHT_NONE, 70),
                            Mode.DECLINE, intValue(environment, ENV_WEIGHT_DECLINE, 5),
                            Mode.TEMP_FAILURE, intValue(environment, ENV_WEIGHT_TEMP_FAILURE, 5),
                            Mode.RESPONSE_LOST, intValue(environment, ENV_WEIGHT_RESPONSE_LOST, 5),
                            Mode.PENDING, intValue(environment, ENV_WEIGHT_PENDING, 10),
                            Mode.DELAY, intValue(environment, ENV_WEIGHT_DELAY, 5)),
                    intValue(environment, ENV_PENDING_COUNT, 3),
                    longValue(environment, ENV_DELAY_MS, 25L));
        }

        private static boolean enabled(Map<String, String> environment) {
            String raw = environment.get(ENV_ENABLED);
            if (raw == null || raw.isBlank()) {
                return true;
            }

            String value = raw.trim();
            if ("true".equalsIgnoreCase(value)) {
                return true;
            }
            if ("false".equalsIgnoreCase(value)) {
                return false;
            }
            throw new IllegalArgumentException(ENV_ENABLED + " must be true or false");
        }

        private static int intValue(Map<String, String> environment, String key, int defaultValue) {
            String raw = environment.get(key);
            if (raw == null || raw.isBlank()) {
                return defaultValue;
            }

            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(key + " must be an integer", exception);
            }
        }

        private static long longValue(Map<String, String> environment, String key, long defaultValue) {
            String raw = environment.get(key);
            if (raw == null || raw.isBlank()) {
                return defaultValue;
            }

            try {
                return Long.parseLong(raw.trim());
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(key + " must be a long", exception);
            }
        }
    }

    private final Config config;
    private final RandomGenerator random;

    public PspSimulationRandomizer() {
        this(Config.fromEnvironment(), RandomGenerator.getDefault());
    }

    public PspSimulationRandomizer(Config config) {
        this(config, RandomGenerator.getDefault());
    }

    public PspSimulationRandomizer(Config config, RandomGenerator random) {
        this.config = Objects.requireNonNull(config, "config is required");
        this.random = Objects.requireNonNull(random, "random is required");
    }

    /**
     * Returns a value for any write operation, or empty for no simulation.
     * The literal {@code NONE} is never emitted because the PSP rejects it.
     */
    public Optional<String> next() {
        return next(Call.AUTHORIZE);
    }

    /**
     * Returns a valid {@code X-Simulate} value for the given call, or empty for
     * no simulation. Queries never receive a simulation value.
     */
    public Optional<String> next(Call call) {
        if (!config.enabled() || call == Call.QUERY) {
            return Optional.empty();
        }

        int total = 0;
        for (Mode mode : Mode.values()) {
            if (eligible(mode, call)) {
                total += config.weights().get(mode);
            }
        }
        if (total == 0) {
            return Optional.empty();
        }

        int pick = random.nextInt(total);
        int cursor = 0;
        for (Mode mode : Mode.values()) {
            if (!eligible(mode, call)) {
                continue;
            }
            cursor += config.weights().get(mode);
            if (pick < cursor) {
                return header(mode);
            }
        }

        throw new IllegalStateException("Weighted selection fell through");
    }

    private static boolean eligible(Mode mode, Call call) {
        return switch (call) {
            case AUTHORIZE -> true;
            case CAPTURE, VOID -> mode != Mode.DECLINE && mode != Mode.PENDING;
            case QUERY -> false;
        };
    }

    private Optional<String> header(Mode mode) {
        return switch (mode) {
            case NONE -> Optional.empty();
            case DECLINE -> Optional.of("DECLINE");
            case TEMP_FAILURE -> Optional.of("TEMP_FAILURE");
            case RESPONSE_LOST -> Optional.of("RESPONSE_LOST");
            case PENDING -> Optional.of("PENDING:" + config.pendingCount());
            case DELAY -> Optional.of("DELAY:" + config.delayMs());
        };
    }
}
