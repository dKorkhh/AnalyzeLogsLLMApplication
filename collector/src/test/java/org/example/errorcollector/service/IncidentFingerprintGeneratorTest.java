package org.example.errorcollector.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class IncidentFingerprintGeneratorTest {

    private final IncidentFingerprintGenerator generator = new IncidentFingerprintGenerator();

    @Test
    void generate_shouldProduceIdenticalSha256ForSameAppStackFrameDespiteDifferentDynamicMessages() {
        String stack1 = """
                Error: Payment request failed for order 11111
                    at processTicks (node:internal/process/task_queues:95:5)
                    at callError (/app/node_modules/@grpc/grpc-js/build/src/call.js:31:19)
                    at module.exports.charge (/usr/src/app/charge.js:21:11)
                    at async Object.chargeServiceHandler (/usr/src/app/index.js:21:22)
                """;
        String stack2 = """
                Error: Payment request failed for order 99999
                    at module.exports.charge (/usr/src/app/charge.js:21:11)
                    at async Object.chargeServiceHandler (/usr/src/app/index.js:21:22)
                """;

        String fp1 = generator.generate("payment", "grpc.oteldemo.PaymentService/Charge", "Error", stack1, "order 11111");
        String fp2 = generator.generate("Payment", "grpc.oteldemo.PaymentService/Charge", "Error", stack2, "order 99999");

        assertThat(fp1).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(fp1).isEqualTo(fp2);
    }

    @Test
    void generate_withoutStackTrace_shouldNormalizeUuidsHexIdsAndNumbersInErrorMessage() {
        String msg1 = "Order 550e8400-e29b-41d4-a716-446655440000 failed for user 12345 trace 3fdcafcd2f772355a561caa833564458";
        String msg2 = "Order 123e4567-e89b-12d3-a456-426614174000 failed for user 98765 trace 9999afcd2f772355a561caa833564499";

        String fp1 = generator.generate("checkout", "PlaceOrder", "CheckoutException", null, msg1);
        String fp2 = generator.generate("checkout", "PlaceOrder", "CheckoutException", "", msg2);

        assertThat(fp1).isEqualTo(fp2);
    }

    @Test
    void generate_shouldDifferForDifferentServicesOrCodeLines() {
        String stackLine21 = "Error: boom\n    at module.exports.charge (/usr/src/app/charge.js:21:11)";
        String stackLine42 = "Error: boom\n    at module.exports.charge (/usr/src/app/charge.js:42:11)";

        String fpLine21 = generator.generate("payment", "Charge", "Error", stackLine21, "boom");
        String fpLine42 = generator.generate("payment", "Charge", "Error", stackLine42, "boom");
        String fpOtherService = generator.generate("checkout", "Charge", "Error", stackLine21, "boom");

        assertThat(fpLine21).isNotEqualTo(fpLine42);
        assertThat(fpLine21).isNotEqualTo(fpOtherService);
    }

    @Test
    void extractTopStackFrame_whenOnlyRuntimeFramesPresent_shouldFallbackToFirstFrame() {
        String stack = """
                Error: grpc failure
                    at callErrorFromStatus (/app/node_modules/@grpc/grpc-js/build/src/call.js:31:19)
                    at processTicks (node:internal/process/task_queues:77:11)
                """;

        assertThat(generator.extractTopStackFrame(stack))
                .isEqualTo("at callErrorFromStatus (/app/node_modules/@grpc/grpc-js/build/src/call.js:31:19)");
    }
}
