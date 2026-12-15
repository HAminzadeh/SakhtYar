package com.sakhtyar.agents.control;

import com.sakhtyar.agents.provider.AiModelProvider;
import com.sakhtyar.agents.provider.Phase06FakeAiModelProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Fixed synthetic input only, isolated from REAL usage, prompts, storage and model routing.
 */
@RestController
@RequestMapping("/api/v1/admin/ai/playground")
public class PlaygroundSafetyController {
    private final boolean liveEnabled;

    public PlaygroundSafetyController(@Value("${sakhtyar.ai.control-plane.live-playground-enabled:false}") boolean liveEnabled) {
        this.liveEnabled = liveEnabled;
    }

    public record FixtureRequest(Phase06FakeAiModelProvider.Failure failure) {
    }

    @GetMapping("/capability")
    public ResponseEntity<Map<String, Object>> capability() {
        ControlPlaneAdmission.capture();
        return noStore(Map.of("liveConfigured", liveEnabled, "fixtureAvailable", true));
    }

    @PostMapping("/fixture")
    public ResponseEntity<Map<String, Object>> fixture(@RequestBody FixtureRequest request) {
        var admission = ControlPlaneAdmission.capture();
        if (request == null || request.failure() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var fake = new Phase06FakeAiModelProvider(UUID.randomUUID(), UUID.randomUUID(), request.failure());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", "SYNTHETIC_TEST_ONLY");
        result.put("externalEffects", 0);
        result.put("qualityGate", false);
        try {
            var response = fake.generate(new AiModelProvider.AiModelRequest("Fixed synthetic instruction", "Synthetic property fixture", Map.of()));
            if (!"SYNTHETIC_RESPONSE".equals(response.text()) || !"SYNTHETIC_TEST_ONLY".equals(response.structuredData().get("source")) || !"RESEARCH".equals(response.structuredData().get("intent")) || !Map.of().equals(response.structuredData().get("parameters")))
                throw new IllegalStateException("FIXTURE_CONTRACT_INVALID");
            result.put("status", "STRUCTURE_VALIDATED");
            result.put("structured", response.structuredData());
        } catch (IllegalArgumentException ex) {
            result.put("status", "FIXTURE_SCHEMA_REJECTED");
        } catch (IllegalStateException ex) {
            result.put("status", "FIXTURE_EXECUTION_REJECTED");
        }
        result.put("attempts", fake.attemptCount());
        admission.recheck();
        return noStore(result);
    }

    private static <T> ResponseEntity<T> noStore(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
