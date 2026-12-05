package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class SpanClassifier {

    private static final Set<Long> TIMEOUT_HTTP_CODES = Set.of(408L, 504L);
    private static final Set<Long> GATEWAY_HTTP_CODES = Set.of(429L, 502L, 503L, 504L);

    private static final Set<Long> TIMEOUT_GRPC_CODES = Set.of(1L, 4L); // CANCELLED, DEADLINE_EXCEEDED
    private static final Set<Long> GATEWAY_GRPC_CODES = Set.of(8L, 14L); // RESOURCE_EXHAUSTED, UNAVAILABLE

    private static final Set<String> TIMEOUT_RPC_STATUS_NAMES = Set.of("CANCELLED", "CANCELED", "DEADLINE_EXCEEDED");
    private static final Set<String> GATEWAY_RPC_STATUS_NAMES = Set.of("UNAVAILABLE", "RESOURCE_EXHAUSTED");

    private static final Set<String> ENVOY_RETRY_FLAGS = Set.of("URX");
    private static final Set<String> ENVOY_TIMEOUT_FLAGS = Set.of("UT", "DT", "DC");

    private static final List<String> CANCELED_BOOLEAN_TAG_KEYS = List.of(
            "canceled",
            "cancelled"
    );

    private static final List<String> RETRY_COUNT_TAG_KEYS = List.of(
            "http.resend_count",
            "retry_count",
            "retry.count",
            "retry.attempt",
            "grpc.retry_attempt",
            "envoy.upstream_rq_retry"
    );

    private static final List<String> RETRY_BOOLEAN_TAG_KEYS = List.of(
            "retry",
            "is_retry"
    );

    private static final List<String> ERROR_TEXT_TAG_KEYS = List.of(
            "otel.status_description",
            "grpc.error_message",
            "error.message",
            "error.type",
            "exception.type",
            "exception.message"
    );

    private static final List<String> ERROR_LOG_FIELD_KEYS = List.of(
            "message",
            "exception.type",
            "exception.message",
            "error.object",
            "error.kind"
    );

    private static final Pattern TIMEOUT_PATTERN = Pattern.compile(
            "timeout|timed\\s*out|time\\s*out|deadline[_\\s]*exceeded|context\\s+cancell?ed"
                    + "|sockettimeoutexception|connecttimeoutexception|readtimeoutexception"
                    + "|httpconnecttimeoutexception|gateway\\s+timeout|request\\s+timeout",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern GATEWAY_NOISE_PATTERN = Pattern.compile(
            "bad\\s+gateway|service\\s+unavailable|no\\s+healthy\\s+upstream"
                    + "|upstream\\s+connect\\s+error|upstream\\s+reset|upstream\\s+overflow"
                    + "|connection\\s+refused|connection\\s+reset|broken\\s+pipe"
                    + "|econnrefused|econnreset|ehostunreach|enetunreach"
                    + "|circuit\\s+breaker|too\\s+many\\s+requests|rate\\s+limit",
            Pattern.CASE_INSENSITIVE
    );

    public SpanClassification classify(ErrorEvent.Span span) {
        if (span == null || !hasErrorSignal(span)) {
            return SpanClassification.INFO;
        }

        if (isExplicitRetryNoise(span)) {
            return SpanClassification.RETRY_NOISE;
        }

        if (isTimeoutNoise(span)) {
            return SpanClassification.TIMEOUT_NOISE;
        }

        if (isGatewayNoise(span)) {
            return SpanClassification.GATEWAY_NOISE;
        }

        return SpanClassification.ERROR;
    }

    public boolean hasErrorSignal(ErrorEvent.Span span) {
        if (span == null) {
            return false;
        }

        if (Boolean.TRUE.equals(getBooleanTag(span, "error"))) {
            return true;
        }

        String otelStatus = getStringTag(span, "otel.status_code");
        if (otelStatus != null && "ERROR".equalsIgnoreCase(otelStatus)) {
            return true;
        }

        Long httpStatus = getHttpStatusCode(span);
        if (httpStatus != null && httpStatus >= 400L) {
            return true;
        }

        Long grpcStatus = getLongTag(span, "rpc.grpc.status_code");
        if (grpcStatus != null && grpcStatus != 0L) {
            return true;
        }

        String rpcStatusName = getRpcResponseStatusName(span);
        if (rpcStatusName != null && !"OK".equals(rpcStatusName) && !"0".equals(rpcStatusName)) {
            return true;
        }

        if (!getEnvoyResponseFlags(span).isEmpty()) {
            return true;
        }

        return hasExceptionOrErrorLog(span);
    }

    public boolean hasExceptionLog(ErrorEvent.Span span) {
        if (span == null || span.logs() == null) {
            return false;
        }
        for (ErrorEvent.Span.SpanLog log : span.logs()) {
            if (log == null || log.fields() == null) {
                continue;
            }
            for (ErrorEvent.JaegerTag field : log.fields()) {
                if (field == null || field.key() == null) {
                    continue;
                }
                String key = field.key();
                String val = asString(field.value());
                if ("event".equalsIgnoreCase(key) && "exception".equalsIgnoreCase(val)) {
                    return true;
                }
                if ("exception.type".equalsIgnoreCase(key) && val != null && !val.isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean hasStackTrace(ErrorEvent.Span span) {
        if (span == null || span.logs() == null) {
            return false;
        }
        for (ErrorEvent.Span.SpanLog log : span.logs()) {
            if (log == null || log.fields() == null) {
                continue;
            }
            for (ErrorEvent.JaegerTag field : log.fields()) {
                if (field == null || field.key() == null) {
                    continue;
                }
                if ("exception.stacktrace".equalsIgnoreCase(field.key())
                        || "stack".equalsIgnoreCase(field.key())) {
                    String val = asString(field.value());
                    if (val != null && !val.isBlank()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public boolean hasErrorDescription(ErrorEvent.Span span) {
        String description = getStringTag(span, "otel.status_description");
        if (description != null && !description.isBlank()) {
            return true;
        }
        return !collectErrorTexts(span).isEmpty();
    }

    public boolean isServerOrInternalSpan(ErrorEvent.Span span) {
        String kind = getStringTag(span, "span.kind");
        if (kind == null || kind.isBlank()) {
            return true;
        }
        String normalized = kind.toLowerCase(Locale.ROOT);
        return "server".equals(normalized) || "internal".equals(normalized) || "consumer".equals(normalized);
    }

    public String buildRetrySignature(ErrorEvent.Span span) {
        if (span == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(safe(span.processID())).append('|')
                .append(safe(span.operationName())).append('|')
                .append(safe(getStringTag(span, "span.kind")));

        String httpMethod = firstNonBlank(span, "http.method", "http.request.method");
        String httpTarget = firstNonBlank(span, "http.url", "url.full", "http.target", "url.path");
        String rpcService = getStringTag(span, "rpc.service");
        String rpcMethod = getStringTag(span, "rpc.method");
        String peerService = firstNonBlank(span, "peer.service", "upstream_cluster.name", "upstream_cluster");

        if (httpMethod != null || httpTarget != null) {
            sb.append("|http:").append(safe(httpMethod)).append(':').append(safe(httpTarget));
        }
        if (rpcService != null || rpcMethod != null) {
            sb.append("|rpc:").append(safe(rpcService)).append('/').append(safe(rpcMethod));
        }
        if (peerService != null) {
            sb.append("|peer:").append(peerService);
        }
        return sb.toString();
    }

    private boolean isExplicitRetryNoise(ErrorEvent.Span span) {
        for (String key : RETRY_COUNT_TAG_KEYS) {
            Long count = getLongTag(span, key);
            if (count != null && count > 0L) {
                return true;
            }
        }
        for (String key : RETRY_BOOLEAN_TAG_KEYS) {
            if (Boolean.TRUE.equals(getBooleanTag(span, key))) {
                return true;
            }
        }
        for (String flag : getEnvoyResponseFlags(span)) {
            if (ENVOY_RETRY_FLAGS.contains(flag)) {
                return true;
            }
        }
        return false;
    }

    private boolean isTimeoutNoise(ErrorEvent.Span span) {
        for (String key : CANCELED_BOOLEAN_TAG_KEYS) {
            if (Boolean.TRUE.equals(getBooleanTag(span, key))) {
                return true;
            }
        }

        Long httpStatus = getHttpStatusCode(span);
        if (httpStatus != null && TIMEOUT_HTTP_CODES.contains(httpStatus)) {
            return true;
        }

        Long grpcStatus = getLongTag(span, "rpc.grpc.status_code");
        if (grpcStatus != null && TIMEOUT_GRPC_CODES.contains(grpcStatus)) {
            return true;
        }

        String rpcStatusName = getRpcResponseStatusName(span);
        if (rpcStatusName != null && TIMEOUT_RPC_STATUS_NAMES.contains(rpcStatusName)) {
            return true;
        }

        for (String flag : getEnvoyResponseFlags(span)) {
            if (ENVOY_TIMEOUT_FLAGS.contains(flag)) {
                return true;
            }
        }

        return matchesAnyErrorText(span, TIMEOUT_PATTERN);
    }

    private boolean isGatewayNoise(ErrorEvent.Span span) {
        Long httpStatus = getHttpStatusCode(span);
        if (httpStatus != null && GATEWAY_HTTP_CODES.contains(httpStatus)) {
            return true;
        }
        if (httpStatus != null && httpStatus == 0L && (isProxyOrClientSpan(span) || !hasExceptionLog(span))) {
            return true;
        }

        Long grpcStatus = getLongTag(span, "rpc.grpc.status_code");
        if (grpcStatus != null && GATEWAY_GRPC_CODES.contains(grpcStatus)) {
            return true;
        }

        String rpcStatusName = getRpcResponseStatusName(span);
        if (rpcStatusName != null && GATEWAY_RPC_STATUS_NAMES.contains(rpcStatusName)) {
            return true;
        }

        if (!getEnvoyResponseFlags(span).isEmpty()) {
            return true;
        }

        return matchesAnyErrorText(span, GATEWAY_NOISE_PATTERN);
    }

    private String getRpcResponseStatusName(ErrorEvent.Span span) {
        String raw = getStringTag(span, "rpc.response.status_code");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private boolean isProxyOrClientSpan(ErrorEvent.Span span) {
        String component = getStringTag(span, "component");
        if ("proxy".equalsIgnoreCase(component)) {
            return true;
        }
        String kind = getStringTag(span, "span.kind");
        return "client".equalsIgnoreCase(kind);
    }

    private boolean hasExceptionOrErrorLog(ErrorEvent.Span span) {
        if (span.logs() == null) {
            return false;
        }
        for (ErrorEvent.Span.SpanLog log : span.logs()) {
            if (log == null || log.fields() == null) {
                continue;
            }
            for (ErrorEvent.JaegerTag field : log.fields()) {
                if (field == null || field.key() == null) {
                    continue;
                }
                String key = field.key();
                String val = asString(field.value());
                if ("event".equalsIgnoreCase(key)
                        && ("exception".equalsIgnoreCase(val) || "error".equalsIgnoreCase(val))) {
                    return true;
                }
                if ("level".equalsIgnoreCase(key)
                        && ("error".equalsIgnoreCase(val) || "fatal".equalsIgnoreCase(val))) {
                    return true;
                }
                if (("exception.type".equalsIgnoreCase(key) || "exception.message".equalsIgnoreCase(key))
                        && val != null && !val.isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesAnyErrorText(ErrorEvent.Span span, Pattern pattern) {
        for (String text : collectErrorTexts(span)) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private List<String> collectErrorTexts(ErrorEvent.Span span) {
        List<String> texts = new ArrayList<>();
        if (span.tags() != null) {
            for (ErrorEvent.JaegerTag tag : span.tags()) {
                if (tag == null || tag.key() == null) {
                    continue;
                }
                if (ERROR_TEXT_TAG_KEYS.contains(tag.key())) {
                    String val = asString(tag.value());
                    if (val != null && !val.isBlank()) {
                        texts.add(val);
                    }
                }
            }
        }
        if (span.logs() != null) {
            for (ErrorEvent.Span.SpanLog log : span.logs()) {
                if (log == null || log.fields() == null) {
                    continue;
                }
                for (ErrorEvent.JaegerTag field : log.fields()) {
                    if (field == null || field.key() == null) {
                        continue;
                    }
                    if (ERROR_LOG_FIELD_KEYS.contains(field.key())) {
                        String val = asString(field.value());
                        if (val != null && !val.isBlank()) {
                            texts.add(val);
                        }
                    }
                }
            }
        }
        return texts;
    }

    private List<String> getEnvoyResponseFlags(ErrorEvent.Span span) {
        String raw = getStringTag(span, "response_flags");
        if (raw == null || raw.isBlank() || "-".equals(raw.trim())) {
            return List.of();
        }
        String[] parts = raw.split("[,\\s]+");
        List<String> flags = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim().toUpperCase(Locale.ROOT);
            if (!trimmed.isEmpty() && !"-".equals(trimmed)) {
                flags.add(trimmed);
            }
        }
        return flags;
    }

    private Long getHttpStatusCode(ErrorEvent.Span span) {
        Long legacy = getLongTag(span, "http.status_code");
        if (legacy != null) {
            return legacy;
        }
        return getLongTag(span, "http.response.status_code");
    }

    private String firstNonBlank(ErrorEvent.Span span, String... keys) {
        for (String key : keys) {
            String val = getStringTag(span, key);
            if (val != null && !val.isBlank()) {
                return val;
            }
        }
        return null;
    }

    private Object findTagValue(ErrorEvent.Span span, String key) {
        if (span == null || span.tags() == null) {
            return null;
        }
        for (ErrorEvent.JaegerTag tag : span.tags()) {
            if (tag != null && key.equals(tag.key())) {
                return tag.value();
            }
        }
        return null;
    }

    private String getStringTag(ErrorEvent.Span span, String key) {
        return asString(findTagValue(span, key));
    }

    private Long getLongTag(ErrorEvent.Span span, String key) {
        Object value = findTagValue(span, key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String str) {
            String trimmed = str.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Boolean getBooleanTag(ErrorEvent.Span span, String key) {
        Object value = findTagValue(span, key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String str) {
            if ("true".equalsIgnoreCase(str.trim())) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(str.trim())) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
