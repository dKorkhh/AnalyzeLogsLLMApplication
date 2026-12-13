package org.example.errorcollector.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class IncidentFingerprintGenerator {

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    );
    private static final Pattern HEX_ID_PATTERN = Pattern.compile("\\b[0-9a-fA-F]{16,}\\b");
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b\\d+(\\.\\d+)?\\b");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern STACK_FRAME_PATTERN = Pattern.compile(
            "^(at\\s+.+|File\\s+\".+\".*|.+\\.(java|kt|js|ts|py|go|cs|rb|php|rs):\\d+.*)$"
    );

    private static final List<String> RUNTIME_FRAME_MARKERS = List.of(
            "node_modules",
            "node:internal",
            "java.base/",
            "jdk.internal.",
            "sun.reflect.",
            "runtime/",
            "system.runtime."
    );

    public String generate(
            String serviceName,
            String operationName,
            String exceptionType,
            String stackTrace,
            String errorMessage
    ) {
        String normalizedService = normalizeToken(serviceName);
        String normalizedOperation = normalizeToken(operationName);
        String normalizedException = normalizeToken(exceptionType);

        String locationSignal = extractTopStackFrame(stackTrace);
        if (locationSignal.isEmpty()) {
            locationSignal = normalizeMessage(errorMessage);
        }

        String rawKey = String.join("|",
                normalizedService,
                normalizedOperation,
                normalizedException,
                locationSignal
        );
        return sha256Hex(rawKey);
    }

    String extractTopStackFrame(String stackTrace) {
        if (stackTrace == null || stackTrace.isBlank()) {
            return "";
        }

        String firstFrame = "";
        String[] lines = stackTrace.split("\\R");
        for (String rawLine : lines) {
            String line = WHITESPACE_PATTERN.matcher(rawLine.trim()).replaceAll(" ");
            if (line.isEmpty() || !STACK_FRAME_PATTERN.matcher(line).matches()) {
                continue;
            }
            if (firstFrame.isEmpty()) {
                firstFrame = line;
            }
            if (!isRuntimeFrame(line)) {
                return line;
            }
        }
        return firstFrame;
    }

    String normalizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        String normalized = UUID_PATTERN.matcher(message).replaceAll("<uuid>");
        normalized = HEX_ID_PATTERN.matcher(normalized).replaceAll("<hex>");
        normalized = NUMBER_PATTERN.matcher(normalized).replaceAll("<num>");
        normalized = WHITESPACE_PATTERN.matcher(normalized.trim()).replaceAll(" ");
        return normalized.toLowerCase(Locale.ROOT);
    }

    private boolean isRuntimeFrame(String frame) {
        String lower = frame.toLowerCase(Locale.ROOT);
        for (String marker : RUNTIME_FRAME_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private String normalizeToken(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return WHITESPACE_PATTERN.matcher(value.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }
}
