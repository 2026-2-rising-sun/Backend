package com.shoppinglive.payment.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 실제 토스 클라이언트 빈이 소켓으로 부르는 로컬 PG. 받은 요청을 "메서드 경로"로 기록하고 정한 응답을 돌려준다. 저장소에 WireMock이 없어 JDK
 * HttpServer를 쓴다.
 */
public final class PgStubServer {
    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status;
    private volatile String body;
    private volatile CountDownLatch hold;

    private PgStubServer(HttpServer server) {
        this.server = server;
    }

    public static PgStubServer start() {
        try {
            HttpServer http =
                    HttpServer.create(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            PgStubServer stub = new PgStubServer(http);
            http.createContext("/", stub::handle);
            http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            http.start();
            stub.reset();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 기록을 지우고 503을 돌려주게 한다. 멈춰 둔 응답은 풀어 준다. */
    public void reset() {
        release();
        requests.clear();
        respond(503, "{\"code\":\"FAILED_INTERNAL_SYSTEM_PROCESSING\",\"message\":\"장애\"}");
    }

    public void respond(int status, String body) {
        this.status = status;
        this.body = body;
    }

    /** {@link #release()} 전까지 응답하지 않는다. 읽기 타임아웃을 재현한다. */
    public void hold() {
        hold = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch latch = hold;
        hold = null;
        if (latch != null) {
            latch.countDown();
        }
    }

    public List<String> requests() {
        return List.copyOf(requests);
    }

    /** "메서드 경로"가 prefix로 시작하는 요청 수. */
    public long count(String prefix) {
        return requests.stream().filter(r -> r.startsWith(prefix)).count();
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        exchange.getRequestBody().readAllBytes();
        CountDownLatch latch = hold;
        if (latch != null) {
            try {
                latch.await(1, TimeUnit.MINUTES);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        try (exchange;
                OutputStream out = exchange.getResponseBody()) {
            exchange.sendResponseHeaders(status, bytes.length);
            out.write(bytes);
        } catch (IOException ignored) {
            // 클라이언트가 데드라인으로 먼저 끊었다
        }
    }
}
