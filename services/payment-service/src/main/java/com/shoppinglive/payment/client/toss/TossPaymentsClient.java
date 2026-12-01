package com.shoppinglive.payment.client.toss;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.io.JsonEOFException;
import com.shoppinglive.payment.client.PgCircuit;
import com.shoppinglive.payment.client.PgClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

/**
 * 토스 승인·조회·취소를 호출하고 응답을 TossResult로 분류한다. 예외를 던지지 않는다. 모든 호출은 {@link #call} 한 곳에서 PG 서킷을 지난다. 서킷이
 * 막으면 요청을 보내지 않고 NotSent다(PAY-CB-02).
 */
public class TossPaymentsClient implements PgClient {
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final Set<String> OUR_CONFIGURATION_FORBIDDEN_CODES =
            Set.of("INCORRECT_BASIC_AUTH_FORMAT", "API_KEY_ACCESS_DENIED");
    private static final Set<String> POSSIBLY_IN_FLIGHT_BAD_REQUEST_CODES =
            Set.of(
                    "ALREADY_PROCESSED_PAYMENT",
                    "ALREADY_PROCESSING_REQUEST",
                    // 앞선 취소가 진행 중이다. 이번 환불이 거절된 것이 아니다(#401)
                    "ALREADY_REFUNDING_PAYMENT");
    private static final String CONSECUTIVE_REQUEST_FORBIDDEN_CODE =
            "FORBIDDEN_CONSECUTIVE_REQUEST";
    private static final String IDEMPOTENT_REQUEST_PROCESSING_CODE =
            "IDEMPOTENT_REQUEST_PROCESSING";

    /** 시험 조회용으로 없는 결제 키. 토스는 404로 답한다. */
    private static final String HEALTH_PROBE_PAYMENT_KEY = "pg-health-probe";

    private static final Logger log = LoggerFactory.getLogger(TossPaymentsClient.class);
    private static final Set<String> OUR_KEY_BAD_REQUEST_CODES = Set.of("INVALID_API_KEY");

    // 본문 읽기가 멈춰도 데드라인에 끝내려고 호출을 별도 가상 스레드에서 실행한다.
    private static final ExecutorService CALLS = Executors.newVirtualThreadPerTaskExecutor();

    /** null이면 시크릿 키가 없어 토스를 호출하지 않는다. */
    private final RestClient restClient;

    private final Duration responseDeadline;
    private final PgCircuit circuit;

    /** responseDeadline은 헤더와 본문을 합친 호출 전체 대기 한도다. 넘으면 Unknown이다. */
    public TossPaymentsClient(RestClient restClient, Duration responseDeadline, PgCircuit circuit) {
        this.restClient = restClient;
        this.responseDeadline = responseDeadline;
        this.circuit = circuit;
    }

    /** 시크릿 키 없이 기동했을 때 쓴다. 모든 호출이 요청을 보내지 않고 NotSent다. */
    static TossPaymentsClient withoutSecretKey(PgCircuit circuit) {
        return new TossPaymentsClient(null, Duration.ZERO, circuit);
    }

    /** orderId·amount는 요청 값이 아닌 DB에 저장한 값을 넘긴다. */
    public TossResult confirm(
            String paymentKey, String orderId, long amount, String idempotencyKey) {
        return call(
                client ->
                        client.post()
                                .uri("/v1/payments/confirm")
                                .header(IDEMPOTENCY_KEY, idempotencyKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        Map.of(
                                                "paymentKey",
                                                paymentKey,
                                                "orderId",
                                                orderId,
                                                "amount",
                                                amount)),
                "DONE"::equals);
    }

    /** 상태 판단은 호출자가 한다. 본문이 읽히면 어떤 status든 Success다. */
    public TossResult getPayment(String paymentKey) {
        return call(
                client -> client.get().uri("/v1/payments/{paymentKey}", paymentKey),
                status -> true);
    }

    /**
     * HALF_OPEN 시험 조회(PAY-CB-04). 없는 결제를 조회하고 deadline에서 끊는다. 60초 읽기 타임아웃을 쓰면 HALF_OPEN 최대 대기(30초)가
     * 먼저 끝나 판정을 못 한다.
     */
    @Override
    public TossResult probe(Duration deadline) {
        return call(
                client -> client.get().uri("/v1/payments/{paymentKey}", HEALTH_PROBE_PAYMENT_KEY),
                status -> true,
                deadline);
    }

    /** 금액을 보내지 않아 전액 취소한다. */
    public TossResult cancel(String paymentKey, String cancelReason, String idempotencyKey) {
        return cancel(paymentKey, cancelReason, idempotencyKey, null);
    }

    /**
     * {@code cancelAmount}가 null이면 전액 취소이고 CANCELED만 Success다. 금액이 있으면 부분 취소이고, 남은 금액을 모두 취소하면
     * CANCELED, 아니면 PARTIAL_CANCELED가 Success다.
     */
    public TossResult cancel(
            String paymentKey, String cancelReason, String idempotencyKey, Long cancelAmount) {
        Map<String, Object> body =
                cancelAmount == null
                        ? Map.of("cancelReason", cancelReason)
                        : Map.of("cancelReason", cancelReason, "cancelAmount", cancelAmount);
        Predicate<String> expected =
                cancelAmount == null
                        ? "CANCELED"::equals
                        : status -> "CANCELED".equals(status) || "PARTIAL_CANCELED".equals(status);
        return call(
                client ->
                        client.post()
                                .uri("/v1/payments/{paymentKey}/cancel", paymentKey)
                                .header(IDEMPOTENCY_KEY, idempotencyKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(body),
                expected);
    }

    private TossResult call(
            Function<RestClient, RestClient.RequestHeadersSpec<?>> request,
            Predicate<String> isExpectedStatus) {
        return call(request, isExpectedStatus, responseDeadline);
    }

    /** 결과는 서킷의 recordResult(PgFailurePredicate)가 센다. 아래 호출은 예외를 결과 값으로 바꾸므로 서킷에 예외가 가지 않는다. */
    private TossResult call(
            Function<RestClient, RestClient.RequestHeadersSpec<?>> request,
            Predicate<String> isExpectedStatus,
            Duration deadline) {
        try {
            return circuit.call(() -> callWithDeadline(request, isExpectedStatus, deadline));
        } catch (CallNotPermittedException blocked) {
            return new TossResult.NotSent("PG 서킷 열림");
        }
    }

    private TossResult callWithDeadline(
            Function<RestClient, RestClient.RequestHeadersSpec<?>> request,
            Predicate<String> isExpectedStatus,
            Duration deadline) {
        if (restClient == null) {
            return new TossResult.NotSent("payment.toss.secret-key 미설정");
        }
        Future<TossResult> call = CALLS.submit(() -> send(request, isExpectedStatus));
        try {
            return call.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            call.cancel(true);
            return new TossResult.Unknown("응답 데드라인 초과");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            call.cancel(true);
            return new TossResult.Unknown("응답 대기 중 인터럽트");
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Error error) {
                throw error;
            }
            return new TossResult.Unknown(
                    "호출 예외: " + exception.getCause().getClass().getSimpleName());
        }
    }

    private TossResult send(
            Function<RestClient, RestClient.RequestHeadersSpec<?>> request,
            Predicate<String> isExpectedStatus) {
        try {
            return request.apply(restClient)
                    .exchange((ignored, response) -> classify(response, isExpectedStatus));
        } catch (RuntimeException exception) {
            return classify(exception);
        }
    }

    /** 요청을 보내기 전에 실패한 경우만 NotSent다. 그 밖의 예외는 처리 여부를 모른다. */
    private static TossResult classify(RuntimeException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) {
                return new TossResult.NotSent("연결 실패: " + cause.getClass().getSimpleName());
            }
        }
        return new TossResult.Unknown("호출 예외: " + exception.getClass().getSimpleName());
    }

    private static TossResult classify(
            ConvertibleClientHttpResponse response, Predicate<String> isExpectedStatus)
            throws IOException {
        try {
            return classifyResponse(response, isExpectedStatus);
        } catch (IncompleteBody exception) {
            // 상태 줄은 받았지만 본문을 끝까지 받지 못했다(읽기 타임아웃·끊김). 받은 응답이 없는 것으로 본다
            return new TossResult.Unknown("응답 본문을 끝까지 받지 못함", null);
        }
    }

    private static TossResult classifyResponse(
            ConvertibleClientHttpResponse response, Predicate<String> isExpectedStatus)
            throws IOException {
        HttpStatusCode status = response.getStatusCode();
        int statusCode = status.value();
        if (statusCode == 200) {
            TossPayment payment = readOrNull(response, TossPayment.class);
            if (payment != null
                    && payment.status() != null
                    && isExpectedStatus.test(payment.status())) {
                return new TossResult.Success(payment);
            }
            return new TossResult.Unknown(
                    "HTTP 200 결제 상태 불일치: " + (payment == null ? "본문 파싱 실패" : payment.status()),
                    statusCode);
        }
        if (status.is5xxServerError()) {
            return new TossResult.Unknown("HTTP " + statusCode, statusCode);
        }
        if (!status.is4xxClientError()) {
            return new TossResult.Unknown("분류하지 못한 HTTP " + statusCode, statusCode);
        }
        if (statusCode == 401) {
            return rejectedByOurConfiguration("HTTP 401", statusCode);
        }
        if (statusCode == 408 || statusCode == 429) {
            // 시간 초과·호출 제한은 토스가 처리했는지 알 수 없다. 본문의 code와 무관하게 거절로 보지 않는다(#398)
            return new TossResult.Unknown("HTTP " + statusCode, statusCode);
        }
        TossError error = readOrNull(response, TossError.class);
        if (error == null || error.code() == null || error.code().isBlank()) {
            return new TossResult.Unknown("HTTP " + statusCode + " 오류 code를 읽지 못함", statusCode);
        }
        String code = error.code();
        if ((statusCode == 400 && OUR_KEY_BAD_REQUEST_CODES.contains(code))
                || (statusCode == 403 && OUR_CONFIGURATION_FORBIDDEN_CODES.contains(code))) {
            return rejectedByOurConfiguration("HTTP " + statusCode + " " + code, statusCode);
        }
        if ((statusCode == 400 && POSSIBLY_IN_FLIGHT_BAD_REQUEST_CODES.contains(code))
                || (statusCode == 403 && CONSECUTIVE_REQUEST_FORBIDDEN_CODE.equals(code))
                || (statusCode == 409 && IDEMPOTENT_REQUEST_PROCESSING_CODE.equals(code))) {
            return new TossResult.Unknown("HTTP " + statusCode + " " + code, statusCode);
        }
        return new TossResult.Declined(code, error.message(), statusCode);
    }

    /** 결제는 처음 상태로 돌아가 응답만으로는 원인이 보이지 않으므로 운영자가 키 설정을 확인하게 남긴다. 키 값은 남기지 않는다. */
    private static TossResult rejectedByOurConfiguration(String reason, int statusCode) {
        log.error(
                "토스가 우리 키·설정 오류로 거부했다({}). PAYMENT_TOSS_SECRET_KEY가 API 개별 연동 시크릿 키(test_sk_·live_sk_)인지 확인한다.",
                reason);
        return new TossResult.NotSent(reason, statusCode);
    }

    /**
     * 본문이 비었거나 JSON으로 읽지 못하면 null이다. 읽는 중 I/O 오류(타임아웃·끊김)나 JSON이 중간에서 끝나면 {@link IncompleteBody}다.
     */
    private static <T> T readOrNull(ConvertibleClientHttpResponse response, Class<T> type) {
        try {
            return response.bodyTo(type);
        } catch (RestClientException exception) {
            if (incomplete(exception)) {
                throw new IncompleteBody();
            }
            return null; // 본문은 다 받았고 JSON이 아니다
        }
    }

    /** JSON이 중간에서 끝났거나(EOF) JSON 오류가 아닌 I/O 오류(읽기 타임아웃·연결 끊김)가 원인이면 본문을 끝까지 받지 못한 것이다. */
    private static boolean incomplete(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof JsonEOFException
                    || (cause instanceof IOException
                            && !(cause instanceof JsonProcessingException))) {
                return true;
            }
        }
        return false;
    }

    private static final class IncompleteBody extends RuntimeException {
        IncompleteBody() {
            super(null, null, false, false);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TossError(String code, String message) {}
}
