package com.abdelrahman.orchestrator.client.psp.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Pattern;
import java.util.random.RandomGenerator;

import org.junit.jupiter.api.Test;

import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer.Call;
import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer.Config;
import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer.Mode;

class PspSimulationRandomizerTests {

    private static final Pattern VALID_HEADER = Pattern.compile(
            "^(DECLINE|TEMP_FAILURE|RESPONSE_LOST|PENDING:[1-9][0-9]*|DELAY:[0-9]+)$");

    @Test
    void emitsOnlyValidHeaderValues() {
        PspSimulationRandomizer randomizer = new PspSimulationRandomizer(
                Config.defaultConfig(), new Random(42));

        for (int i = 0; i < 500; i++) {
            Optional<String> value = randomizer.next();
            value.ifPresent(header -> assertTrue(
                    VALID_HEADER.matcher(header).matches(),
                    "Invalid X-Simulate value: " + header));
        }
    }

    @Test
    void weightsControlChances() {
        Config config = Config.defaultConfig();

        assertTrue(sample(config, 69).isEmpty());
        assertEquals("DECLINE", sample(config, 70).orElseThrow());
        assertEquals("TEMP_FAILURE", sample(config, 75).orElseThrow());
        assertEquals("RESPONSE_LOST", sample(config, 80).orElseThrow());
        assertEquals("PENDING:3", sample(config, 85).orElseThrow());
        assertEquals("DELAY:25", sample(config, 95).orElseThrow());
    }

    @Test
    void readsConfigurationFromEnvironment() {
        Config config = Config.fromEnvironment(Map.of(
                PspSimulationRandomizer.ENV_WEIGHT_NONE, "40",
                PspSimulationRandomizer.ENV_WEIGHT_DECLINE, "20",
                PspSimulationRandomizer.ENV_WEIGHT_TEMP_FAILURE, "10",
                PspSimulationRandomizer.ENV_WEIGHT_RESPONSE_LOST, "10",
                PspSimulationRandomizer.ENV_WEIGHT_PENDING, "15",
                PspSimulationRandomizer.ENV_WEIGHT_DELAY, "5",
                PspSimulationRandomizer.ENV_PENDING_COUNT, "4",
                PspSimulationRandomizer.ENV_DELAY_MS, "75"));

        assertEquals(40, config.weights().get(Mode.NONE));
        assertEquals(20, config.weights().get(Mode.DECLINE));
        assertEquals(10, config.weights().get(Mode.TEMP_FAILURE));
        assertEquals(10, config.weights().get(Mode.RESPONSE_LOST));
        assertEquals(15, config.weights().get(Mode.PENDING));
        assertEquals(5, config.weights().get(Mode.DELAY));
        assertEquals(4, config.pendingCount());
        assertEquals(75L, config.delayMs());
    }

    @Test
    void missingOrBlankEnvironmentValuesUseDefaults() {
        Config defaults = Config.defaultConfig();
        Config blank = Config.fromEnvironment(Map.of(
                PspSimulationRandomizer.ENV_WEIGHT_NONE, " ",
                PspSimulationRandomizer.ENV_PENDING_COUNT, ""));

        assertEquals(defaults, blank);
        assertTrue(blank.enabled());
    }

    @Test
    void rejectsInvalidEnvironmentValue() {
        assertThrows(IllegalArgumentException.class,
                () -> Config.fromEnvironment(Map.of(
                        PspSimulationRandomizer.ENV_WEIGHT_NONE, "not-a-number")));
    }

    @Test
    void noneEmitsNoHeaderRatherThanLiteralNone() {
        Config config = new Config(Map.of(Mode.NONE, 1), 3, 25L);

        assertTrue(sample(config, 0).isEmpty());
    }

    @Test
    void pendingAndDelayUseConfiguredValues() {
        Config pendingOnly = new Config(Map.of(Mode.PENDING, 1), 7, 25L);
        Config delayOnly = new Config(Map.of(Mode.DELAY, 1), 7, 40L);

        assertEquals("PENDING:7", sample(pendingOnly, 0).orElseThrow());
        assertEquals("DELAY:40", sample(delayOnly, 0).orElseThrow());
    }

    @Test
    void queriesAreNeverSimulated() {
        Config authorizeOnly = new Config(Map.of(Mode.DECLINE, 1), 3, 25L);

        assertTrue(sample(authorizeOnly, 0, Call.QUERY).isEmpty());
    }

    @Test
    void captureAndVoidNeverGetAuthorizeOnlyModes() {
        Config authorizeOnly = new Config(Map.of(Mode.DECLINE, 1, Mode.PENDING, 1), 3, 25L);

        assertTrue(sample(authorizeOnly, 0, Call.CAPTURE).isEmpty());
        assertTrue(sample(authorizeOnly, 0, Call.VOID).isEmpty());
        assertEquals("DECLINE", sample(authorizeOnly, 0, Call.AUTHORIZE).orElseThrow());
    }

    @Test
    void captureSelectionSkipsIneligibleWeights() {
        Config config = new Config(Map.of(Mode.DECLINE, 100, Mode.TEMP_FAILURE, 1), 3, 25L);

        assertEquals("TEMP_FAILURE", sample(config, 0, Call.CAPTURE).orElseThrow());
        assertEquals("TEMP_FAILURE", sample(config, 0, Call.VOID).orElseThrow());
    }

    @Test
    void disabledSimulationEmitsNothing() {
        Config config = Config.fromEnvironment(Map.of(PspSimulationRandomizer.ENV_ENABLED, "false"));

        assertTrue(sample(config, 0, Call.AUTHORIZE).isEmpty());
    }

    @Test
    void rejectsInvalidEnabledValue() {
        assertThrows(IllegalArgumentException.class,
                () -> Config.fromEnvironment(Map.of(PspSimulationRandomizer.ENV_ENABLED, "maybe")));
    }

    @Test
    void rejectsInvalidConfig() {
        assertThrows(IllegalArgumentException.class,
                () -> new Config(Map.of(Mode.NONE, -1), 3, 25L));
        assertThrows(IllegalArgumentException.class,
                () -> new Config(Map.of(Mode.NONE, 0), 3, 25L));
        assertThrows(IllegalArgumentException.class,
                () -> new Config(Map.of(Mode.PENDING, 1), 0, 25L));
        assertThrows(IllegalArgumentException.class,
                () -> new Config(Map.of(Mode.DELAY, 1), 3, -1L));
        assertThrows(NullPointerException.class,
                () -> new Config(null, 3, 25L));
    }

    private Optional<String> sample(Config config, int pick) {
        return sample(config, pick, Call.AUTHORIZE);
    }

    private Optional<String> sample(Config config, int pick, Call call) {
        return new PspSimulationRandomizer(config, fixedInt(pick)).next(call);
    }

    private RandomGenerator fixedInt(int value) {
        return new Random() {
            @Override
            public int nextInt(int bound) {
                return value;
            }
        };
    }
}
